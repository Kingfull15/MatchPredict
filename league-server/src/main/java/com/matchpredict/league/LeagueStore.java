package com.matchpredict.league;

import com.matchpredict.common.dto.DayMatch;
import com.matchpredict.common.dto.DayView;
import com.matchpredict.common.dto.LeaderboardEntry;
import com.matchpredict.common.dto.Match;
import com.matchpredict.common.dto.MatchResult;
import com.matchpredict.common.dto.MatchesPacket;
import com.matchpredict.common.dto.Member;
import com.matchpredict.common.dto.PlayerPrediction;
import com.matchpredict.common.dto.Prediction;
import com.matchpredict.common.dto.ResultsPacket;
import com.matchpredict.common.dto.SavePredictionsRequest;
import com.matchpredict.common.net.ServiceException;
import com.matchpredict.common.protocol.ErrorCode;

import com.matchpredict.common.dto.AchievementEntry;
import com.matchpredict.common.dto.AchievementHolder;
import com.matchpredict.common.dto.AchievementList;
import com.matchpredict.common.dto.ChatMessage;
import com.matchpredict.common.protocol.Achievement;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.io.Closeable;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** All state of one league, in an H2 file on the league's data folder. */
final class LeagueStore implements Closeable {
    private static final int MAX_GOALS = 99;
    /** Undelivered messages one player may pile up for another. */
    private static final int MAX_HELD = 500;
    /** Held messages are fetched in pages, to stay under the frame size limit. */
    static final int PAGE = 100;
    private static final ZoneId ZONE = ZoneId.of("Europe/Skopje");

    private interface Work<T, E extends Exception> {
        T run() throws SQLException, E;
    }

    private record Day(String id, String date, long lockAt, boolean scored) {
    }

    private final Connection db;

    LeagueStore(Path dataDir) throws SQLException {
        db = DriverManager.getConnection("jdbc:h2:file:" + dataDir.toAbsolutePath().resolve("league")
                // Write every commit to disk straight away, so a killed process loses nothing.
                + ";WRITE_DELAY=0");
        try (Statement create = db.createStatement()) {
            create.execute("CREATE TABLE IF NOT EXISTS members (user_id INT PRIMARY KEY, username VARCHAR NOT NULL, "
                    + "points INT NOT NULL DEFAULT 0, exact_scores INT NOT NULL DEFAULT 0)");
            create.execute("CREATE TABLE IF NOT EXISTS match_day (id VARCHAR PRIMARY KEY, day_date VARCHAR NOT NULL, "
                    + "lock_at BIGINT NOT NULL, scored BOOLEAN NOT NULL DEFAULT FALSE)");
            create.execute("CREATE TABLE IF NOT EXISTS day_matches (match_id VARCHAR PRIMARY KEY, "
                    + "competition VARCHAR NOT NULL, home_team VARCHAR NOT NULL, away_team VARCHAR NOT NULL, "
                    + "kickoff BIGINT NOT NULL, voided BOOLEAN, home_goals INT, away_goals INT)");
            create.execute("CREATE TABLE IF NOT EXISTS predictions (user_id INT NOT NULL, match_id VARCHAR NOT NULL, "
                    + "home_goals INT NOT NULL, away_goals INT NOT NULL, PRIMARY KEY (user_id, match_id))");
            create.execute("CREATE TABLE IF NOT EXISTS processed_packets (packet_id VARCHAR PRIMARY KEY)");
            // Added after the first version, so older league files are upgraded in place.
            create.execute("ALTER TABLE members ADD COLUMN IF NOT EXISTS streak INT DEFAULT 0 NOT NULL");
            create.execute("ALTER TABLE members ADD COLUMN IF NOT EXISTS day_streak INT DEFAULT 0 NOT NULL");
            create.execute("ALTER TABLE members ADD COLUMN IF NOT EXISTS predicted INT DEFAULT 0 NOT NULL");
            create.execute("CREATE TABLE IF NOT EXISTS settled_days (match_day_id VARCHAR PRIMARY KEY)");
            create.execute("CREATE TABLE IF NOT EXISTS achievements (user_id INT NOT NULL, code VARCHAR NOT NULL, "
                    + "earned_on VARCHAR NOT NULL, PRIMARY KEY (user_id, code))");
            // Held only until the recipient's device has them.
            create.execute("CREATE TABLE IF NOT EXISTS private_messages (seq BIGINT GENERATED ALWAYS AS IDENTITY, "
                    + "id VARCHAR NOT NULL, from_user INT NOT NULL, from_name VARCHAR NOT NULL, to_user INT NOT NULL, "
                    + "body VARCHAR NOT NULL, sent_at BIGINT NOT NULL, PRIMARY KEY (from_user, id))");
        }
    }

