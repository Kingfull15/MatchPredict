package com.matchpredict.server2;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.command.BuildImageResultCallback;
import com.github.dockerjava.api.exception.NotFoundException;
import com.github.dockerjava.api.model.AuthConfig;
import com.github.dockerjava.core.DefaultDockerClientConfig;
import com.github.dockerjava.core.DockerClientImpl;
import com.github.dockerjava.zerodep.ZerodepDockerHttpClient;
import io.fabric8.kubernetes.api.model.HasMetadata;
import io.fabric8.kubernetes.api.model.IntOrString;
import io.fabric8.kubernetes.api.model.NamespaceBuilder;
import io.fabric8.kubernetes.api.model.PersistentVolumeClaim;
import io.fabric8.kubernetes.api.model.PersistentVolumeClaimBuilder;
import io.fabric8.kubernetes.api.model.Quantity;
import io.fabric8.kubernetes.api.model.Secret;
import io.fabric8.kubernetes.api.model.SecretBuilder;
import io.fabric8.kubernetes.api.model.Service;
import io.fabric8.kubernetes.api.model.ServiceBuilder;
import io.fabric8.kubernetes.api.model.ServicePort;
import io.fabric8.kubernetes.api.model.apps.Deployment;
import io.fabric8.kubernetes.api.model.apps.DeploymentBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * One league: a thin image pushed to the local registry, and in Kubernetes a Deployment, a
 * PersistentVolumeClaim mounted at /data, a Secret with the league's token and a NodePort Service.
 */
public final class KubernetesLeagueLauncher implements LeagueLauncher {
    public static final class Settings {
        /** The registry, as both Docker and the cluster name it. */
        public String registry = "localhost:5065";
        public String baseImage = "localhost:5065/league-server-base:1.0";
        public String namespace = "matchpredict";
        /** Where a league pod reaches Server 2. */
        public String server2Host;
        public int server2Port;
        public String storage = "100Mi";
    }

    private static final Logger LOG = Logger.getLogger(KubernetesLeagueLauncher.class.getName());
    private static final Duration BUILD_TIMEOUT = Duration.ofMinutes(2);
    private static final Duration READY_TIMEOUT = Duration.ofMinutes(2);
    private static final Duration ROUTING_DELAY = Duration.ofSeconds(1);
    private static final String APP = "app";
    private static final String TOKEN = "LEAGUE_TOKEN";
    /** The user the base image runs as; the volume must be writable for it. */
    private static final long USER = 10001;

    private final KubernetesClient kubernetes;
    private final Settings settings;
    private final DockerClient docker;

    public KubernetesLeagueLauncher(KubernetesClient kubernetes, Settings settings) {
        this.kubernetes = kubernetes;
        this.settings = settings;
        DefaultDockerClientConfig config = DefaultDockerClientConfig.createDefaultConfigBuilder()
                .withApiVersion("1.44")
                .build();
        this.docker = DockerClientImpl.getInstance(config, new ZerodepDockerHttpClient.Builder()
                .dockerHost(config.getDockerHost())
                .connectionTimeout(Duration.ofSeconds(10))
                .responseTimeout(BUILD_TIMEOUT)
                .build());
        kubernetes.namespaces()
                .resource(new NamespaceBuilder().withNewMetadata().withName(settings.namespace).endMetadata().build())
                .serverSideApply();
    }

    @Override
    public void create(LeagueSpec league) throws Exception {
        remove(league.id());
        // A claim of an earlier league with this id must be fully gone before a new one is made.
        kubernetes.persistentVolumeClaims().inNamespace(settings.namespace).withName(name(league.id()))
                .waitUntilCondition(claim -> claim == null, 60, TimeUnit.SECONDS);
        restart(league);
        // Only a ready pod is reachable through its NodePort, so the league is not usable before.
        kubernetes.apps().deployments().inNamespace(settings.namespace).withName(name(league.id()))
                .waitUntilCondition(deployment -> deployment != null && deployment.getStatus() != null
                        && Integer.valueOf(1).equals(deployment.getStatus().getReadyReplicas()),
                        READY_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
        // The cluster needs a moment more to route the NodePort to the ready pod.
        Thread.sleep(ROUTING_DELAY.toMillis());
    }

    @Override
    public void restart(LeagueSpec league) throws Exception {
        String image = buildAndPush(league);
        if (kubernetes.persistentVolumeClaims().inNamespace(settings.namespace)
                .withName(name(league.id())).get() == null) {
            kubernetes.persistentVolumeClaims().inNamespace(settings.namespace).resource(claim(league)).create();
        }
        apply(secret(league));
        apply(deployment(league, image));
        apply(service(league));
    }

    @Override
    public boolean isRunning(int leagueId) {
        // Kubernetes restarts failing pods itself; only a vanished deployment needs us.
        String name = name(leagueId);
        return kubernetes.apps().deployments().inNamespace(settings.namespace).withName(name).get() != null
                && kubernetes.services().inNamespace(settings.namespace).withName(name).get() != null;
    }

    @Override
    public boolean isPortFree(int port) {
        return kubernetes.services().inAnyNamespace().list().getItems().stream()
                .flatMap(service -> service.getSpec().getPorts().stream())
                .map(ServicePort::getNodePort)
                .noneMatch(used -> used != null && used == port);
    }

    @Override
    public void remove(int leagueId) {
        String name = name(leagueId);
        kubernetes.services().inNamespace(settings.namespace).withName(name).delete();
        kubernetes.apps().deployments().inNamespace(settings.namespace).withName(name).delete();
        kubernetes.secrets().inNamespace(settings.namespace).withName(name).delete();
        kubernetes.persistentVolumeClaims().inNamespace(settings.namespace).withName(name).delete();
        try {
            docker.removeImageCmd(image(leagueId)).withForce(true).exec();
        } catch (NotFoundException e) {
            LOG.fine("No local image for league " + leagueId);
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "Could not delete the image of league " + leagueId, e);
        }
    }

