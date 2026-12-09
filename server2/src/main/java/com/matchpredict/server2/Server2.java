package com.matchpredict.server2;

import com.matchpredict.common.dto.CreateLeagueRequest;
import com.matchpredict.common.dto.Decision;
import com.matchpredict.common.dto.JoinReply;
import com.matchpredict.common.dto.JoinRequest;
import com.matchpredict.common.dto.LeagueInfo;
import com.matchpredict.common.dto.LeagueList;
import com.matchpredict.common.dto.LeagueRef;
import com.matchpredict.common.dto.LeagueRegistration;
import com.matchpredict.common.dto.LoginRequest;
import com.matchpredict.common.dto.Member;
import com.matchpredict.common.dto.MemberList;
import com.matchpredict.common.dto.PendingList;
import com.matchpredict.common.dto.RegisterRequest;
import com.matchpredict.common.dto.Session;
import com.matchpredict.common.dto.TokenRequest;
import com.matchpredict.common.dto.ValidateTokenRequest;
import com.matchpredict.common.net.Connection;
import com.matchpredict.common.net.PersistentConnection;
import com.matchpredict.common.net.ServiceException;
import com.matchpredict.common.net.SocketServer;
import com.matchpredict.common.protocol.Competition;
import com.matchpredict.common.protocol.Envelope;
import com.matchpredict.common.protocol.ErrorCode;
import com.matchpredict.common.protocol.Json;
import com.matchpredict.common.protocol.MessageType;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.flywaydb.core.Flyway;

import com.matchpredict.common.config.Secrets;
import com.matchpredict.common.dto.ChatMessage;
import com.matchpredict.common.dto.LeagueHello;
import com.matchpredict.common.dto.MemberRef;
import com.matchpredict.common.dto.ServerHello;
import com.matchpredict.common.protocol.ChatRules;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.io.Closeable;
import java.io.IOException;
import java.security.SecureRandom;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Gateway and orchestrator: accounts, leagues, joining and the packet relay. */
public final class Server2 implements Closeable {
    public static final class Config {
        public String dbUrl;
        public String dbUser;
        public String dbPassword;
        public String bindAddress = "127.0.0.1";
        public int port;
        public String server1Host = "127.0.0.1";
        public int server1Port;
        public String serverSecret = Secrets.DEVELOPMENT;
        /** How often leagues are checked and unfinished deletions retried. */
        public long reconcileMillis = 30_000;
        /** The address clients use to reach league servers. */
        public String publicHost = "10.0.2.2";
        public int firstLeaguePort = 32000;
        public int lastLeaguePort = 32099;
        public long launchTimeoutMillis = 30_000;
    }

    /** Remembers which user is on a client connection. */
    private record ClientSession(Member user, String token) {
    }

    /** Remembers which league server is on a connection. */
    private record LeagueLink(int leagueId) {
    }

    private static final Logger LOG = Logger.getLogger(Server2.class.getName());
    private static final long SERVER1_TIMEOUT_MS = 10_000;
    /** Longer, because Server 1 may have to ask the football API first. */
    private static final long SEND_TODAY_TIMEOUT_MS = 30_000;
    private static final String CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final int CODE_LENGTH = 6;
    private static final int MIN_NAME = 3;
    private static final int MAX_NAME = 40;

    private final Config config;
    private final HikariDataSource dataSource;
    private final AccountService accounts;
    private final LeagueRepository leagues;
    private final DeliveryService delivery;
    private final SocketServer server;
    private final PersistentConnection server1;
    private LeagueLauncher launcher;
    private final SecureRandom random = new SecureRandom();
    /** Completed when a newly started league server says hello. */
    private final Map<Integer, CompletableFuture<Void>> starting = new ConcurrentHashMap<>();
    private final Object allocation = new Object();
    /** Held while a deployment is restarted or torn down, so the two never overlap. */
    private final Object lifecycle = new Object();
    private final ScheduledExecutorService reconciler = Executors.newSingleThreadScheduledExecutor();
    /** Global chat goes out on its own thread so a slow client cannot delay the sender's reply. */
    private final ExecutorService broadcaster = Executors.newSingleThreadExecutor();