    synchronized void saveMembers(List<Member> members) throws SQLException {
        for (Member member : members) {
            update("MERGE INTO members (user_id, username) KEY (user_id) VALUES (?, ?)",
                    member.userId, member.username);
        }
    }

    /**
     * Opens a new match day, replacing the previous one. Returns false if the packet (or this
     * match day) was already applied.
     */
    synchronized boolean applyMatches(String packetId, MatchesPacket packet) throws SQLException {
        return transaction(() -> {
            if (!markProcessed(packetId) || packet.matches.isEmpty()) {
                return false;
            }
            Day current = currentDay();
            if (current != null && current.id().equals(packet.matchDayId)) {
                return false;
            }
            update("DELETE FROM predictions");
            update("DELETE FROM day_matches");
            update("DELETE FROM match_day");
            long lockAt = packet.matches.stream().mapToLong(m -> m.kickoffMillis).min().getAsLong();
            update("INSERT INTO match_day (id, day_date, lock_at) VALUES (?, ?, ?)",
                    packet.matchDayId, packet.date, lockAt);
            for (Match match : packet.matches) {
                update("INSERT INTO day_matches (match_id, competition, home_team, away_team, kickoff) "
                                + "VALUES (?, ?, ?, ?, ?)",
                        match.matchId, match.competition, match.homeTeam, match.awayTeam, match.kickoffMillis);
            }
            return true;
        });
    }

    /**
     * Scores the open day, adds the points and deletes the predictions, all in one transaction
     * with the packet id. A match without a result counts as voided.
     */
    synchronized boolean applyResults(String packetId, ResultsPacket packet) throws SQLException {
        return transaction(() -> {
            if (!markProcessed(packetId)) {
                return false;
            }
            Day day = currentDay();
            if (day == null || day.scored() || !day.id().equals(packet.matchDayId)) {
                return false;
            }
            Map<String, MatchResult> results = new HashMap<>();
            for (MatchResult result : packet.results) {
                results.put(result.matchId, result);
            }
            List<MatchResult> played = new ArrayList<>();
            for (String matchId : matchIds()) {
                MatchResult result = results.getOrDefault(matchId, MatchResult.voided(matchId));
                update("UPDATE day_matches SET voided = ?, home_goals = ?, away_goals = ? WHERE match_id = ?",
                        result.voided, result.homeGoals, result.awayGoals, matchId);
                if (!result.voided) {
                    played.add(result);
                }
            }
            // A day on which every match was voided changes nothing.
            if (!played.isEmpty()) {
                settle(day, played);
            }
            update("DELETE FROM predictions");
            update("UPDATE match_day SET scored = TRUE");
            return true;
        });
    }

    /** Adds the day's points to the totals and records new achievements. */
    private void settle(Day day, List<MatchResult> played) throws SQLException {
        List<AchievementRules.Player> players = players();
        Map<Integer, List<Integer>> scores = new HashMap<>();
        for (AchievementRules.Player player : players) {
            List<Integer> mine = new ArrayList<>();
            for (MatchResult result : played) {
                mine.add(pointsFor(player.userId, result));
            }
            scores.put(player.userId, mine);
        }
        update("MERGE INTO settled_days (match_day_id) KEY (match_day_id) VALUES (?)", day.id());
        Map<Integer, Set<String>> earned = AchievementRules.settle(players, scores, count("settled_days"));
        for (AchievementRules.Player player : players) {
            update("UPDATE members SET points = ?, exact_scores = ?, streak = ?, day_streak = ?, predicted = ? "
                            + "WHERE user_id = ?",
                    player.points, player.exactScores, player.streak, player.dayStreak, player.predicted,
                    player.userId);
            for (String code : earned.get(player.userId)) {
                award(player.userId, code, day.date());
            }
        }
    }

