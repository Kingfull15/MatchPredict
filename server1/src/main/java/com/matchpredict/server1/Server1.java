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
import java.util.concurrent.ConcurrentLinkedDeque;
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

    private record MatchDay(String id, LocalDate date, List<Match> matches) {
    }

    private record Outgoing(String type, String packetId, Object payload) {
    }

    private final HikariDataSource dataSource;
    private final LeagueRepository leagues;
    private final MatchSource source;
    private final Clock clock;
    private final SocketServer server;
    private final ConcurrentLinkedDeque<Outgoing> outbox = new ConcurrentLinkedDeque<>();
    private final ScheduledExecutorService sender = Executors.newSingleThreadScheduledExecutor();
    private volatile Connection server2;
    /** The match day whose results have not been published yet. Kept in memory in this prototype. */
    private MatchDay openDay;

    public Server1(String dbUrl, String dbUser, String dbPassword, String bindAddress, int port,
                   MatchSource source, Clock clock) throws IOException {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(dbUrl);
        config.setUsername(dbUser);
        config.setPassword(dbPassword);
        config.setMaximumPoolSize(5);
        this.dataSource = new HikariDataSource(config);
        Flyway.configure().dataSource(dataSource).locations("classpath:db/server1").load().migrate();
        this.leagues = new LeagueRepository(dataSource);
        this.source = source;
        this.clock = clock;
        this.server = new SocketServer(bindAddress, port, this::handle);
    }

    public void start() {
        server.start();
        sender.scheduleWithFixedDelay(this::deliver, 100, 500, TimeUnit.MILLISECONDS);
    }

    public int port() {
        return server.port();
    }

    /** What the 08:00 job will do. Returns a line describing the outcome. */
    public synchronized String publishMatches() throws Exception {
        if (openDay != null) {
            return "A match day is already open. Publish its results first.";
        }
        LocalDate date = LocalDate.now(clock.withZone(ZONE));
        MatchDay day = new MatchDay(date + "-" + UUID.randomUUID().toString().substring(0, 8), date,
                source.fetchMatches(date));
        int count = 0;
        for (LeagueRegistration league : leagues.findAll()) {
            count += queueMatches(day, league) ? 1 : 0;
        }
        openDay = day;
        return "Match day " + day.id() + ": " + day.matches().size() + " matches, queued for " + count + " league(s).";
    }

    /** What the 01:00 job will do, with scores from the match source. */
    public synchronized String publishResults() throws Exception {
        if (openDay == null) {
            return "There is no open match day.";
        }
        return publishResults(source.fetchResults(openDay.matches()));
    }

    /** The matches of the open day, in the order manual results must be given. */
    public synchronized List<Match> openMatches() {
        return openDay == null ? List.of() : List.copyOf(openDay.matches());
    }

    public synchronized String publishResults(List<MatchResult> results) throws SQLException {
        if (openDay == null) {
            return "There is no open match day.";
        }
        int count = 0;
        for (LeagueRegistration league : leagues.findAll()) {
            Set<String> ids = matchesFor(openDay, league).stream().map(m -> m.matchId).collect(Collectors.toSet());
            if (ids.isEmpty()) {
                continue;
            }
            ResultsPacket packet = new ResultsPacket();
            packet.leagueId = league.leagueId;
            packet.matchDayId = openDay.id();
            packet.results = results.stream().filter(r -> ids.contains(r.matchId)).collect(Collectors.toList());
            outbox.add(new Outgoing(MessageType.RESULTS, UUID.randomUUID().toString(), packet));
            count++;
        }
        String line = "Results for " + openDay.id() + " queued for " + count + " league(s).";
        openDay = null;
        return line;
    }

    public int undeliveredPackets() {
        return outbox.size();
    }

    private static List<Match> matchesFor(MatchDay day, LeagueRegistration league) {
        return day.matches().stream()
                .filter(match -> league.competitions.contains(match.competition))
                .collect(Collectors.toCollection(ArrayList::new));
    }

    private boolean queueMatches(MatchDay day, LeagueRegistration league) {
        MatchesPacket packet = new MatchesPacket();
        packet.leagueId = league.leagueId;
        packet.matchDayId = day.id();
        packet.date = day.date().toString();
        packet.matches = matchesFor(day, league);
        if (packet.matches.isEmpty()) {
            return false;
        }
        outbox.add(new Outgoing(MessageType.MATCHES, UUID.randomUUID().toString(), packet));
        return true;
    }

    private synchronized void sendToday(int leagueId) throws SQLException {
        if (openDay == null || !openDay.date().equals(LocalDate.now(clock.withZone(ZONE)))) {
            return;
        }
        for (LeagueRegistration league : leagues.findAll()) {
            if (league.leagueId == leagueId) {
                queueMatches(openDay, league);
            }
        }
    }

    /** Sends queued packets in order; one stays queued until Server 2 acknowledges it. */
    private void deliver() {
        Outgoing next;
        while ((next = outbox.peek()) != null) {
            Connection connection = server2;
            if (connection == null || connection.isClosed()) {
                return;
            }
            try {
                connection.sendPacket(next.type(), next.packetId(), next.payload(), ACK_TIMEOUT_MS);
                outbox.poll();
            } catch (IOException | ServiceException e) {
                LOG.info("Packet not delivered yet, will retry: " + e.getMessage());
                return;
            }
        }
    }

    private Object handle(Connection connection, Envelope message) throws Exception {
        if (MessageType.SERVER2_HELLO.equals(message.type)) {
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
        sender.shutdownNow();
        server.close();
        dataSource.close();
    }
}
