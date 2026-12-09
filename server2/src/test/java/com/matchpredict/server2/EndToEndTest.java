package com.matchpredict.server2;

import com.matchpredict.common.dto.CreateLeagueRequest;
import com.matchpredict.common.dto.DayView;
import com.matchpredict.common.dto.Decision;
import com.matchpredict.common.dto.JoinRequest;
import com.matchpredict.common.dto.Leaderboard;
import com.matchpredict.common.dto.LeagueInfo;
import com.matchpredict.common.dto.LeagueList;
import com.matchpredict.common.dto.LoginRequest;
import com.matchpredict.common.dto.Match;
import com.matchpredict.common.dto.MatchResult;
import com.matchpredict.common.dto.PendingList;
import com.matchpredict.common.dto.Prediction;
import com.matchpredict.common.dto.RegisterRequest;
import com.matchpredict.common.dto.SavePredictionsRequest;
import com.matchpredict.common.dto.Session;
import com.matchpredict.common.dto.TokenRequest;
import com.matchpredict.common.net.Connection;
import com.matchpredict.common.net.ServiceException;
import com.matchpredict.common.protocol.ErrorCode;
import com.matchpredict.common.protocol.MessageType;
import com.matchpredict.league.LeagueServer;
import com.matchpredict.server1.Server1;
import com.matchpredict.server1.mock.MockMatchSource;
import com.matchpredict.common.config.Secrets;
import com.matchpredict.common.dto.ChatMessage;
import com.matchpredict.common.dto.ChatMessageList;
import com.matchpredict.common.dto.IdList;
import com.matchpredict.common.dto.LeagueHello;
import com.matchpredict.common.dto.LeagueRef;
import com.matchpredict.common.dto.MemberList;
import com.matchpredict.common.dto.MemberRef;
import com.matchpredict.common.dto.ServerHello;
import com.matchpredict.common.protocol.Json;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/** All three servers talking over real sockets, with real PostgreSQL databases. */
class EndToEndTest {
    private static final long TIMEOUT = 15_000;
    private static final PostgreSQLContainer DB1 = new PostgreSQLContainer("postgres:17-alpine");
    private static final PostgreSQLContainer DB2 = new PostgreSQLContainer("postgres:17-alpine");

    /** A clock the test moves forward to pass the kickoff. */
    private static final class TestClock extends Clock {
        final AtomicLong millis = new AtomicLong(Instant.parse("2026-12-01T07:00:00Z").toEpochMilli());

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return Clock.fixed(instant(), zone);
        }

