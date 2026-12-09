package com.matchpredict.common.protocol;

/** Every message type used between any two parts of the system. */
public final class MessageType {
    // Replies
    public static final String RESPONSE = "RESPONSE";
    public static final String ERROR = "ERROR";
    public static final String ACK = "ACK";

    // Client -> Server 2
    public static final String REGISTER = "REGISTER";
    public static final String LOGIN = "LOGIN";
    /** Client -> Server 2 and client -> league server. */
    public static final String AUTH = "AUTH";
    public static final String LOGOUT = "LOGOUT";
    public static final String CREATE_LEAGUE = "CREATE_LEAGUE";
    public static final String JOIN_LEAGUE = "JOIN_LEAGUE";
    public static final String MY_LEAGUES = "MY_LEAGUES";
    public static final String PENDING_REQUESTS = "PENDING_REQUESTS";
    public static final String DECIDE_REQUEST = "DECIDE_REQUEST";

    public static final String LEAGUE_MEMBERS = "LEAGUE_MEMBERS";
    public static final String KICK_MEMBER = "KICK_MEMBER";
    public static final String LEAVE_LEAGUE = "LEAVE_LEAGUE";
    public static final String TRANSFER_ADMIN = "TRANSFER_ADMIN";
    public static final String DELETE_LEAGUE = "DELETE_LEAGUE";
    public static final String SEND_GLOBAL = "SEND_GLOBAL";

    // Server 2 -> client (push)
    public static final String GLOBAL_MESSAGE = "GLOBAL_MESSAGE";
    public static final String JOIN_REQUESTS_CHANGED = "JOIN_REQUESTS_CHANGED";
    public static final String LEAGUES_CHANGED = "LEAGUES_CHANGED";

    // Client -> league server
    public static final String GET_DAY = "GET_DAY";
    public static final String SAVE_PREDICTIONS = "SAVE_PREDICTIONS";
    public static final String LEADERBOARD = "LEADERBOARD";

    public static final String ACHIEVEMENTS = "ACHIEVEMENTS";
    public static final String MEMBER_LIST = "MEMBER_LIST";
    public static final String SEND_LEAGUE = "SEND_LEAGUE";
    public static final String SEND_PRIVATE = "SEND_PRIVATE";
    /** The private messages the server is still holding for this player. */
    public static final String PENDING_PRIVATE = "PENDING_PRIVATE";
    /** The player's device has stored these messages, so the server can delete them. */
    public static final String PRIVATE_ACK = "PRIVATE_ACK";

    // League server -> client (push)
    public static final String LEAGUE_MESSAGE = "LEAGUE_MESSAGE";
    public static final String PRIVATE_MESSAGE = "PRIVATE_MESSAGE";
    public static final String DAY_CHANGED = "DAY_CHANGED";
    public static final String LEADERBOARD_CHANGED = "LEADERBOARD_CHANGED";

    // Server 2 -> Server 1
    public static final String SERVER2_HELLO = "SERVER2_HELLO";
    public static final String ADD_LEAGUE = "ADD_LEAGUE";
    public static final String REMOVE_LEAGUE = "REMOVE_LEAGUE";
    public static final String SEND_TODAY = "SEND_TODAY";

    // League server -> Server 2
    public static final String LEAGUE_HELLO = "LEAGUE_HELLO";
    public static final String VALIDATE_TOKEN = "VALIDATE_TOKEN";

    // Acknowledged packets: Server 1 -> Server 2 -> league server
    public static final String MATCHES = "MATCHES";
    public static final String RESULTS = "RESULTS";
    /** Server 2 -> league server: members to add or update. */
    public static final String MEMBERS = "MEMBERS";
    /** Server 2 -> league server: a member left or was kicked. */
    public static final String MEMBER_REMOVED = "MEMBER_REMOVED";

    private MessageType() {
    }
}
