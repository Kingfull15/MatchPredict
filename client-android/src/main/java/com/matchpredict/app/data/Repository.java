package com.matchpredict.app.data;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.matchpredict.common.dto.CreateLeagueRequest;
import com.matchpredict.common.dto.DayView;
import com.matchpredict.common.dto.Decision;
import com.matchpredict.common.dto.JoinReply;
import com.matchpredict.common.dto.JoinRequest;
import com.matchpredict.common.dto.Leaderboard;
import com.matchpredict.common.dto.LeagueInfo;
import com.matchpredict.common.dto.LeagueList;
import com.matchpredict.common.dto.LoginRequest;
import com.matchpredict.common.dto.PendingList;
import com.matchpredict.common.dto.RegisterRequest;
import com.matchpredict.common.dto.SavePredictionsRequest;
import com.matchpredict.common.dto.Session;
import com.matchpredict.common.dto.TokenRequest;
import com.matchpredict.common.net.Connection;
import com.matchpredict.common.net.MessageHandler;
import com.matchpredict.common.net.ServiceException;
import com.matchpredict.common.protocol.ErrorCode;
import com.matchpredict.common.protocol.MessageType;

import com.matchpredict.common.dto.AchievementList;
import com.matchpredict.common.dto.ChatMessage;
import com.matchpredict.common.dto.ChatMessageList;
import com.matchpredict.common.dto.IdList;
import com.matchpredict.common.dto.LeagueRef;
import com.matchpredict.common.dto.Member;
import com.matchpredict.common.dto.MemberList;
import com.matchpredict.common.dto.MemberRef;
import com.matchpredict.common.protocol.Json;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * All talking to the servers. Holds one connection to Server 2 and one per league server,
 * opening them again whenever they are needed after a drop. The blocking methods must run
 * through {@link #run}.
 */
public class Repository {
    public interface Task<T> {
        T call() throws Exception;
    }

    public interface Callback<T> {
        void onDone(T value, Exception error);
    }

    private static final String TAG = "Repository";
    private static final long TIMEOUT_MS = 10_000;
    /** Creating a league starts a new server, which takes longer. */
    private static final long CREATE_TIMEOUT_MS = 200_000;
    private static final long DELETE_TIMEOUT_MS = 90_000;

    private final TokenStore tokens;
    private final ChatDao chats;
    private final String host;
    private final int port;
    private final ExecutorService executor = Executors.newCachedThreadPool();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final MutableLiveData<Long> changes = new MutableLiveData<>(0L);
    private final MutableLiveData<Boolean> loggedOut = new MutableLiveData<>(false);
    private long changeCount;

    private final Object server2Lock = new Object();
    private volatile Connection server2;
    private final Map<Integer, Connection> leagues = new HashMap<>();
    private volatile String token;

    public Repository(TokenStore tokens, ChatDao chats, String host, int port) {
        this.tokens = tokens;
        this.chats = chats;
        this.host = host;
        this.port = port;
        this.token = tokens.token();
    }

    /** Ticks whenever a server reports a change or a connection drops: time to reload. */
    public LiveData<Long> changes() {
        return changes;
    }

    /** True once the server no longer accepts the session. */
    public LiveData<Boolean> loggedOut() {
        return loggedOut;
    }

    public boolean isLoggedIn() {
        return token != null;
    }

    public String username() {
        return tokens.username();
    }

    public <T> void run(Task<T> task, Callback<T> callback) {
        executor.execute(() -> {
            try {
                T value = task.call();
                main.post(() -> callback.onDone(value, null));
            } catch (Exception e) {
                Log.w(TAG, "Request failed", e);
                if (e instanceof ServiceException
                        && ErrorCode.UNAUTHORIZED.equals(((ServiceException) e).code()) && token != null) {
                    forgetSession();
                    loggedOut.postValue(true);
                }
                main.post(() -> callback.onDone(null, e));
            }
        });
    }

    // ---- accounts ----

    public Session register(String username, String email, String password) throws Exception {
        return startSession(MessageType.REGISTER, new RegisterRequest(username, email, password));
    }

    public Session login(String username, String password) throws Exception {
        return startSession(MessageType.LOGIN, new LoginRequest(username, password));
    }

    public Void logout() {
        try {
            server2().request(MessageType.LOGOUT, null, TIMEOUT_MS);
        } catch (IOException | ServiceException ignored) {
            // Offline: the token is still removed from this phone.
        }
        forgetSession();
        return null;
    }

    private Session startSession(String type, Object request) throws Exception {
        synchronized (server2Lock) {
            forgetSession();
            Connection connection = Connection.open(host, port, pushHandler(0));
            boolean done = false;
            try {
                Session session = connection.request(type, request, Session.class, TIMEOUT_MS);
                token = session.token;
                tokens.save(session.token, session.username, session.userId);
                keep(connection);
                server2 = connection;
                loggedOut.postValue(false);
                done = true;
                return session;
            } finally {
                if (!done) {
                    connection.close();
                }
            }
        }
    }

    private void forgetSession() {
        token = null;
        tokens.clear();
        Connection old = server2;
        server2 = null;
        if (old != null) {
            old.close();
        }
        synchronized (leagues) {
            for (Connection connection : leagues.values()) {
                connection.close();
            }
            leagues.clear();
        }
    }

    // ---- Server 2 ----

    public LeagueList myLeagues() throws Exception {
        return server2().request(MessageType.MY_LEAGUES, null, LeagueList.class, TIMEOUT_MS);
    }

    public LeagueInfo createLeague(CreateLeagueRequest request) throws Exception {
        LeagueInfo league = server2()
                .request(MessageType.CREATE_LEAGUE, request, LeagueInfo.class, CREATE_TIMEOUT_MS);
        changed();
        return league;
    }

    public JoinReply join(String code) throws Exception {
        return server2().request(MessageType.JOIN_LEAGUE, new JoinRequest(code), JoinReply.class, TIMEOUT_MS);
    }

    public PendingList pendingRequests() throws Exception {
        return server2().request(MessageType.PENDING_REQUESTS, null, PendingList.class, TIMEOUT_MS);
    }

    public Void decide(long requestId, boolean accept) throws Exception {
        server2().request(MessageType.DECIDE_REQUEST, new Decision(requestId, accept), TIMEOUT_MS);
        return null;
    }

    public MemberList members(int leagueId) throws Exception {
        return server2().request(MessageType.LEAGUE_MEMBERS, new LeagueRef(leagueId), MemberList.class, TIMEOUT_MS);
    }

    public Void kick(int leagueId, int userId) throws Exception {
        server2().request(MessageType.KICK_MEMBER, new MemberRef(leagueId, userId), TIMEOUT_MS);
        changed();
        return null;
    }

    public Void transferAdmin(int leagueId, int userId) throws Exception {
        server2().request(MessageType.TRANSFER_ADMIN, new MemberRef(leagueId, userId), TIMEOUT_MS);
        changed();
        return null;
    }

    public Void leave(int leagueId) throws Exception {
        server2().request(MessageType.LEAVE_LEAGUE, new LeagueRef(leagueId), TIMEOUT_MS);
        changed();
        return null;
    }

    public Void deleteLeague(int leagueId) throws Exception {
        server2().request(MessageType.DELETE_LEAGUE, new LeagueRef(leagueId), DELETE_TIMEOUT_MS);
        changed();
        return null;
    }

    // ---- league servers ----

    public DayView day(LeagueInfo league) throws Exception {
        return league(league).request(MessageType.GET_DAY, null, DayView.class, TIMEOUT_MS);
    }

    public DayView savePredictions(LeagueInfo league, SavePredictionsRequest request) throws Exception {
        return league(league).request(MessageType.SAVE_PREDICTIONS, request, DayView.class, TIMEOUT_MS);
    }

    public Leaderboard leaderboard(LeagueInfo league) throws Exception {
        return league(league).request(MessageType.LEADERBOARD, null, Leaderboard.class, TIMEOUT_MS);
    }

    public AchievementList achievements(LeagueInfo league) throws Exception {
        return league(league).request(MessageType.ACHIEVEMENTS, null, AchievementList.class, TIMEOUT_MS);
    }

    /**
     * Stays connected to every league, so chat messages arrive, and drops connections to leagues
     * the user is no longer in. Unreachable leagues are tried again at the next reload.
     */
    public void keepConnected(List<LeagueInfo> mine) {
        Set<Integer> ids = new HashSet<>();
        for (LeagueInfo league : mine) {
            ids.add(league.id);
            executor.execute(() -> {
                try {
                    league(league);
                } catch (IOException | ServiceException e) {
                    Log.i(TAG, "League " + league.id + " is not reachable: " + e.getMessage());
                }
            });
        }
        synchronized (leagues) {
            Iterator<Map.Entry<Integer, Connection>> entries = leagues.entrySet().iterator();
            while (entries.hasNext()) {
                Map.Entry<Integer, Connection> entry = entries.next();
                if (!ids.contains(entry.getKey())) {
                    Connection gone = entry.getValue();
                    entries.remove();
                    executor.execute(gone::close);
                }
            }
        }
    }

    // ---- chat ----

    public int userId() {
        return tokens.userId();
    }

    public LiveData<List<StoredMessage>> messages(ChatKey chat) {
        return chats.messages(userId(), chat.value());
    }

    public LiveData<List<PrivateChat>> privateChats(int leagueId) {
        return chats.privateChats(userId(), ChatKey.privatePrefix(leagueId));
    }

    /** Opens the connection a chat's messages arrive on. */
    public Void connect(ChatKey chat, LeagueInfo league) throws Exception {
        if (chat.isGlobal()) {
            server2();
        } else {
            league(league);
        }
        return null;
    }

    /**
     * Sends a message and keeps a copy. Sending the same id again after a failure does not
     * create a second message.
     *
     * @param league   null for the global chat
     * @param peerName the other person's name in a private chat
     */
    public Void send(ChatKey chat, LeagueInfo league, String peerName, String id, String text) throws Exception {
        ChatMessage message = new ChatMessage();
        message.id = id;
        message.toUserId = chat.peerId;
        message.text = text;
        Connection connection = chat.isGlobal() ? server2() : league(league);
        String type = chat.isGlobal() ? MessageType.SEND_GLOBAL
                : chat.isPrivate() ? MessageType.SEND_PRIVATE : MessageType.SEND_LEAGUE;
        store(chat, peerName, connection.request(type, message, ChatMessage.class, TIMEOUT_MS));
        return null;
    }

    private void store(ChatKey chat, String peerName, ChatMessage message) {
        int owner = userId();
        if (owner == 0) {
            return;
        }
        StoredMessage stored = new StoredMessage();
        stored.owner = owner;
        stored.chat = chat.value();
        stored.fromUserId = message.fromUserId;
        stored.id = message.id;
        stored.fromName = message.fromName;
        stored.peerName = peerName;
        stored.text = message.text;
        stored.sentAtMillis = message.sentAtMillis;
        chats.add(stored);
    }

    /** Saves a private message first and only then lets the server delete its copy. */
    private void receivePrivate(Connection connection, int leagueId, List<ChatMessage> messages)
            throws IOException, ServiceException {
        if (userId() == 0) {
            return; // Nothing can be saved, so the server must keep its copy.
        }
        List<String> ids = new ArrayList<>();
        for (ChatMessage message : messages) {
            store(ChatKey.privateChat(leagueId, message.fromUserId), message.fromName, message);
            ids.add(message.id);
        }
        connection.request(MessageType.PRIVATE_ACK, new IdList(ids), TIMEOUT_MS);
    }

    /** Collects what arrived while this phone was away. */
    private void fetchHeld(Connection connection, int leagueId) {
        try {
            ChatMessageList held;
            do {
                held = connection.request(MessageType.PENDING_PRIVATE, null, ChatMessageList.class, TIMEOUT_MS);
                if (!held.messages.isEmpty()) {
                    receivePrivate(connection, leagueId, held.messages);
                }
            } while (!held.messages.isEmpty());
        } catch (IOException | ServiceException | RuntimeException e) {
            Log.w(TAG, "Could not fetch private messages of league " + leagueId, e);
        }
    }

    // ---- connections ----

    private Connection server2() throws IOException, ServiceException {
        synchronized (server2Lock) {
            Connection connection = server2;
            if (connection == null || connection.isClosed()) {
                connection = authenticated(host, port, 0);
                server2 = connection;
            }
            return connection;
        }
    }

    private Connection league(LeagueInfo league) throws IOException, ServiceException {
        synchronized (leagues) {
            Connection connection = leagues.get(league.id);
            if (connection != null && !connection.isClosed()) {
                return connection;
            }
        }
        Connection fresh = authenticated(league.host, league.port, league.id);
        synchronized (leagues) {
            Connection other = leagues.get(league.id);
            if (other != null && !other.isClosed()) {
                fresh.close();
                return other;
            }
            leagues.put(league.id, fresh);
            executor.execute(() -> fetchHeld(fresh, league.id));
            return fresh;
        }
    }

    private Connection authenticated(String toHost, int toPort, int leagueId)
            throws IOException, ServiceException {
        String current = token;
        if (current == null) {
            throw new ServiceException(ErrorCode.UNAUTHORIZED);
        }
        Connection connection = Connection.open(toHost, toPort, pushHandler(leagueId));
        boolean done = false;
        try {
            // Both Server 2 and the league servers answer with who the token belongs to.
            Member me = connection.request(MessageType.AUTH, new TokenRequest(current), Member.class, TIMEOUT_MS);
            tokens.saveUserId(me.userId);
            keep(connection);
            done = true;
            return connection;
        } finally {
            if (!done) {
                connection.close();
            }
        }
    }

    /** Only connections that worked report their loss, so a dead server cannot cause a busy loop. */
    private void keep(Connection connection) {
        connection.onClose(() -> {
            if (token != null) {
                changed();
            }
        });
    }

    /** @param leagueId 0 for the connection to Server 2 */
    private MessageHandler pushHandler(int leagueId) {
        return (connection, message) -> {
            switch (message.type) {
                case MessageType.GLOBAL_MESSAGE:
                    store(ChatKey.global(), "", Json.read(message.payload, ChatMessage.class));
                    break;
                case MessageType.LEAGUE_MESSAGE:
                    store(ChatKey.league(leagueId), "", Json.read(message.payload, ChatMessage.class));
                    break;
                case MessageType.PRIVATE_MESSAGE:
                    receivePrivate(connection, leagueId,
                            Collections.singletonList(Json.read(message.payload, ChatMessage.class)));
                    break;
                default:
                    changed();
            }
            return null;
        };
    }

    private void changed() {
        main.post(() -> changes.setValue(++changeCount));
    }
}
