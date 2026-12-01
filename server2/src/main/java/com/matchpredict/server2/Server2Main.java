package com.matchpredict.server2;

import com.matchpredict.common.config.Env;

import java.nio.file.Path;

public final class Server2Main {
    private Server2Main() {
    }

    public static void main(String[] args) throws Exception {
        System.setProperty("org.slf4j.simpleLogger.defaultLogLevel", "warn");
        Server2.Config config = new Server2.Config();
        config.dbUrl = Env.get("DB_URL", "jdbc:postgresql://127.0.0.1:5434/server2");
        config.dbUser = Env.get("DB_USER", "matchpredict");
        config.dbPassword = Env.get("DB_PASSWORD", "matchpredict");
        config.bindAddress = Env.get("BIND_ADDRESS", "127.0.0.1");
        config.port = Env.getInt("SERVER2_PORT", 7000);
        config.server1Host = Env.get("SERVER1_HOST", "127.0.0.1");
        config.server1Port = Env.getInt("SERVER1_PORT", 7001);
        config.publicHost = Env.get("PUBLIC_HOST", "10.0.2.2");
        config.firstLeaguePort = Env.getInt("FIRST_LEAGUE_PORT", 32000);
        config.lastLeaguePort = Env.getInt("LAST_LEAGUE_PORT", 32099);

        Server2 server = new Server2(config);
        ProcessLeagueLauncher launcher = new ProcessLeagueLauncher(
                Path.of(Env.get("LEAGUE_SERVER_LIB", "league-server/build/install/league-server/lib")),
                Path.of(Env.get("LEAGUE_DATA_DIR", "data/leagues")),
                config.bindAddress,
                config.port);
        Runtime.getRuntime().addShutdownHook(new Thread(launcher::shutdown));
        server.start(launcher);
        System.out.println("Server 2 listening on port " + server.port());
    }
}