    public Server2(Config config) throws IOException {
        this.config = config;
        HikariConfig pool = new HikariConfig();
        pool.setJdbcUrl(config.dbUrl);
        pool.setUsername(config.dbUser);
        pool.setPassword(config.dbPassword);
        pool.setMaximumPoolSize(10);
        this.dataSource = new HikariDataSource(pool);
        Flyway.configure().dataSource(dataSource).locations("classpath:db/server2").load().migrate();
        Sql sql = new Sql(dataSource);
        this.accounts = new AccountService(sql);
        this.leagues = new LeagueRepository(sql);
        this.delivery = new DeliveryService(leagues);
        this.server = new SocketServer(config.bindAddress, config.port, this::handle);
        this.server1 = new PersistentConnection("Server 1", config.server1Host, config.server1Port,
                this::handleServer1,
                connection -> connection.request(MessageType.SERVER2_HELLO,
                        new ServerHello(config.serverSecret), SERVER1_TIMEOUT_MS));
    }

    public int port() {
        return server.port();
    }

    /** Opens the port, connects to Server 1 and brings back the servers of existing leagues. */
    public void start(LeagueLauncher leagueLauncher) throws SQLException {
        this.launcher = leagueLauncher;
        // A league still being created when Server 2 stopped never finished: discard it.
        for (LeagueRepository.League league : leagues.byStatus("CREATING")) {
            leagues.markDeleting(league.id());
        }
        server.start();
        server1.start();
        for (LeagueRepository.League league : leagues.byStatus("ACTIVE")) {
            restart(league);
        }
        reconciler.scheduleWithFixedDelay(this::reconcile, Math.min(2000, config.reconcileMillis),
                config.reconcileMillis, TimeUnit.MILLISECONDS);
    }

    /** Finishes deletions and brings back league servers that have disappeared. */
    private void reconcile() {
        try {
            for (LeagueRepository.League league : leagues.byStatus("DELETING")) {
                tearDown(league.id());
            }
            for (LeagueRepository.League league : leagues.byStatus("ACTIVE")) {
                synchronized (lifecycle) {
                    LeagueRepository.League now = leagues.find(league.id());
                    if (now != null && now.status().equals("ACTIVE") && !launcher.isRunning(now.id())) {
                        restart(now);
                    }
                }
            }
        } catch (Exception e) {
            LOG.log(Level.WARNING, "Checking the leagues failed", e);
        }
    }

    private void restart(LeagueRepository.League league) {
        try {
            launcher.restart(spec(league));
        } catch (Exception e) {
            LOG.log(Level.WARNING, "Could not restart league " + league.id(), e);
        }
    }

    /**
     * Removes the deployment, the volume, the records on Server 1 and finally the league here.
     * If a step fails the league stays in the DELETING state and is tried again later.
     */
    private void tearDown(int leagueId) {
        synchronized (lifecycle) {
            try {
                launcher.remove(leagueId);
                server1.get().request(MessageType.REMOVE_LEAGUE, new LeagueRef(leagueId), SERVER1_TIMEOUT_MS);
                leagues.delete(leagueId);
            } catch (Exception e) {
                LOG.warning("League " + leagueId + " is not fully removed yet: " + e.getMessage());
            }
        }
    }

