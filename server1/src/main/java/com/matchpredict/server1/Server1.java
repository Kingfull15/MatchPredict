package com.matchpredict.server1;

import com.matchpredict.common.dto.LeagueRef;
import com.matchpredict.common.dto.LeagueRegistration;
import com.matchpredict.common.dto.Match;
import com.matchpredict.common.dto.MatchResult;
import com.matchpredict.common.dto.MatchesPacket;
import com.matchpredict.common.dto.ResultsPacket;
import com.matchpredict.common.net.Connection;
import com.matchpredict.common.net.ServiceException;
import com.matchpredict.common.net.SocketServer;
import com.matchpredict.common.protocol.Envelope;
import com.matchpredict.common.protocol.ErrorCode;
import com.matchpredict.common.protocol.Json;
import com.matchpredict.common.protocol.MessageType;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.flywaydb.core.Flyway;

import com.matchpredict.common.dto.ServerHello;
import com.matchpredict.common.config.Secrets;
import com.matchpredict.common.protocol.Competition;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.logging.Level;
import java.io.Closeable;
import java.io.IOException;
import java.sql.SQLException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import java.util.stream.Collectors;

/** Matches and results server: builds one packet per league and delivers it to Server 2. */
public final class Server1 implements Closeable {
    public static final ZoneId ZONE = ZoneId.of("Europe/Skopje");

    private static final Logger LOG = Logger.getLogger(Server1.class.getName());
    private static final long ACK_TIMEOUT_MS = 10_000;
    private static final long SCHEDULE_SECONDS = 20;

    private final HikariDataSource dataSource;
    private final LeagueRepository leagues;
    private final Database database;
    private final MatchSource source;
    private final Clock clock;
    private final String secret;
    private final SocketServer server;
    private final Scheduler scheduler;
    private final ScheduledExecutorService sender = Executors.newSingleThreadScheduledExecutor();
    private final ScheduledExecutorService jobs = Executors.newSingleThreadScheduledExecutor();
    private volatile Connection server2;

    public Server1(String dbUrl, String dbUser, String dbPassword, String bindAddress, int port,
                   String secret, MatchSource source, Clock clock) throws IOException {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(dbUrl);
        config.setUsername(dbUser);
        config.setPassword(dbPassword);
        config.setMaximumPoolSize(5);
        this.dataSource = new HikariDataSource(config);
        Flyway.configure().dataSource(dataSource).locations("classpath:db/server1").load().migrate();
        this.leagues = new LeagueRepository(dataSource);
        this.database = new Database(dataSource);
        this.source = source;
        this.clock = clock;
        this.secret = secret;
        this.server = new SocketServer(bindAddress, port, this::handle);
        this.scheduler = new Scheduler(this, database, clock);
    }

    public void start() {
        server.start();
        sender.scheduleWithFixedDelay(this::deliver, 100, 500, TimeUnit.MILLISECONDS);
    }

    /** Runs the 08:00, 01:00 and 06:00 jobs from now on. */
    public void startSchedule() {
        jobs.scheduleWithFixedDelay(scheduler::tick, 2, SCHEDULE_SECONDS, TimeUnit.SECONDS);
    }

    /** Does whatever is due at this moment. */
    public void runDueJobs() {
        scheduler.tick();
    }

    public int port() {
        return server.port();
    }

    /** Fetches and sends today's matches now. Returns a line describing the outcome. */
    public synchronized String publishMatches() throws Exception {
        if (database.openDay() != null) {
            return "A match day is already open. Publish its results first.";
        }
        return publish(today(), Competition.ALL);
    }

    /** The 08:00 job: only the competitions somebody follows are asked for. */
    synchronized void fetchScheduledDay(LocalDate date) throws Exception {
        Set<String> followed = new LinkedHashSet<>();
        for (LeagueRegistration league : leagues.findAll()) {
            followed.addAll(league.competitions);
        }
        LOG.info(publish(date, followed));
    }

    private String publish(LocalDate date, Collection<String> competitions) throws Exception {
        List<Match> matches = competitions.isEmpty() ? List.of() : source.fetchMatches(date, competitions);
        MatchDay day = new MatchDay(date + "-" + UUID.randomUUID().toString().substring(0, 8), date,
                new LinkedHashSet<>(competitions), matches);
        List<Database.Packet> packets = new ArrayList<>();
        for (LeagueRegistration league : leagues.findAll()) {
            addMatchesPacket(packets, day, league);
        }
        database.saveDay(day, packets);
        return "Match day " + day.id() + ": " + matches.size() + " matches, queued for "
                + packets.size() + " league(s).";
    }

    /** Sends results now, voiding any match that is not settled. */
    public synchronized String publishResults() throws Exception {
        MatchDay day = database.openDay();
        if (day == null) {
            return "There is no open match day.";
        }
        return close(day, source.fetchResults(day.matches()));
    }

    /** Sends results given by hand. */
    public synchronized String publishResults(List<MatchResult> results) throws SQLException {
        MatchDay day = database.openDay();
        return day == null ? "There is no open match day." : close(day, results);
    }