    /** Returns true if this earned the player a new achievement. */
    synchronized boolean savePredictions(int userId, SavePredictionsRequest request, long now)
            throws SQLException, ServiceException {
        return this.<Boolean, ServiceException>transaction(() -> {
            Day day = currentDay();
            if (day == null || !day.id().equals(request.matchDayId) || day.scored() || now >= day.lockAt()) {
                throw new ServiceException(ErrorCode.LOCKED, "Predictions are locked");
            }
            if (!isMember(userId)) {
                throw new ServiceException(ErrorCode.NOT_MEMBER, "Not a member");
            }
            Set<String> known = new HashSet<>(matchIds());
            if (request.predictions == null) {
                throw new ServiceException(ErrorCode.INVALID_PREDICTION, "No predictions");
            }
            for (Prediction p : request.predictions) {
                if (p == null || !known.contains(p.matchId) || p.homeGoals < 0 || p.homeGoals > MAX_GOALS
                        || p.awayGoals < 0 || p.awayGoals > MAX_GOALS) {
                    throw new ServiceException(ErrorCode.INVALID_PREDICTION, "Invalid prediction");
                }
                update("MERGE INTO predictions (user_id, match_id, home_goals, away_goals) "
                        + "KEY (user_id, match_id) VALUES (?, ?, ?, ?)",
                        userId, p.matchId, p.homeGoals, p.awayGoals);
            }
            return !request.predictions.isEmpty() && award(userId, Achievement.FIRST_STEPS,
                    LocalDate.ofInstant(Instant.ofEpochMilli(now), ZONE).toString());
        });
    }

    /** The current day as one player may see it: others' predictions only after the lock. */
    synchronized DayView dayFor(int userId, long now) throws SQLException {
        DayView view = new DayView();
        view.serverTimeMillis = now;
        Day day = currentDay();
        if (day == null) {
            return view;
        }
        view.matchDayId = day.id();
        view.date = day.date();
        view.lockAtMillis = day.lockAt();
        view.scored = day.scored();
        view.locked = day.scored() || now >= day.lockAt();

        Map<String, DayMatch> matches = new LinkedHashMap<>();
        try (PreparedStatement query = db.prepareStatement(
                "SELECT * FROM day_matches ORDER BY kickoff, competition, home_team");
             ResultSet row = query.executeQuery()) {
            while (row.next()) {
                DayMatch item = new DayMatch();
                item.match = new Match();
                item.match.matchId = row.getString("match_id");
                item.match.competition = row.getString("competition");
                item.match.homeTeam = row.getString("home_team");
                item.match.awayTeam = row.getString("away_team");
                item.match.kickoffMillis = row.getLong("kickoff");
                if (day.scored()) {
                    item.result = row.getBoolean("voided")
                            ? MatchResult.voided(item.match.matchId)
                            : MatchResult.finished(item.match.matchId,
                                    row.getInt("home_goals"), row.getInt("away_goals"));
                }
                matches.put(item.match.matchId, item);
            }
        }
        try (PreparedStatement query = db.prepareStatement(
                "SELECT p.*, m.username FROM predictions p JOIN members m ON m.user_id = p.user_id "
                        + "ORDER BY LOWER(m.username)");
             ResultSet row = query.executeQuery()) {
            while (row.next()) {
                DayMatch item = matches.get(row.getString("match_id"));
                if (row.getInt("user_id") == userId) {
                    item.mine = new Prediction(item.match.matchId,
                            row.getInt("home_goals"), row.getInt("away_goals"));
                } else if (view.locked) {
                    PlayerPrediction other = new PlayerPrediction();
                    other.username = row.getString("username");
                    other.homeGoals = row.getInt("home_goals");
                    other.awayGoals = row.getInt("away_goals");
                    item.others.add(other);
                }
            }
        }
        view.matches.addAll(matches.values());
        return view;
    }

