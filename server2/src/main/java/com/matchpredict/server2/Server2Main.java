package com.matchpredict.server2;

import com.matchpredict.common.config.Env;
import com.matchpredict.common.config.Secrets;
import io.fabric8.kubernetes.client.KubernetesClientBuilder;

import java.nio.file.Path;

public final class Server2Main {
    private Server2Main() {
    }

    public static void main(String[] args) throws Exception {
        System.setProperty("org.slf4j.simpleLogger.defaultLogLevel", "warn");
        String mode = Env.get("LAUNCHER", "process");
        boolean kubernetes = mode.equals("kubernetes");
        if (!kubernetes && !mode.equals("process")) {
            throw new IllegalStateException("LAUNCHER must be 'process' or 'kubernetes'");
        }
        Server2.Config config = new Server2.Config();
        config.dbUrl = Env.get("DB_URL", "jdbc:postgresql://127.0.0.1:5434/server2");
        config.dbUser = Env.get("DB_USER", "matchpredict");
        config.dbPassword = Env.get("DB_PASSWORD", "matchpredict");
        config.bindAddress = Env.get("BIND_ADDRESS", "127.0.0.1");
        config.port = Env.getInt("SERVER2_PORT", 7000);
        config.server1Host = Env.get("SERVER1_HOST", "127.0.0.1");
        config.server1Port = Env.getInt("SERVER1_PORT", 7001);
        config.serverSecret = Secrets.server(config.bindAddress);
        config.publicHost = Env.get("PUBLIC_HOST", "10.0.2.2");
        config.firstLeaguePort = Env.getInt("FIRST_LEAGUE_PORT", kubernetes ? 30100 : 32000);
        config.lastLeaguePort = Env.getInt("LAST_LEAGUE_PORT", kubernetes ? 30119 : 32099);
        config.launchTimeoutMillis = Env.getInt("LAUNCH_TIMEOUT_SECONDS", kubernetes ? 150 : 30) * 1000L;

        Server2 server = new Server2(config);
        LeagueLauncher launcher;
        if (kubernetes) {
            KubernetesLeagueLauncher.Settings settings = new KubernetesLeagueLauncher.Settings();
            settings.registry = Env.get("REGISTRY", settings.registry);
            settings.baseImage = Env.get("LEAGUE_BASE_IMAGE", settings.registry + "/league-server-base:1.0");
            settings.namespace = Env.get("K8S_NAMESPACE", settings.namespace);
            settings.server2Host = Env.require("LEAGUE_SERVER2_HOST");
            settings.server2Port = config.port;
            // The cluster is found through KUBECONFIG.
            launcher = new KubernetesLeagueLauncher(new KubernetesClientBuilder().build(), settings);
        } else {
            launcher = new ProcessLeagueLauncher(
                    Path.of(Env.get("LEAGUE_SERVER_LIB", "league-server/build/install/league-server/lib")),
                    Path.of(Env.get("LEAGUE_DATA_DIR", "data/leagues")),
                    config.bindAddress.split(",")[0].trim(),
                    config.port);
        }
        Runtime.getRuntime().addShutdownHook(new Thread(launcher::shutdown));
        server.start(launcher);
        System.out.println("Server 2 listening on port " + server.port() + ", leagues run as " + mode);
    }
}