    private Object handle(Connection connection, Envelope message) throws Exception {
        switch (message.type) {
            case MessageType.REGISTER:
                return logIn(connection, accounts.register(Json.read(message.payload, RegisterRequest.class)));
            case MessageType.LOGIN:
                return logIn(connection, accounts.login(Json.read(message.payload, LoginRequest.class)));
            case MessageType.AUTH: {
                String token = Json.read(message.payload, TokenRequest.class).token;
                Member user = accounts.authenticate(token);
                return logIn(connection, new Session(token, user.userId, user.username));
            }
            case MessageType.LEAGUE_HELLO:
                return leagueHello(connection, Json.read(message.payload, LeagueHello.class));
            case MessageType.VALIDATE_TOKEN:
                return validateToken(connection, Json.read(message.payload, ValidateTokenRequest.class));
            default:
                break;
        }
        if (!(connection.attachment() instanceof ClientSession session)) {
            throw new ServiceException(ErrorCode.UNAUTHORIZED, "Not logged in");
        }
        Member user = session.user();
        switch (message.type) {
            case MessageType.LOGOUT:
                accounts.logout(session.token());
                connection.attach(null);
                return null;
            case MessageType.CREATE_LEAGUE:
                return createLeague(user, Json.read(message.payload, CreateLeagueRequest.class));
            case MessageType.JOIN_LEAGUE:
                return join(user, Json.read(message.payload, JoinRequest.class).code);
            case MessageType.MY_LEAGUES: {
                LeagueList list = new LeagueList();
                for (LeagueRepository.League league : leagues.activeOf(user.userId)) {
                    list.leagues.add(info(league, user.userId));
                }
                return list;
            }
            case MessageType.PENDING_REQUESTS: {
                PendingList list = new PendingList();
                list.requests = leagues.pendingFor(user.userId);
                return list;
            }
            case MessageType.DECIDE_REQUEST:
                decide(user, Json.read(message.payload, Decision.class));
                return null;
            case MessageType.LEAGUE_MEMBERS:
                return members(user, Json.read(message.payload, LeagueRef.class).leagueId);
            case MessageType.KICK_MEMBER: {
                MemberRef target = Json.read(message.payload, MemberRef.class);
                if (target.userId == user.userId) {
                    throw new ServiceException(ErrorCode.BAD_REQUEST, "Use leave instead");
                }
                removeMember(user.userId, target.leagueId, target.userId);
                return null;
            }
            case MessageType.LEAVE_LEAGUE:
                removeMember(user.userId, Json.read(message.payload, LeagueRef.class).leagueId, user.userId);
                return null;
            case MessageType.TRANSFER_ADMIN: {
                MemberRef target = Json.read(message.payload, MemberRef.class);
                leagues.transferAdmin(target.leagueId, user.userId, target.userId);
                notifyMembers(target.leagueId, MessageType.LEAGUES_CHANGED);
                notifyUser(target.userId, MessageType.JOIN_REQUESTS_CHANGED);
                notifyUser(user.userId, MessageType.JOIN_REQUESTS_CHANGED);
                return null;
            }
            case MessageType.DELETE_LEAGUE:
                deleteLeague(user, Json.read(message.payload, LeagueRef.class).leagueId);
                return null;
            case MessageType.SEND_GLOBAL:
                return sendGlobal(user, Json.read(message.payload, ChatMessage.class));
            default:
                throw new ServiceException(ErrorCode.BAD_REQUEST, "Unknown message " + message.type);
        }
    }

    private MemberList members(Member user, int leagueId) throws SQLException, ServiceException {
        LeagueRepository.League league = leagues.find(leagueId);
        if (league == null || !leagues.isMember(leagueId, user.userId)) {
            throw new ServiceException(ErrorCode.NOT_MEMBER);
        }
        MemberList list = new MemberList();
        list.adminId = league.adminId();
        list.members = leagues.members(leagueId);
        return list;
    }

    private void removeMember(int actingUserId, int leagueId, int userId) throws SQLException, ServiceException {
        leagues.removeMember(leagueId, actingUserId, userId, UUID.randomUUID().toString(),
                MessageType.MEMBER_REMOVED, Json.write(new MemberRef(leagueId, userId)));
        delivery.wake(leagueId);
        notifyUser(userId, MessageType.LEAGUES_CHANGED);
        notifyMembers(leagueId, MessageType.LEAGUES_CHANGED);
    }

    private void deleteLeague(Member user, int leagueId) throws SQLException, ServiceException {
        leagues.beginDelete(leagueId, user.userId);
        notifyMembers(leagueId, MessageType.LEAGUES_CHANGED);
        notifyUser(user.userId, MessageType.JOIN_REQUESTS_CHANGED);
        tearDown(leagueId);
    }

    /** Global chat is live only: nothing is stored, and only connected users see it. */
    private ChatMessage sendGlobal(Member user, ChatMessage request) throws ServiceException {
        String text = ChatRules.clean(request.text);
        if (text == null || !ChatRules.validId(request.id)) {
            throw new ServiceException(ErrorCode.INVALID_MESSAGE, "Invalid message");
        }
        ChatMessage chat = new ChatMessage();
        chat.id = request.id;
        chat.fromUserId = user.userId;
        chat.fromName = user.username;
        chat.text = text;
        chat.sentAtMillis = System.currentTimeMillis();
        broadcaster.execute(() -> {
            for (Connection connection : server.connections()) {
                if (connection.attachment() instanceof ClientSession) {
                    connection.push(MessageType.GLOBAL_MESSAGE, chat);
                }
            }
        });
        return chat;
    }