    /** The pods keep running while Server 2 is away. */
    @Override
    public void shutdown() {
        kubernetes.close();
        try {
            docker.close();
        } catch (IOException e) {
            LOG.fine("Closing the Docker client: " + e.getMessage());
        }
    }

    private String buildAndPush(LeagueSpec league) throws IOException, InterruptedException {
        String image = image(league.id());
        Path folder = Files.createTempDirectory("league-" + league.id() + "-");
        Path dockerfile = folder.resolve("Dockerfile");
        try {
            Files.writeString(dockerfile, ThinDockerfile.of(settings.baseImage, league), StandardCharsets.UTF_8);
            docker.buildImageCmd()
                    .withBaseDirectory(folder.toFile())
                    .withDockerfile(dockerfile.toFile())
                    .withTags(Set.of(image))
                    .exec(new BuildImageResultCallback())
                    .awaitImageId(BUILD_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
        } finally {
            Files.deleteIfExists(dockerfile);
            Files.deleteIfExists(folder);
        }
        docker.pushImageCmd(image)
                .withAuthConfig(new AuthConfig().withRegistryAddress(settings.registry))
                .start()
                .awaitCompletion();
        return image;
    }

    private void apply(HasMetadata resource) {
        kubernetes.resource(resource).inNamespace(settings.namespace).forceConflicts().serverSideApply();
    }

    private static String name(int leagueId) {
        return "league-" + leagueId;
    }

    private String image(int leagueId) {
        return settings.registry + "/matchpredict-league-" + leagueId + ":latest";
    }

    private PersistentVolumeClaim claim(LeagueSpec league) {
        return new PersistentVolumeClaimBuilder()
                .withNewMetadata().withName(name(league.id())).endMetadata()
                .withNewSpec()
                .withAccessModes("ReadWriteOnce")
                .withNewResources().addToRequests("storage", new Quantity(settings.storage)).endResources()
                .endSpec()
                .build();
    }

    private Secret secret(LeagueSpec league) {
        return new SecretBuilder()
                .withNewMetadata().withName(name(league.id())).endMetadata()
                .addToStringData(TOKEN, league.token())
                .build();
    }

    private Deployment deployment(LeagueSpec league, String image) {
        String name = name(league.id());
        Map<String, String> labels = Map.of(APP, name);
        return new DeploymentBuilder()
                .withNewMetadata().withName(name).withLabels(labels).endMetadata()
                .withNewSpec()
                .withReplicas(1)
                // Two pods must never open the same database file.
                .withNewStrategy().withType("Recreate").endStrategy()
                .withNewSelector().withMatchLabels(labels).endSelector()
                .withNewTemplate()
                .withNewMetadata().withLabels(labels).endMetadata()
                .withNewSpec()
                .withAutomountServiceAccountToken(false)
                .withNewSecurityContext().withFsGroup(USER).endSecurityContext()
                .addNewContainer()
                .withName("league-server")
                .withImage(image)
                .withImagePullPolicy("Always")
                .addNewEnv().withName("LEAGUE_PORT").withValue(Integer.toString(league.port())).endEnv()
                .addNewEnv().withName("SERVER2_HOST").withValue(settings.server2Host).endEnv()
                .addNewEnv().withName("SERVER2_PORT").withValue(Integer.toString(settings.server2Port)).endEnv()
                .addNewEnv().withName(TOKEN)
                .withNewValueFrom().withNewSecretKeyRef(TOKEN, name, false).endValueFrom().endEnv()
                .addNewPort().withContainerPort(league.port()).endPort()
                .addNewVolumeMount().withName("data").withMountPath("/data").endVolumeMount()
                .withNewReadinessProbe()
                .withNewTcpSocket().withPort(new IntOrString(league.port())).endTcpSocket()
                .withPeriodSeconds(2)
                .endReadinessProbe()
                .withNewLivenessProbe()
                .withNewTcpSocket().withPort(new IntOrString(league.port())).endTcpSocket()
                .withInitialDelaySeconds(30)
                .withPeriodSeconds(20)
                .endLivenessProbe()
                .withNewResources()
                .addToRequests("memory", new Quantity("96Mi"))
                .addToLimits("memory", new Quantity("256Mi"))
                .endResources()
                .endContainer()
                .addNewVolume().withName("data")
                .withNewPersistentVolumeClaim(name, false)
                .endVolume()
                .endSpec()
                .endTemplate()
                .endSpec()
                .build();
    }

    private Service service(LeagueSpec league) {
        String name = name(league.id());
        return new ServiceBuilder()
                .withNewMetadata().withName(name).endMetadata()
                .withNewSpec()
                .withType("NodePort")
                .withSelector(Map.of(APP, name))
                .addNewPort()
                .withPort(league.port())
                .withTargetPort(new IntOrString(league.port()))
                .withNodePort(league.port())
                .endPort()
                .endSpec()
                .build();
    }
}
