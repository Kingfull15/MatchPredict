package com.matchpredict.league;

import com.matchpredict.common.dto.Leaderboard;
import com.matchpredict.common.dto.MatchesPacket;
import com.matchpredict.common.dto.Member;
import com.matchpredict.common.dto.MemberList;
import com.matchpredict.common.dto.ResultsPacket;
import com.matchpredict.common.dto.SavePredictionsRequest;
import com.matchpredict.common.dto.LeagueRef;
import com.matchpredict.common.dto.TokenRequest;
import com.matchpredict.common.dto.ValidateTokenRequest;
import com.matchpredict.common.net.Connection;
import com.matchpredict.common.net.PersistentConnection;
import com.matchpredict.common.net.ServiceException;
import com.matchpredict.common.net.SocketServer;
import com.matchpredict.common.protocol.Envelope;
import com.matchpredict.common.protocol.ErrorCode;
import com.matchpredict.common.protocol.Json;
import com.matchpredict.common.protocol.MessageType;

import com.matchpredict.common.dto.ChatMessage;
import com.matchpredict.common.dto.ChatMessageList;
import com.matchpredict.common.dto.IdList;
import com.matchpredict.common.dto.LeagueHello;
import com.matchpredict.common.dto.MemberRef;
import com.matchpredict.common.protocol.ChatRules;
import java.io.Closeable;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Clock;

/** The server of one league: predictions, scoring and the leaderboard. */
public final class LeagueServer implements Closeable {
    private static final long UPSTREAM_TIMEOUT_MS = 10_000;

    private final int leagueId;
    private final String token;
    private final Clock clock;
    private final LeagueStore store;
    private final SocketServer server;
    private final PersistentConnection server2;

    public LeagueServer(int leagueId, String token, Path dataDir, String bindAddress, int port,
                        String server2Host, int server2Port, Clock clock) throws IOException, SQLException {
        this.leagueId = leagueId;
        this.token = token;
        this.clock = clock;
        Files.createDirectories(dataDir);
        this.store = new LeagueStore(dataDir);
        try {
            this.server = new SocketServer(bindAddress, port, this::handleClient);
        } catch (IOException e) {
            store.close();
            throw e;
        }
        this.server2 = new PersistentConnection("Server 2", server2Host, server2Port,
                this::handleServer2, this::sayHello);
    }

    public void start() {
        server.start();
        server2.start();
    }

    public int port() {
        return server.port();
    }

    private void sayHello(Connection connection) throws Exception {
        MemberList members = connection.request(MessageType.LEAGUE_HELLO, new LeagueHello(leagueId, token),
                MemberList.class, UPSTREAM_TIMEOUT_MS);
        store.saveMembers(members.members);
        broadcast(MessageType.LEADERBOARD_CHANGED);
    }

    private Object handleServer2(Connection connection, Envelope message) throws Exception {
        switch (message.type) {
            case MessageType.MEMBERS -> {
                store.saveMembers(Json.read(message.payload, MemberList.class).members);
                broadcast(MessageType.LEADERBOARD_CHANGED);
            }
            case MessageType.MATCHES -> {
                MatchesPacket packet = Json.read(message.payload, MatchesPacket.class);
                requireOwnLeague(packet.leagueId);
                if (store.applyMatches(message.packetId, packet)) {
                    broadcast(MessageType.DAY_CHANGED);
                }
            }
            case MessageType.RESULTS -> {
                ResultsPacket packet = Json.read(message.payload, ResultsPacket.class);
                requireOwnLeague(packet.leagueId);
                if (store.applyResults(message.packetId, packet)) {
                    broadcast(MessageType.DAY_CHANGED);
                    broadcast(MessageType.LEADERBOARD_CHANGED);
                }
            }
            case MessageType.MEMBER_REMOVED -> {
                MemberRef removed = Json.read(message.payload, MemberRef.class);
                requireOwnLeague(removed.leagueId);
                if (store.removeMember(message.packetId, removed.userId)) {
                    disconnect(removed.userId);
                    broadcast(MessageType.LEADERBOARD_CHANGED);
                }
            }
            default -> throw new ServiceException(ErrorCode.BAD_REQUEST, "Unknown message " + message.type);
        }
        return null;
    }