        @Override
        public Instant instant() {
            return Instant.ofEpochMilli(millis.get());
        }
    }

    /** Runs league servers inside the test instead of as separate processes. */
    private final class InProcessLauncher implements LeagueLauncher {
        final Map<Integer, LeagueServer> running = new ConcurrentHashMap<>();
        final Map<Integer, LeagueSpec> specs = new ConcurrentHashMap<>();
        volatile boolean broken;

        @Override
        public void create(LeagueSpec league) throws Exception {
            if (broken) {
                throw new IOException("simulated deployment failure");
            }
            restart(league);
        }

        @Override
        public void restart(LeagueSpec league) throws Exception {
            LeagueServer server = new LeagueServer(league.id(), league.token(), data.resolve("league-" + league.id()),
                    "127.0.0.1", league.port(), "127.0.0.1", server2.port(), clock);
            server.start();
            running.put(league.id(), server);
            specs.put(league.id(), league);
        }

        void stop(int id) throws IOException {
            running.remove(id).close();
        }

        @Override
        public boolean isRunning(int leagueId) {
            return running.containsKey(leagueId);
        }

        @Override
        public boolean isPortFree(int port) {
            try (java.net.ServerSocket probe = new java.net.ServerSocket(port)) {
                return true;
            } catch (IOException e) {
                return false;
            }
        }

        @Override
        public void remove(int leagueId) {
            if (running.containsKey(leagueId)) {
                try {
                    stop(leagueId);
                } catch (IOException e) {
                    throw new AssertionError(e);
                }
            }
        }

        @Override
        public void shutdown() {
            new ArrayList<>(running.keySet()).forEach(this::remove);
        }
    }

    @TempDir
    Path data;
    private final TestClock clock = new TestClock();
    private final List<Connection> opened = new ArrayList<>();
    private final InProcessLauncher launcher = new InProcessLauncher();
    private Server1 server1;
    private Server2 server2;

    @BeforeAll
    static void startDatabases() {
        DB1.start();
        DB2.start();
    }

    @AfterAll
    static void stopDatabases() {
        DB1.stop();
        DB2.stop();
    }

    @BeforeEach
    void startServers() throws Exception {
        clean(DB1);
        clean(DB2);
        server1 = new Server1(DB1.getJdbcUrl(), DB1.getUsername(), DB1.getPassword(), "127.0.0.1", 0,
                Secrets.DEVELOPMENT, new MockMatchSource(clock, Duration.ofMinutes(5)), clock);
        server1.start();
        Server2.Config config = new Server2.Config();
        config.dbUrl = DB2.getJdbcUrl();
        config.dbUser = DB2.getUsername();
        config.dbPassword = DB2.getPassword();
        config.server1Port = server1.port();
        config.publicHost = "127.0.0.1";
        config.firstLeaguePort = 33000;
        config.lastLeaguePort = 33099;
        // Tests stop league servers on purpose; they must stay stopped.
        config.reconcileMillis = 3_600_000;
        server2 = new Server2(config);
        server2.start(launcher);
    }

    @AfterEach
    void stopServers() throws IOException {
        opened.forEach(Connection::close);
        server2.close();
        server1.close();
    }

    @Test
    void aWholeMatchDay() throws Exception {
        Connection ana = client();
        Session anaSession = register(ana, "ana");
        Connection ben = client();
        Session benSession = register(ben, "ben");

        LeagueInfo league = create(ana, "Friends", "PL", "CL");
        assertTrue(league.admin);

        ben.request(MessageType.JOIN_LEAGUE, new JoinRequest(league.joinCode.toLowerCase()), TIMEOUT);
        assertError(ErrorCode.ALREADY_REQUESTED,
                () -> ben.request(MessageType.JOIN_LEAGUE, new JoinRequest(league.joinCode), TIMEOUT));
        long requestId = ana.request(MessageType.PENDING_REQUESTS, null, PendingList.class, TIMEOUT)
                .requests.get(0).id;
        assertError(ErrorCode.NOT_ADMIN,
                () -> ben.request(MessageType.DECIDE_REQUEST, new Decision(requestId, true), TIMEOUT));
        ana.request(MessageType.DECIDE_REQUEST, new Decision(requestId, true), TIMEOUT);

        LeagueInfo asBen = ben.request(MessageType.MY_LEAGUES, null, LeagueList.class, TIMEOUT).leagues.get(0);
        assertNull(asBen.joinCode, "only the admin sees the code");

        Connection anaLeague = enter(league, anaSession);
        Connection benLeague = enter(asBen, benSession);

        server1.publishMatches();
        await(() -> day(anaLeague).matchDayId != null);
        DayView day = day(anaLeague);
        assertEquals(4, day.matches.size(), "only Premier League and Champions League");

        // Ana predicts every match exactly; Ben gets only the outcome of home wins.
        List<MatchResult> results = new ArrayList<>();
        for (Match match : server1.openMatches()) {
            results.add(MatchResult.finished(match.matchId, 2, 1));
        }
        save(anaLeague, day, 2, 1);
        save(benLeague, day, 1, 0);

        clock.millis.set(day.lockAtMillis);
        assertError(ErrorCode.LOCKED, () -> save(benLeague, day, 2, 1));
        assertEquals(1, day(anaLeague).matches.get(0).others.size());

        server1.publishResults(results);
        await(() -> day(anaLeague).scored);
        Leaderboard board = board(benLeague);
        assertEquals(List.of("1 ana 12", "2 ben 4"),
                board.entries.stream().map(e -> e.rank + " " + e.username + " " + e.points).toList());

        // The league server restarts and nothing is lost.
        launcher.stop(league.id);
        launcher.restart(launcher.specs.get(league.id));
        Connection again = enterWhenReady(league, anaSession);
        assertEquals(12, board(again).entries.get(0).points);
    }

    @Test
    void packetsWaitForALeagueServerThatIsDown() throws Exception {
        Connection ana = client();
        Session session = register(ana, "ana");
        LeagueInfo league = create(ana, "Offline", "SA");

        launcher.stop(league.id);
        server1.publishMatches();
        await(() -> server1.undeliveredPackets() == 0);
        launcher.restart(launcher.specs.get(league.id));

        Connection inLeague = enterWhenReady(league, session);
        await(() -> day(inLeague).matches.size() == 2);
    }

    @Test
    void aLeagueCreatedAfterKickoffSeesTodaysMatchesLocked() throws Exception {
        server1.publishMatches();
        clock.millis.addAndGet(Duration.ofHours(1).toMillis());

        Connection ana = client();
        Session session = register(ana, "ana");
        LeagueInfo league = create(ana, "Latecomers", "PL");
        Connection inLeague = enter(league, session);

        await(() -> day(inLeague).matchDayId != null);
        assertTrue(day(inLeague).locked);
    }

    @Test
    void failedCreationIsRolledBack() throws Exception {
        Connection ana = client();
        register(ana, "ana");
        launcher.broken = true;

        assertError(ErrorCode.CREATION_FAILED, () -> create(ana, "Broken", "PL"));

        assertEquals(0, count(DB1, "leagues"));
        assertEquals(0, count(DB2, "leagues"));
        assertEquals(0, count(DB2, "league_members"));
    }

    @Test
    void accountsAndAccessRules() throws Exception {
        Connection ana = client();
        Session session = register(ana, "ana");
        assertError(ErrorCode.USERNAME_TAKEN, () -> client().request(MessageType.REGISTER,
                new RegisterRequest("ANA", "other@example.com", "secret1"), TIMEOUT));
        assertError(ErrorCode.EMAIL_TAKEN, () -> client().request(MessageType.REGISTER,
                new RegisterRequest("other", "ana@example.com", "secret1"), TIMEOUT));
        assertError(ErrorCode.WRONG_CREDENTIALS, () -> client().request(MessageType.LOGIN,
                new LoginRequest("ana", "wrong-password"), TIMEOUT));
        assertError(ErrorCode.UNAUTHORIZED,
                () -> client().request(MessageType.MY_LEAGUES, null, TIMEOUT));
        assertNotNull(client().request(MessageType.LOGIN,
                new LoginRequest("Ana", "secret1"), Session.class, TIMEOUT).token);

        LeagueInfo league = create(ana, "Private club", "PL");
        Session stranger = register(client(), "eve");
        assertError(ErrorCode.NOT_MEMBER, () -> enter(league, stranger));

        ana.request(MessageType.LOGOUT, null, TIMEOUT);
        assertError(ErrorCode.UNAUTHORIZED, () -> enter(league, session));
    }

    @Test
    void membersCanBeKickedLeaveAndTakeOver() throws Exception {
        Connection ana = client();
        Session anaSession = register(ana, "ana");
        Connection ben = client();
        Session benSession = register(ben, "ben");
        LeagueInfo league = create(ana, "Club", "PL");
        join(ana, ben, league);
        Connection anaLeague = enter(league, anaSession);
        Connection benLeague = enter(league, benSession);
        await(() -> boardSize(anaLeague) == 2);

        assertError(ErrorCode.NOT_ADMIN, () -> ben.request(MessageType.KICK_MEMBER,
                new MemberRef(league.id, anaSession.userId), TIMEOUT));
        assertError(ErrorCode.ADMIN_CANNOT_LEAVE,
                () -> ana.request(MessageType.LEAVE_LEAGUE, new LeagueRef(league.id), TIMEOUT));

        ana.request(MessageType.KICK_MEMBER, new MemberRef(league.id, benSession.userId), TIMEOUT);
        await(() -> boardSize(anaLeague) == 1);
        await(benLeague::isClosed);
        assertError(ErrorCode.NOT_MEMBER, () -> enter(league, benSession));

        join(ana, ben, league);
        ana.request(MessageType.TRANSFER_ADMIN, new MemberRef(league.id, benSession.userId), TIMEOUT);
        assertEquals(benSession.userId, ben.request(MessageType.LEAGUE_MEMBERS, new LeagueRef(league.id),
                MemberList.class, TIMEOUT).adminId);
        ana.request(MessageType.LEAVE_LEAGUE, new LeagueRef(league.id), TIMEOUT);
        assertError(ErrorCode.NOT_ADMIN,
                () -> ana.request(MessageType.DELETE_LEAGUE, new LeagueRef(league.id), TIMEOUT));

        ben.request(MessageType.DELETE_LEAGUE, new LeagueRef(league.id), TIMEOUT);
        assertEquals(0, count(DB1, "leagues"));
        assertEquals(0, count(DB2, "leagues"));
        assertTrue(launcher.running.isEmpty());
    }

    @Test
    void chats() throws Exception {
        List<ChatMessage> global = new CopyOnWriteArrayList<>();
        Connection ana = client();
        Session anaSession = register(ana, "ana");
        Connection ben = listening(server2.port(), MessageType.GLOBAL_MESSAGE, global);
        Session benSession = register(ben, "ben");
        ana.request(MessageType.SEND_GLOBAL, message("g1", 0, " hello all "), TIMEOUT);
        await(() -> global.size() == 1);
        assertEquals("ana: hello all", global.get(0).fromName + ": " + global.get(0).text);

        LeagueInfo league = create(ana, "Talkers", "PL");
        join(ana, ben, league);
        Connection anaLeague = enter(league, anaSession);

        // Ben is not connected to the league: the private message waits.
        await(() -> boardSize(anaLeague) == 2);
        anaLeague.request(MessageType.SEND_PRIVATE, message("p1", benSession.userId, "psst"), TIMEOUT);
        launcher.stop(league.id);
        launcher.restart(launcher.specs.get(league.id));

        List<ChatMessage> room = new CopyOnWriteArrayList<>();
        Connection benLeague = listening(league.port, MessageType.LEAGUE_MESSAGE, room);
        authWhenReady(benLeague, benSession);
        ChatMessageList held = benLeague.request(MessageType.PENDING_PRIVATE, null, ChatMessageList.class, TIMEOUT);
        assertEquals("psst", held.messages.get(0).text);
        assertEquals(anaSession.userId, held.messages.get(0).fromUserId);
        benLeague.request(MessageType.PRIVATE_ACK, new IdList(List.of("p1")), TIMEOUT);
        assertTrue(benLeague.request(MessageType.PENDING_PRIVATE, null, ChatMessageList.class, TIMEOUT)
                .messages.isEmpty());

        Connection anaAgain = enterWhenReady(league, anaSession);
        anaAgain.request(MessageType.SEND_LEAGUE, message("l1", 0, "match day!"), TIMEOUT);
        await(() -> room.size() == 1);
        assertError(ErrorCode.INVALID_MESSAGE,
                () -> anaAgain.request(MessageType.SEND_LEAGUE, message("l2", 0, "  "), TIMEOUT));
        assertError(ErrorCode.NOT_MEMBER,
                () -> anaAgain.request(MessageType.SEND_PRIVATE, message("p2", 9999, "hi"), TIMEOUT));
    }

    @Test
    void impostorsAreRefused() throws Exception {
        Connection ana = client();
        register(ana, "ana");
        LeagueInfo league = create(ana, "Guarded", "PL");

        assertError(ErrorCode.UNAUTHORIZED, () -> client().request(MessageType.LEAGUE_HELLO,
                new LeagueHello(league.id, "guess"), TIMEOUT));
        assertError(ErrorCode.UNAUTHORIZED, () -> open(server1.port()).request(MessageType.SERVER2_HELLO,
                new ServerHello("guess"), TIMEOUT));
    }

    private void join(Connection admin, Connection player, LeagueInfo league) throws Exception {
        player.request(MessageType.JOIN_LEAGUE, new JoinRequest(league.joinCode), TIMEOUT);
        long id = admin.request(MessageType.PENDING_REQUESTS, null, PendingList.class, TIMEOUT).requests.get(0).id;
        admin.request(MessageType.DECIDE_REQUEST, new Decision(id, true), TIMEOUT);
    }

    private static int boardSize(Connection league) {
        try {
            return board(league).entries.size();
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private Connection listening(int port, String type, List<ChatMessage> into) throws IOException {
        Connection connection = Connection.open("127.0.0.1", port, (c, m) -> {
            if (type.equals(m.type)) {
                into.add(Json.read(m.payload, ChatMessage.class));
            }
            return null;
        });
        opened.add(connection);
        return connection;
    }

    private static void authWhenReady(Connection connection, Session session) throws Exception {
        long deadline = System.currentTimeMillis() + TIMEOUT;
        while (true) {
            try {
                connection.request(MessageType.AUTH, new TokenRequest(session.token), TIMEOUT);
                return;
            } catch (ServiceException e) {
                if (!e.code().equals(ErrorCode.UPSTREAM_UNAVAILABLE) || System.currentTimeMillis() > deadline) {
                    throw e;
                }
                Thread.sleep(100);
            }
        }
    }

    private static ChatMessage message(String id, int to, String text) {
        ChatMessage message = new ChatMessage();
        message.id = id;
        message.toUserId = to;
        message.text = text;
        return message;
    }

    private interface Call {
        void run() throws Exception;
    }

    private static void assertError(String code, Call call) {
        ServiceException error = assertThrows(ServiceException.class, call::run);
        assertEquals(code, error.code());
    }

    private Connection client() throws IOException {
        return open(server2.port());
    }

    private Connection open(int port) throws IOException {
        Connection connection = Connection.open("127.0.0.1", port, (c, m) -> null);
        opened.add(connection);
        return connection;
    }

    private Session register(Connection connection, String name) throws Exception {
        // Server 1 connects in the background; league creation needs it.
        return connection.request(MessageType.REGISTER,
                new RegisterRequest(name, name + "@example.com", "secret1"), Session.class, TIMEOUT);
    }

    private LeagueInfo create(Connection admin, String name, String... competitions) throws Exception {
        Thread.sleep(300);
        return admin.request(MessageType.CREATE_LEAGUE,
                new CreateLeagueRequest(name, List.of(competitions)), LeagueInfo.class, TIMEOUT);
    }

    private Connection enter(LeagueInfo league, Session session) throws Exception {
        Connection connection = open(league.port);
        connection.request(MessageType.AUTH, new TokenRequest(session.token), TIMEOUT);
        return connection;
    }

    /** A restarted league server needs a moment to reconnect to Server 2. */
    private Connection enterWhenReady(LeagueInfo league, Session session) throws Exception {
        long deadline = System.currentTimeMillis() + TIMEOUT;
        while (true) {
            try {
                return enter(league, session);
            } catch (ServiceException e) {
                if (!e.code().equals(ErrorCode.UPSTREAM_UNAVAILABLE) || System.currentTimeMillis() > deadline) {
                    throw e;
                }
                Thread.sleep(100);
            }
        }
    }

    private static DayView day(Connection league) {
        try {
            return league.request(MessageType.GET_DAY, null, DayView.class, TIMEOUT);
        } catch (IOException | ServiceException e) {
            throw new AssertionError(e);
        }
    }

    private static Leaderboard board(Connection league) throws Exception {
        return league.request(MessageType.LEADERBOARD, null, Leaderboard.class, TIMEOUT);
    }

    private static void save(Connection league, DayView day, int home, int away) throws Exception {
        List<Prediction> predictions = day.matches.stream()
                .map(m -> new Prediction(m.match.matchId, home, away)).toList();
        league.request(MessageType.SAVE_PREDICTIONS,
                new SavePredictionsRequest(day.matchDayId, predictions), TIMEOUT);
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.currentTimeMillis() + TIMEOUT;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > deadline) {
                fail("Timed out");
            }
            Thread.sleep(50);
        }
    }

    private static void clean(PostgreSQLContainer db) throws SQLException {
        try (var connection = DriverManager.getConnection(db.getJdbcUrl(), db.getUsername(), db.getPassword());
             var statement = connection.createStatement()) {
            statement.execute("DROP SCHEMA public CASCADE; CREATE SCHEMA public");
        }
    }

    private static int count(PostgreSQLContainer db, String table) throws SQLException {
        try (var connection = DriverManager.getConnection(db.getJdbcUrl(), db.getUsername(), db.getPassword());
             var statement = connection.createStatement();
             var rows = statement.executeQuery("SELECT count(*) FROM " + table)) {
            rows.next();
            return rows.getInt(1);
        }
    }
}
