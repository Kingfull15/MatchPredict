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
            for (String matchId : matchIds()) {
                MatchResult result = results.getOrDefault(matchId, MatchResult.voided(matchId));
                update("UPDATE day_matches SET voided = ?, home_goals = ?, away_goals = ? WHERE match_id = ?",
                        result.voided, result.homeGoals, result.awayGoals, matchId);
                if (!result.voided) {
                    score(result);
                }
            }
            update("DELETE FROM predictions");
            update("UPDATE match_day SET scored = TRUE");
            return true;
        });
    }

    synchronized void savePredictions(int userId, SavePredictionsRequest request, long now)
            throws SQLException, ServiceException {
        this.<Void, ServiceException>transaction(() -> {
            Day day = currentDay();
            if (day == null || !day.id().equals(request.matchDayId) || day.scored() || now >= day.lockAt()) {
                throw new ServiceException(ErrorCode.LOCKED, "Predictions are locked");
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
            return null;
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

    private void score(MatchResult result) throws SQLException {
        try (PreparedStatement query = db.prepareStatement("SELECT * FROM predictions WHERE match_id = ?")) {
            query.setString(1, result.matchId);
            try (ResultSet row = query.executeQuery()) {
                while (row.next()) {
                    int points = ScoringRule.points(row.getInt("home_goals"), row.getInt("away_goals"),
                            result.homeGoals, result.awayGoals);
                    update("UPDATE members SET points = points + ?, exact_scores = exact_scores + ? "
                                    + "WHERE user_id = ?",
                            points, points == ScoringRule.EXACT ? 1 : 0, row.getInt("user_id"));
                }
            }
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

    private void update(String sql, Object... values) throws SQLException {
        try (PreparedStatement statement = db.prepareStatement(sql)) {
            for (int i = 0; i < values.length; i++) {
                statement.setObject(i + 1, values[i]);
            }
            statement.executeUpdate();
        }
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
