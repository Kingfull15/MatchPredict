package com.matchpredict.server2;

import com.matchpredict.common.config.Secrets;
import com.matchpredict.common.dto.CreateLeagueRequest;
import com.matchpredict.common.dto.DayView;
import com.matchpredict.common.dto.LeagueInfo;
import com.matchpredict.common.dto.LeagueRef;
import com.matchpredict.common.dto.Prediction;
import com.matchpredict.common.dto.RegisterRequest;
import com.matchpredict.common.dto.SavePredictionsRequest;
import com.matchpredict.common.dto.Session;
import com.matchpredict.common.dto.TokenRequest;
import com.matchpredict.common.net.Connection;
import com.matchpredict.common.net.ServiceException;
import com.matchpredict.common.protocol.ErrorCode;
import com.matchpredict.common.protocol.MessageType;
import com.matchpredict.server1.Server1;
import com.matchpredict.server1.mock.MockMatchSource;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientBuilder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Real league pods. Needs the cluster from scripts/k8s-up.sh and its environment:
 * {@code scripts/k8s-test.sh}.
 */
@EnabledIfEnvironmentVariable(named = "K8S_IT", matches = "1")
class KubernetesIT {
    private static final long TIMEOUT = 180_000;
    private static final String NAMESPACE = "matchpredict-test";

    @Test
    void aLeagueLivesInTheCluster() throws Exception {
        String gateway = System.getenv("LEAGUE_SERVER2_HOST");
        try (PostgreSQLContainer db1 = new PostgreSQLContainer("postgres:17-alpine");
             PostgreSQLContainer db2 = new PostgreSQLContainer("postgres:17-alpine")) {
            db1.start();
            db2.start();
            Clock clock = Clock.systemUTC();
            try (Server1 server1 = new Server1(db1.getJdbcUrl(), db1.getUsername(), db1.getPassword(),
                    "127.0.0.1", 0, Secrets.DEVELOPMENT, new MockMatchSource(clock, Duration.ofHours(1)), clock)) {
                server1.start();
                Server2.Config config = new Server2.Config();
                config.dbUrl = db2.getJdbcUrl();
                config.dbUser = db2.getUsername();
                config.dbPassword = db2.getPassword();
                config.bindAddress = "127.0.0.1," + gateway;
                config.server1Port = server1.port();
                config.firstLeaguePort = 30110;
                config.lastLeaguePort = 30119;
                config.launchTimeoutMillis = 150_000;
                try (Server2 server2 = new Server2(config);
                     KubernetesClient cluster = new KubernetesClientBuilder().build()) {
                    KubernetesLeagueLauncher.Settings settings = new KubernetesLeagueLauncher.Settings();
                    settings.namespace = NAMESPACE;
                    settings.server2Host = gateway;
                    settings.server2Port = server2.port();
                    server2.start(new KubernetesLeagueLauncher(new KubernetesClientBuilder().build(), settings));
                    play(server1, server2, cluster, settings);
                } finally {
                    try (KubernetesClient cluster = new KubernetesClientBuilder().build()) {
                        cluster.namespaces().withName(NAMESPACE).delete();
                    }
                }
            }
        }
    }

    private void play(Server1 server1, Server2 server2, KubernetesClient cluster,
                      KubernetesLeagueLauncher.Settings settings) throws Exception {
        Thread.sleep(1000);
        try (Connection ana = Connection.open("127.0.0.1", server2.port(), (c, m) -> null)) {
            Session session = ana.request(MessageType.REGISTER,
                    new RegisterRequest("ana", "ana@example.com", "secret1"), Session.class, TIMEOUT);
            LeagueInfo league = ana.request(MessageType.CREATE_LEAGUE,
                    new CreateLeagueRequest("The \"$HOME\" league", List.of("PL")), LeagueInfo.class, TIMEOUT);

            server1.publishMatches();
            DayView day = awaitDay(league, session);
            try (Connection pod = enter(league, session)) {
                pod.request(MessageType.SAVE_PREDICTIONS, new SavePredictionsRequest(day.matchDayId,
                        List.of(new Prediction(day.matches.get(0).match.matchId, 4, 2))), TIMEOUT);
            }

            // Pod restart: the volume keeps the prediction.
            cluster.pods().inNamespace(settings.namespace).withLabel("app", "league-" + league.id).delete();
            Thread.sleep(3000);
            assertEquals(4, awaitDay(league, session).matches.get(0).mine.homeGoals);

            ana.request(MessageType.DELETE_LEAGUE, new LeagueRef(league.id), TIMEOUT);
            assertTrue(cluster.apps().deployments().inNamespace(settings.namespace).list().getItems().isEmpty());
            assertTrue(cluster.services().inNamespace(settings.namespace).list().getItems().isEmpty());
            cluster.persistentVolumeClaims().inNamespace(settings.namespace).withName("league-" + league.id)
                    .waitUntilCondition(claim -> claim == null, 60, java.util.concurrent.TimeUnit.SECONDS);

            // A creation that cannot succeed leaves nothing behind.
            settings.baseImage = "localhost:5065/no-such-base:0";
            ServiceException failed = assertThrows(ServiceException.class, () -> ana.request(
                    MessageType.CREATE_LEAGUE, new CreateLeagueRequest("Broken", List.of("PL")), TIMEOUT));
            assertEquals(ErrorCode.CREATION_FAILED, failed.code());
            assertTrue(cluster.apps().deployments().inNamespace(settings.namespace).list().getItems().isEmpty());
        }
    }

    private static Connection enter(LeagueInfo league, Session session) throws Exception {
        long deadline = System.currentTimeMillis() + TIMEOUT;
        while (true) {
            Connection connection = null;
            try {
                connection = Connection.open("127.0.0.1", league.port, (c, m) -> null);
                connection.request(MessageType.AUTH, new TokenRequest(session.token), 10_000);
                return connection;
            } catch (IOException | ServiceException e) {
                if (connection != null) {
                    connection.close();
                }
                if (System.currentTimeMillis() > deadline) {
                    throw e;
                }
                Thread.sleep(1000);
            }
        }
    }

    private static DayView awaitDay(LeagueInfo league, Session session) throws Exception {
        long deadline = System.currentTimeMillis() + TIMEOUT;
        while (true) {
            try (Connection pod = enter(league, session)) {
                DayView day = pod.request(MessageType.GET_DAY, null, DayView.class, 10_000);
                if (day.matchDayId != null) {
                    return day;
                }
            } catch (IOException e) {
                if (System.currentTimeMillis() > deadline) {
                    throw e;
                }
            }
            if (System.currentTimeMillis() > deadline) {
                throw new AssertionError("No matches arrived");
            }
            Thread.sleep(500);
        }
    }
}