    private void notifyMembers(int leagueId, String type) throws SQLException {
        for (Member member : leagues.members(leagueId)) {
            notifyUser(member.userId, type);
        }
    }

    private Session logIn(Connection connection, Session session) {
        connection.attach(new ClientSession(new Member(session.userId, session.username), session.token));
        return session;
    }

    private LeagueInfo createLeague(Member user, CreateLeagueRequest request)
            throws SQLException, ServiceException {
        String name = request.name == null ? "" : request.name.trim().replaceAll("\\s+", " ");
        if (name.length() < MIN_NAME || name.length() > MAX_NAME || name.chars().anyMatch(Character::isISOControl)) {
            throw new ServiceException(ErrorCode.INVALID_LEAGUE_NAME);
        }
        List<String> competitions = new ArrayList<>(Competition.ALL);
        competitions.retainAll(request.competitions == null ? List.of() : request.competitions);
        if (competitions.isEmpty()) {
            throw new ServiceException(ErrorCode.NO_COMPETITION);
        }

        LeagueRepository.League league;
        CompletableFuture<Void> ready = new CompletableFuture<>();
        synchronized (allocation) {
            league = leagues.insert(name, user.userId, newJoinCode(), competitions, freePort(),
                    UUID.randomUUID().toString().replace("-", "") + newJoinCode());
            starting.put(league.id(), ready);
        }
        boolean created = false;
        try {
            server1.get().request(MessageType.ADD_LEAGUE,
                    new LeagueRegistration(league.id(), name, competitions), SERVER1_TIMEOUT_MS);
            launcher.create(spec(league));
            awaitReady(league.id(), ready);
            server1.get().request(MessageType.SEND_TODAY, new LeagueRef(league.id()), SEND_TODAY_TIMEOUT_MS);
            leagues.activate(league.id());
            created = true;
        } catch (Exception e) {
            LOG.log(Level.WARNING, "Creating league " + league.id() + " failed, rolling back", e);
            throw new ServiceException(ErrorCode.CREATION_FAILED, "The league could not be created");
        } finally {
            starting.remove(league.id());
            if (!created) {
                try {
                    leagues.markDeleting(league.id());
                    tearDown(league.id());
                } catch (SQLException e) {
                    LOG.log(Level.SEVERE, "Could not roll back league " + league.id(), e);
                }
            }
        }
        return info(league, user.userId);
    }