    /**
     * The 01:00 job. Unless this is the last attempt, nothing is sent while a match is still
     * unsettled. Returns whether the day was closed.
     */
    synchronized boolean sendResults(MatchDay day, boolean lastAttempt) throws Exception {
        List<MatchResult> results = day.matches().isEmpty() ? List.of() : source.fetchResults(day.matches());
        if (!lastAttempt && results.size() < day.matches().size()) {
            return false;
        }
        LOG.info(close(day, results));
        return true;
    }

    private String close(MatchDay day, List<MatchResult> results) throws SQLException {
        List<Database.Packet> packets = new ArrayList<>();
        for (LeagueRegistration league : leagues.findAll()) {
            List<Match> matches = matchesFor(day, league);
            if (matches.isEmpty()) {
                continue;
            }
            ResultsPacket packet = new ResultsPacket();
            packet.leagueId = league.leagueId;
            packet.matchDayId = day.id();
            packet.results = new ArrayList<>();
            for (Match match : matches) {
                packet.results.add(results.stream().filter(r -> r.matchId.equals(match.matchId))
                        .findFirst().orElseGet(() -> MatchResult.voided(match.matchId)));
            }
            packets.add(new Database.Packet(MessageType.RESULTS, packet));
        }
        database.closeDay(day, packets);
        return "Results for " + day.id() + " queued for " + packets.size() + " league(s).";
    }

    /** The matches of the open day, in the order manual results must be given. */
    public synchronized List<Match> openMatches() throws SQLException {
        MatchDay day = database.openDay();
        return day == null ? List.of() : day.matches();
    }

    public int undeliveredPackets() {
        try {
            return database.queuedPackets();
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), ZONE);
    }

    private static List<Match> matchesFor(MatchDay day, LeagueRegistration league) {
        return day.matches().stream()
                .filter(match -> league.competitions.contains(match.competition))
                .collect(Collectors.toList());
    }

    private static void addMatchesPacket(List<Database.Packet> packets, MatchDay day, LeagueRegistration league) {
        MatchesPacket packet = new MatchesPacket();
        packet.leagueId = league.leagueId;
        packet.matchDayId = day.id();
        packet.date = day.date().toString();
        packet.matches = matchesFor(day, league);
        if (!packet.matches.isEmpty()) {
            packets.add(new Database.Packet(MessageType.MATCHES, packet));
        }
    }

    /**
     * Gives a league created during the day today's matches. If it follows a competition nobody
     * followed this morning, that one is fetched now and added to the day.
     */
    private synchronized void sendToday(int leagueId) throws SQLException {
        MatchDay day = database.openDay();
        if (day == null || !day.date().equals(today())) {
            return;
        }
        for (LeagueRegistration league : leagues.findAll()) {
            if (league.leagueId != leagueId) {
                continue;
            }
            Set<String> missing = new LinkedHashSet<>(league.competitions);
            missing.removeAll(day.competitions());
            if (!missing.isEmpty()) {
                try {
                    List<Match> matches = new ArrayList<>(day.matches());
                    matches.addAll(source.fetchMatches(day.date(), missing));
                    Set<String> competitions = new LinkedHashSet<>(day.competitions());
                    competitions.addAll(missing);
                    day = new MatchDay(day.id(), day.date(), competitions, matches);
                } catch (Exception e) {
                    LOG.log(Level.WARNING, "Could not fetch " + missing + " for league " + leagueId, e);
                }
            }
            List<Database.Packet> packets = new ArrayList<>();
            addMatchesPacket(packets, day, league);
            database.saveDay(day, packets);
        }
    }

    /** Sends queued packets in order; one stays queued until Server 2 acknowledges it. */
    private void deliver() {
        try {
            Connection connection;
            Database.Outgoing next;
            while ((connection = server2) != null && !connection.isClosed()
                    && (next = database.nextPacket()) != null) {
                connection.sendPacket(next.type(), next.packetId(), Json.MAPPER.readTree(next.payload()),
                        ACK_TIMEOUT_MS);
                database.removePacket(next.id());
            }
        } catch (Exception e) {
            LOG.info("Packet not delivered yet, will retry: " + e.getMessage());
        }
    }

    private Object handle(Connection connection, Envelope message) throws Exception {
        if (MessageType.SERVER2_HELLO.equals(message.type)) {
            if (!Secrets.matches(secret, Json.read(message.payload, ServerHello.class).secret)) {
                LOG.warning("Rejected a connection with the wrong server secret");
                throw new ServiceException(ErrorCode.UNAUTHORIZED, "Wrong server secret");
            }
            server2 = connection;
            LOG.info("Server 2 connected");
            return null;
        }
        if (connection != server2) {
            throw new ServiceException(ErrorCode.UNAUTHORIZED, "Say hello first");
        }
        switch (message.type) {
            case MessageType.ADD_LEAGUE:
                leagues.save(Json.read(message.payload, LeagueRegistration.class));
                return null;
            case MessageType.REMOVE_LEAGUE:
                leagues.delete(Json.read(message.payload, LeagueRef.class).leagueId);
                return null;
            case MessageType.SEND_TODAY:
                sendToday(Json.read(message.payload, LeagueRef.class).leagueId);
                return null;
            default:
                throw new ServiceException(ErrorCode.BAD_REQUEST, "Unknown message " + message.type);
        }
    }

    @Override
    public void close() throws IOException {
        jobs.shutdownNow();
        sender.shutdownNow();
        server.close();
        dataSource.close();
    }
}
