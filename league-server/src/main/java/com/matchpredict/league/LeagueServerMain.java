package com.matchpredict.league;

import com.matchpredict.common.config.Env;

import java.nio.file.Path;
import java.time.Clock;

/** One process (later: one container) per league, configured only through the environment. */
public final class LeagueServerMain {
    private LeagueServerMain() {
    }

    public static void main(String[] args) throws Exception {
        int leagueId = Integer.parseInt(Env.require("LEAGUE_ID"));
        LeagueServer server = new LeagueServer(
                leagueId,
                Env.require("LEAGUE_TOKEN"),
                Path.of(Env.get("DATA_DIR", "/data")),
                Env.get("BIND_ADDRESS", "127.0.0.1"),
                Integer.parseInt(Env.require("LEAGUE_PORT")),
                Env.get("SERVER2_HOST", "127.0.0.1"),
                Env.getInt("SERVER2_PORT", 7000),
                Clock.systemUTC());
        server.start();
        System.out.println("League " + leagueId + " (" + Env.get("LEAGUE_NAME", "?") + ", "
                + Env.get("FOOTBALL_LEAGUES", "?") + ") listening on port " + server.port());

        // When started as a local process, do not outlive the Server 2 that started us.
        String parent = Env.get("PARENT_PID", null);
        if (parent != null) {
            ProcessHandle.of(Long.parseLong(parent)).ifPresentOrElse(
                    handle -> handle.onExit().thenRun(() -> System.exit(0)),
                    () -> System.exit(0));
        }
    }
}