    private Object handleClient(Connection connection, Envelope message) throws Exception {
        if (MessageType.AUTH.equals(message.type)) {
            return authenticate(connection, Json.read(message.payload, TokenRequest.class));
        }
        if (!(connection.attachment() instanceof Member member)) {
            throw new ServiceException(ErrorCode.UNAUTHORIZED, "Not logged in");
        }
        switch (message.type) {
            case MessageType.GET_DAY:
                return store.dayFor(member.userId, clock.millis());
            case MessageType.SAVE_PREDICTIONS:
                if (store.savePredictions(member.userId,
                        Json.read(message.payload, SavePredictionsRequest.class), clock.millis())) {
                    broadcast(MessageType.LEADERBOARD_CHANGED);
                }
                return store.dayFor(member.userId, clock.millis());
            case MessageType.LEADERBOARD:
                Leaderboard leaderboard = new Leaderboard();
                leaderboard.entries = store.leaderboard();
                return leaderboard;
            case MessageType.ACHIEVEMENTS:
                return store.achievements();
            case MessageType.MEMBER_LIST: {
                MemberList list = new MemberList();
                list.members = store.members();
                return list;
            }
            case MessageType.SEND_LEAGUE: {
                ChatMessage chat = outgoing(member, Json.read(message.payload, ChatMessage.class));
                chat.toUserId = 0;
                push(0, MessageType.LEAGUE_MESSAGE, chat);
                return chat;
            }
            case MessageType.SEND_PRIVATE: {
                ChatMessage chat = outgoing(member, Json.read(message.payload, ChatMessage.class));
                if (chat.toUserId <= 0 || chat.toUserId == member.userId) {
                    throw new ServiceException(ErrorCode.INVALID_MESSAGE, "Choose another member");
                }
                store.holdMessage(chat);
                push(chat.toUserId, MessageType.PRIVATE_MESSAGE, chat);
                return chat;
            }
            case MessageType.PENDING_PRIVATE: {
                ChatMessageList list = new ChatMessageList();
                list.messages = store.heldFor(member.userId);
                return list;
            }
            case MessageType.PRIVATE_ACK:
                store.delivered(member.userId, Json.read(message.payload, IdList.class).ids);
                return null;
            default:
                throw new ServiceException(ErrorCode.BAD_REQUEST, "Unknown message " + message.type);
        }
    }

    /** Server 2 owns the sessions, so it decides who the token belongs to. */
    private Member authenticate(Connection connection, TokenRequest request) throws Exception {
        Member member;
        try {
            member = server2.get().request(MessageType.VALIDATE_TOKEN,
                    new ValidateTokenRequest(leagueId, request.token), Member.class, UPSTREAM_TIMEOUT_MS);
        } catch (IOException e) {
            throw new ServiceException(ErrorCode.UPSTREAM_UNAVAILABLE, "Cannot reach the main server");
        }
        store.saveMembers(java.util.List.of(member));
        connection.attach(member);
        return member;
    }

    private void requireOwnLeague(int id) throws ServiceException {
        if (id != leagueId) {
            throw new ServiceException(ErrorCode.BAD_REQUEST, "Packet for another league");
        }
    }

    /** A message as the server vouches for it: the sender and time are never the client's word. */
    private ChatMessage outgoing(Member sender, ChatMessage request) throws ServiceException {
        String text = ChatRules.clean(request.text);
        if (text == null || !ChatRules.validId(request.id)) {
            throw new ServiceException(ErrorCode.INVALID_MESSAGE, "Invalid message");
        }
        ChatMessage chat = new ChatMessage();
        chat.id = request.id;
        chat.fromUserId = sender.userId;
        chat.fromName = sender.username;
        chat.toUserId = request.toUserId;
        chat.text = text;
        chat.sentAtMillis = clock.millis();
        return chat;
    }

    /** Sends to one player's connections, or to everybody when the user id is 0. */
    private void push(int userId, String type, Object payload) {
        for (Connection connection : server.connections()) {
            if (connection.attachment() instanceof Member member && (userId == 0 || member.userId == userId)) {
                connection.push(type, payload);
            }
        }
    }

    private void disconnect(int userId) {
        for (Connection connection : server.connections()) {
            if (connection.attachment() instanceof Member member && member.userId == userId) {
                connection.attach(null);
                connection.close();
            }
        }
    }

    private void broadcast(String type) {
        for (Connection connection : server.connections()) {
            if (connection.attachment() != null) {
                connection.push(type, null);
            }
        }
    }

    @Override
    public void close() throws IOException {
        server2.close();
        server.close();
        store.close();
    }
}
