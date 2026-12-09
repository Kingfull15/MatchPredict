package com.matchpredict.server2;

import java.util.List;

/** Runs one server per league: as Kubernetes deployments, or as local processes in development. */
public interface LeagueLauncher {
    record LeagueSpec(int id, String name, List<String> competitions, int port, String token) {
    }

    /** Starts a brand new league server, discarding any leftover data under this id. */
    void create(LeagueSpec league) throws Exception;

    /** Makes sure the server of an existing league is deployed, keeping its data. */
    void restart(LeagueSpec league) throws Exception;

    /** False if the server is gone and has to be restarted. */
    boolean isRunning(int leagueId);

    /** Whether nothing else is using this port. */
    boolean isPortFree(int port);

    /** Stops the server and deletes its data. Safe to repeat. */
    void remove(int leagueId) throws Exception;

    /** Called when Server 2 stops. Never deletes data. */
    void shutdown();
}
