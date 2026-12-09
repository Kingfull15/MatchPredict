package com.matchpredict.server2;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Stream;

/** Starts each league server as a local Java process with its own port and data folder. */
public final class ProcessLeagueLauncher implements LeagueLauncher {
    private static final Logger LOG = Logger.getLogger(ProcessLeagueLauncher.class.getName());

    private final Path libraryDir;
    private final Path dataRoot;
    private final String bindAddress;
    private final int server2Port;
    private final Map<Integer, Process> processes = new ConcurrentHashMap<>();

    public ProcessLeagueLauncher(Path libraryDir, Path dataRoot, String bindAddress, int server2Port) {
        this.libraryDir = libraryDir.toAbsolutePath();
        this.dataRoot = dataRoot.toAbsolutePath();
        this.bindAddress = bindAddress;
        this.server2Port = server2Port;
    }

    @Override
    public void create(LeagueSpec league) throws IOException {
        delete(folder(league.id()));
        restart(league);
    }

    @Override
    public void restart(LeagueSpec league) throws IOException {
        if (!Files.isDirectory(libraryDir)) {
            throw new IOException("League server not built: " + libraryDir + " is missing");
        }
        Path folder = folder(league.id());
        Files.createDirectories(folder);
        ProcessBuilder builder = new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Xmx128m",
                "-cp", libraryDir.resolve("*").toString(),
                "com.matchpredict.league.LeagueServerMain");
        Map<String, String> env = builder.environment();
        env.put("LEAGUE_TOKEN", league.token());
        env.put("LEAGUE_ID", Integer.toString(league.id()));
        env.put("LEAGUE_NAME", league.name());
        env.put("FOOTBALL_LEAGUES", String.join(",", league.competitions()));
        env.put("LEAGUE_PORT", Integer.toString(league.port()));
        env.put("DATA_DIR", folder.toString());
        env.put("BIND_ADDRESS", bindAddress);
        env.put("SERVER2_HOST", "127.0.0.1");
        env.put("SERVER2_PORT", Integer.toString(server2Port));
        env.put("PARENT_PID", Long.toString(ProcessHandle.current().pid()));
        builder.redirectErrorStream(true);
        builder.redirectOutput(ProcessBuilder.Redirect.appendTo(folder.resolve("league.log").toFile()));
        processes.put(league.id(), builder.start());
    }

    @Override
    public boolean isRunning(int leagueId) {
        Process process = processes.get(leagueId);
        return process != null && process.isAlive();
    }

    @Override
    public boolean isPortFree(int port) {
        try (ServerSocket probe = new ServerSocket(port, 1, InetAddress.getByName(bindAddress))) {
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    @Override
    public void remove(int leagueId) {
        stop(processes.remove(leagueId));
        try {
            delete(folder(leagueId));
        } catch (IOException | UncheckedIOException e) {
            LOG.log(Level.WARNING, "Could not delete the data of league " + leagueId, e);
        }
    }

    @Override
    public void shutdown() {
        processes.values().forEach(ProcessLeagueLauncher::stop);
        processes.clear();
    }

    private Path folder(int leagueId) {
        return dataRoot.resolve("league-" + leagueId);
    }

    private static void stop(Process process) {
        if (process == null) {
            return;
        }
        process.destroy();
        try {
            if (!process.waitFor(5, TimeUnit.SECONDS)) {
                process.destroyForcibly();
            }
        } catch (InterruptedException e) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
        }
    }

    private static void delete(Path folder) throws IOException {
        if (!Files.exists(folder)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(folder)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(path);
            }
        }
    }
}