    private void awaitReady(int leagueId, CompletableFuture<Void> ready) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(config.launchTimeoutMillis);
        while (true) {
            try {
                ready.get(200, TimeUnit.MILLISECONDS);
                return;
            } catch (TimeoutException e) {
                if (!launcher.isRunning(leagueId)) {
                    throw new IOException("The league server stopped while starting");
                }
                if (System.nanoTime() > deadline) {
                    throw new IOException("The league server did not become ready in time");
                }
            }
        }
    }

    private JoinReply join(Member user, String code) throws SQLException, ServiceException {
        LeagueRepository.League league =
                code == null ? null : leagues.findActiveByCode(code.trim().toUpperCase(Locale.ROOT));
        if (league == null) {
            throw new ServiceException(ErrorCode.UNKNOWN_CODE);
        }
        if (leagues.isMember(league.id(), user.userId)) {
            throw new ServiceException(ErrorCode.ALREADY_MEMBER);
        }
        if (!leagues.addJoinRequest(league.id(), user.userId)) {
            throw new ServiceException(ErrorCode.ALREADY_REQUESTED);
        }
        notifyUser(league.adminId(), MessageType.JOIN_REQUESTS_CHANGED);
        return new JoinReply(league.name());
    }

    private void decide(Member admin, Decision decision) throws SQLException, ServiceException {
        LeagueRepository.Decided decided = leagues.decide(decision.id, admin.userId, decision.accept);
        if (decided.accepted()) {
            MemberList list = new MemberList();
            list.members = leagues.members(decided.leagueId());
            leagues.enqueue(decided.leagueId(), UUID.randomUUID().toString(), MessageType.MEMBERS,
                    Json.write(list));
            delivery.wake(decided.leagueId());
            notifyUser(decided.userId(), MessageType.LEAGUES_CHANGED);
        }
        notifyUser(admin.userId, MessageType.JOIN_REQUESTS_CHANGED);
    }

    private MemberList leagueHello(Connection connection, LeagueHello hello) throws SQLException, ServiceException {
        int leagueId = hello.leagueId;
        LeagueRepository.League league = leagues.find(leagueId);
        if (league == null || league.status().equals("DELETING") || !Secrets.matches(league.token(), hello.token)) {
            LOG.warning("Rejected a league server claiming to be league " + leagueId);
            throw new ServiceException(ErrorCode.UNAUTHORIZED, "Unknown league or wrong token");
        }
        connection.attach(new LeagueLink(leagueId));
        MemberList list = new MemberList();
        list.members = leagues.members(leagueId);
        delivery.connected(leagueId, connection);
        CompletableFuture<Void> ready = starting.get(leagueId);
        if (ready != null) {
            ready.complete(null);
        }
        return list;
    }

    private Member validateToken(Connection connection, ValidateTokenRequest request)
            throws SQLException, ServiceException {
        if (!(connection.attachment() instanceof LeagueLink link) || link.leagueId() != request.leagueId) {
            throw new ServiceException(ErrorCode.UNAUTHORIZED, "Only a league server may ask this");
        }
        Member user = accounts.authenticate(request.token);
        if (!leagues.isMember(request.leagueId, user.userId)) {
            throw new ServiceException(ErrorCode.NOT_MEMBER);
        }
        return user;
    }

    /** Matches and results arriving from Server 1 are stored before they are acknowledged. */
    private Object handleServer1(Connection connection, Envelope message) throws Exception {
        if (message.packetId == null || message.payload == null
                || !(MessageType.MATCHES.equals(message.type) || MessageType.RESULTS.equals(message.type))) {
            throw new ServiceException(ErrorCode.BAD_REQUEST, "Unexpected message " + message.type);
        }
        int leagueId = Json.read(message.payload, LeagueRef.class).leagueId;
        if (leagues.find(leagueId) == null) {
            LOG.info("Dropping a packet for unknown league " + leagueId);
            return null;
        }
        leagues.enqueue(leagueId, message.packetId, message.type, Json.write(message.payload));
        delivery.wake(leagueId);
        return null;
    }

    private void notifyUser(int userId, String type) {
        for (Connection connection : server.connections()) {
            if (connection.attachment() instanceof ClientSession session && session.user().userId == userId) {
                connection.push(type, null);
            }
        }
    }

    private LeagueInfo info(LeagueRepository.League league, int userId) {
        LeagueInfo info = new LeagueInfo();
        info.id = league.id();
        info.name = league.name();
        info.admin = league.adminId() == userId;
        info.joinCode = info.admin ? league.joinCode() : null;
        info.competitions = league.competitions();
        info.host = config.publicHost;
        info.port = league.port();
        return info;
    }

    private static LeagueLauncher.LeagueSpec spec(LeagueRepository.League league) {
        return new LeagueLauncher.LeagueSpec(league.id(), league.name(), league.competitions(), league.port(),
                league.token());
    }

    /** Random codes from 32^6 values; the unique column rejects the rare collision. */
    private String newJoinCode() {
        StringBuilder code = new StringBuilder(CODE_LENGTH);
        for (int i = 0; i < CODE_LENGTH; i++) {
            code.append(CODE_ALPHABET.charAt(random.nextInt(CODE_ALPHABET.length())));
        }
        return code.toString();
    }

    private int freePort() throws SQLException, ServiceException {
        List<Integer> used = leagues.usedPorts();
        for (int port = config.firstLeaguePort; port <= config.lastLeaguePort; port++) {
            if (!used.contains(port) && launcher.isPortFree(port)) {
                return port;
            }
        }
        throw new ServiceException(ErrorCode.CREATION_FAILED, "No free port for another league");
    }

    @Override
    public void close() throws IOException {
        reconciler.shutdownNow();
        broadcaster.shutdownNow();
        server1.close();
        delivery.close();
        server.close();
        if (launcher != null) {
            launcher.shutdown();
        }
        dataSource.close();
    }
}
