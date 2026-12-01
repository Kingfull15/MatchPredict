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

    // Server 2 -> client (push)
    public static final String JOIN_REQUESTS_CHANGED = "JOIN_REQUESTS_CHANGED";
    public static final String LEAGUES_CHANGED = "LEAGUES_CHANGED";

    // Client -> league server
    public static final String GET_DAY = "GET_DAY";
    public static final String SAVE_PREDICTIONS = "SAVE_PREDICTIONS";
    public static final String LEADERBOARD = "LEADERBOARD";

    // League server -> client (push)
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
    /** Server 2 -> league server: the full member list. */
    public static final String MEMBERS = "MEMBERS";

    private MessageType() {
    }
}