    synchronized List<LeaderboardEntry> leaderboard() throws SQLException {
        List<LeaderboardEntry> players = new ArrayList<>();
        try (PreparedStatement query = db.prepareStatement("SELECT * FROM members");
             ResultSet row = query.executeQuery()) {
            while (row.next()) {
                LeaderboardEntry entry = new LeaderboardEntry();
                entry.userId = row.getInt("user_id");
                entry.username = row.getString("username");
                entry.points = row.getInt("points");
                entry.exactScores = row.getInt("exact_scores");
                players.add(entry);
            }
        }
        return Ranking.rank(players);
    }

    /** The points this player gets for a result, or null without a prediction. */
    private Integer pointsFor(int userId, MatchResult result) throws SQLException {
        try (PreparedStatement query = prepare(
                "SELECT home_goals, away_goals FROM predictions WHERE user_id = ? AND match_id = ?",
                userId, result.matchId);
             ResultSet row = query.executeQuery()) {
            return row.next()
                    ? ScoringRule.points(row.getInt(1), row.getInt(2), result.homeGoals, result.awayGoals)
                    : null;
        }
    }

    private List<AchievementRules.Player> players() throws SQLException {
        List<AchievementRules.Player> players = new ArrayList<>();
        try (PreparedStatement query = prepare("SELECT * FROM members ORDER BY user_id");
             ResultSet row = query.executeQuery()) {
            while (row.next()) {
                AchievementRules.Player player =
                        new AchievementRules.Player(row.getInt("user_id"), row.getString("username"));
                player.points = row.getInt("points");
                player.exactScores = row.getInt("exact_scores");
                player.streak = row.getInt("streak");
                player.dayStreak = row.getInt("day_streak");
                player.predicted = row.getInt("predicted");
                players.add(player);
            }
        }
        return players;
    }

    /** Keeps the first date an achievement was earned. */
    private boolean award(int userId, String code, String date) throws SQLException {
        return update("INSERT INTO achievements (user_id, code, earned_on) SELECT ?, ?, ? WHERE NOT EXISTS "
                + "(SELECT 1 FROM achievements WHERE user_id = ? AND code = ?)", userId, code, date, userId, code) > 0;
    }

    synchronized AchievementList achievements() throws SQLException {
        Map<String, AchievementEntry> entries = new LinkedHashMap<>();
        for (String code : Achievement.ALL) {
            AchievementEntry entry = new AchievementEntry();
            entry.code = code;
            entries.put(code, entry);
        }
        try (PreparedStatement query = prepare(
                "SELECT a.*, m.username FROM achievements a JOIN members m ON m.user_id = a.user_id "
                        + "ORDER BY a.earned_on, LOWER(m.username)");
             ResultSet row = query.executeQuery()) {
            while (row.next()) {
                AchievementHolder holder = new AchievementHolder();
                holder.userId = row.getInt("user_id");
                holder.username = row.getString("username");
                holder.date = row.getString("earned_on");
                entries.get(row.getString("code")).holders.add(holder);
            }
        }
        AchievementList list = new AchievementList();
        list.achievements.addAll(entries.values());
        return list;
    }

    synchronized List<Member> members() throws SQLException {
        List<Member> members = new ArrayList<>();
        try (PreparedStatement query = prepare("SELECT user_id, username FROM members ORDER BY LOWER(username)");
             ResultSet row = query.executeQuery()) {
            while (row.next()) {
                members.add(new Member(row.getInt(1), row.getString(2)));
            }
        }
        return members;
    }

    /** Forgets a member who left or was kicked, with all their progress. */
    synchronized boolean removeMember(String packetId, int userId) throws SQLException {
        return transaction(() -> {
            if (!markProcessed(packetId)) {
                return false;
            }
            update("DELETE FROM predictions WHERE user_id = ?", userId);
            update("DELETE FROM achievements WHERE user_id = ?", userId);
            update("DELETE FROM private_messages WHERE from_user = ? OR to_user = ?", userId, userId);
            update("DELETE FROM members WHERE user_id = ?", userId);
            return true;
        });
    }

    // ---- private messages ----

