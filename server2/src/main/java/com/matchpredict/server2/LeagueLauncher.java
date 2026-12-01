package com.matchpredict.server2;

import java.util.List;

/**
 * Runs one server per league. This prototype starts local processes; the Docker and k3s
 * implementation will plug in here.
 */
public interface LeagueLauncher {
    record LeagueSpec(int id, String name, List<String> competitions, int port) {
    }

    /** Starts a brand new league server, discarding any leftover data under this id. */
    void create(LeagueSpec league) throws Exception;

    /** Starts the server of an existing league again, keeping its data. */
    void restart(LeagueSpec league) throws Exception;

    boolean isRunning(int leagueId);

    /** Stops the server and deletes its data. Used to roll back a failed creation. */
    void remove(int leagueId);

    /** Stops every server but keeps the data. */
    void shutdown();
}