    /** Stores a message until the recipient has it. Sending the same id again changes nothing. */
    synchronized void holdMessage(ChatMessage message) throws SQLException, ServiceException {
        if (!isMember(message.fromUserId) || !isMember(message.toUserId)) {
            throw new ServiceException(ErrorCode.NOT_MEMBER, "Both players must be members");
        }
        try (PreparedStatement query = prepare(
                "SELECT count(*) FROM private_messages WHERE from_user = ? AND to_user = ?",
                message.fromUserId, message.toUserId);
             ResultSet row = query.executeQuery()) {
            row.next();
            if (row.getInt(1) >= MAX_HELD) {
                throw new ServiceException(ErrorCode.INVALID_MESSAGE, "Too many undelivered messages");
            }
        }
        update("INSERT INTO private_messages (id, from_user, from_name, to_user, body, sent_at) "
                        + "SELECT ?, ?, ?, ?, ?, ? WHERE NOT EXISTS "
                        + "(SELECT 1 FROM private_messages WHERE from_user = ? AND id = ?)",
                message.id, message.fromUserId, message.fromName, message.toUserId, message.text,
                message.sentAtMillis, message.fromUserId, message.id);
    }

    synchronized List<ChatMessage> heldFor(int userId) throws SQLException {
        List<ChatMessage> messages = new ArrayList<>();
        try (PreparedStatement query = prepare(
                "SELECT * FROM private_messages WHERE to_user = ? ORDER BY seq LIMIT ?", userId, PAGE);
             ResultSet row = query.executeQuery()) {
            while (row.next()) {
                ChatMessage message = new ChatMessage();
                message.id = row.getString("id");
                message.fromUserId = row.getInt("from_user");
                message.fromName = row.getString("from_name");
                message.toUserId = userId;
                message.text = row.getString("body");
                message.sentAtMillis = row.getLong("sent_at");
                messages.add(message);
            }
        }
        return messages;
    }

    synchronized void delivered(int userId, List<String> ids) throws SQLException {
        for (String id : ids) {
            update("DELETE FROM private_messages WHERE to_user = ? AND id = ?", userId, id);
        }
    }

    private boolean isMember(int userId) throws SQLException {
        try (PreparedStatement query = prepare("SELECT 1 FROM members WHERE user_id = ?", userId);
             ResultSet row = query.executeQuery()) {
            return row.next();
        }
    }

    private int count(String table) throws SQLException {
        try (PreparedStatement query = prepare("SELECT count(*) FROM " + table);
             ResultSet row = query.executeQuery()) {
            row.next();
            return row.getInt(1);
        }
    }

    private Day currentDay() throws SQLException {
        try (PreparedStatement query = db.prepareStatement("SELECT * FROM match_day");
             ResultSet row = query.executeQuery()) {
            return row.next()
                    ? new Day(row.getString("id"), row.getString("day_date"),
                            row.getLong("lock_at"), row.getBoolean("scored"))
                    : null;
        }
    }

    private List<String> matchIds() throws SQLException {
        List<String> ids = new ArrayList<>();
        try (PreparedStatement query = db.prepareStatement("SELECT match_id FROM day_matches");
             ResultSet row = query.executeQuery()) {
            while (row.next()) {
                ids.add(row.getString(1));
            }
        }
        return ids;
    }

    private boolean markProcessed(String packetId) throws SQLException {
        try (PreparedStatement query = db.prepareStatement(
                "SELECT 1 FROM processed_packets WHERE packet_id = ?")) {
            query.setString(1, packetId);
            try (ResultSet row = query.executeQuery()) {
                if (row.next()) {
                    return false;
                }
            }
        }
        update("INSERT INTO processed_packets (packet_id) VALUES (?)", packetId);
        return true;
    }

    /** The number of rows changed. */
    private int update(String sql, Object... values) throws SQLException {
        try (PreparedStatement statement = prepare(sql, values)) {
            return statement.executeUpdate();
        }
    }

    private PreparedStatement prepare(String sql, Object... values) throws SQLException {
        PreparedStatement statement = db.prepareStatement(sql);
        for (int i = 0; i < values.length; i++) {
            statement.setObject(i + 1, values[i]);
        }
        return statement;
    }

    private <T, E extends Exception> T transaction(Work<T, E> work) throws SQLException, E {
        db.setAutoCommit(false);
        boolean done = false;
        try {
            T result = work.run();
            db.commit();
            done = true;
            return result;
        } finally {
            if (!done) {
                db.rollback();
            }
            db.setAutoCommit(true);
        }
    }

    @Override
    public synchronized void close() {
        try {
            db.close();
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }
}
