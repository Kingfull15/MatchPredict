package com.matchpredict.server1;

import com.fasterxml.jackson.core.type.TypeReference;
import com.matchpredict.common.dto.Match;
import com.matchpredict.common.protocol.Json;

import javax.sql.DataSource;
import java.io.IOException;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Match days, the job log and the outbox. */
final class Database {
    static final String MATCHES_JOB = "MATCHES";
    static final String RESULTS_JOB = "RESULTS";

    record Outgoing(long id, String packetId, String type, String payload) {
    }

    /** A packet that is about to be queued. */
    record Packet(String type, Object payload) {
    }

    private interface Work {
        void run(Connection db) throws SQLException;
    }

    private final DataSource dataSource;

    Database(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    /** Stores the day, its packets and the finished job together. */
    void saveDay(MatchDay day, List<Packet> packets) throws SQLException {
        transaction(db -> {
            update(db, "INSERT INTO match_days (id, day_date, competitions, matches) VALUES (?, ?, ?, ?) "
                            + "ON CONFLICT (id) DO UPDATE SET competitions = EXCLUDED.competitions, "
                            + "matches = EXCLUDED.matches",
                    day.id(), Date.valueOf(day.date()), String.join(",", day.competitions()),
                    Json.write(day.matches()));
            queue(db, packets);
            logJob(db, day.date(), MATCHES_JOB, "DONE");
        });
    }

    /** Queues the results and closes the day together. */
    void closeDay(MatchDay day, List<Packet> packets) throws SQLException {
        transaction(db -> {
            queue(db, packets);
            update(db, "UPDATE match_days SET results_sent = TRUE WHERE id = ?", day.id());
            logJob(db, day.date(), RESULTS_JOB, "DONE");
        });
    }

    /** The oldest day whose results have not been sent, or null. */
    MatchDay openDay() throws SQLException {
        try (Connection db = dataSource.getConnection();
             PreparedStatement query = db.prepareStatement(
                     "SELECT id, day_date, competitions, matches FROM match_days WHERE NOT results_sent "
                             + "ORDER BY day_date, id LIMIT 1");
             ResultSet row = query.executeQuery()) {
            if (!row.next()) {
                return null;
            }
            Set<String> competitions = new LinkedHashSet<>();
            for (String code : row.getString(3).split(",")) {
                if (!code.isEmpty()) {
                    competitions.add(code);
                }
            }
            List<Match> matches = Json.MAPPER.readValue(row.getString(4), new TypeReference<>() {
            });
            return new MatchDay(row.getString(1), row.getDate(2).toLocalDate(), competitions, matches);
        } catch (IOException e) {
            throw new SQLException("Unreadable match day", e);
        }
    }

    boolean jobDone(LocalDate date, String type) throws SQLException {
        try (Connection db = dataSource.getConnection();
             PreparedStatement query = db.prepareStatement(
                     "SELECT 1 FROM job_log WHERE job_date = ? AND job_type = ? AND status = 'DONE'")) {
            query.setDate(1, Date.valueOf(date));
            query.setString(2, type);
            try (ResultSet row = query.executeQuery()) {
                return row.next();
            }
        }
    }

    void jobFailed(LocalDate date, String type) throws SQLException {
        try (Connection db = dataSource.getConnection()) {
            logJob(db, date, type, "FAILED");
        }
    }

    void queue(List<Packet> packets) throws SQLException {
        transaction(db -> queue(db, packets));
    }

    Outgoing nextPacket() throws SQLException {
        try (Connection db = dataSource.getConnection();
             PreparedStatement query = db.prepareStatement(
                     "SELECT id, packet_id, type, payload FROM outbox ORDER BY id LIMIT 1");
             ResultSet row = query.executeQuery()) {
            return row.next()
                    ? new Outgoing(row.getLong(1), row.getString(2), row.getString(3), row.getString(4))
                    : null;
        }
    }

    void removePacket(long id) throws SQLException {
        try (Connection db = dataSource.getConnection()) {
            update(db, "DELETE FROM outbox WHERE id = ?", id);
        }
    }

    int queuedPackets() throws SQLException {
        try (Connection db = dataSource.getConnection();
             PreparedStatement query = db.prepareStatement("SELECT count(*) FROM outbox");
             ResultSet row = query.executeQuery()) {
            row.next();
            return row.getInt(1);
        }
    }

    private static void queue(Connection db, List<Packet> packets) throws SQLException {
        List<Packet> list = new ArrayList<>(packets);
        for (Packet packet : list) {
            update(db, "INSERT INTO outbox (packet_id, type, payload) VALUES (?, ?, ?)",
                    UUID.randomUUID().toString(), packet.type(), Json.write(packet.payload()));
        }
    }

    private static void logJob(Connection db, LocalDate date, String type, String status) throws SQLException {
        update(db, "INSERT INTO job_log (job_date, job_type, status) VALUES (?, ?, ?) "
                        + "ON CONFLICT (job_date, job_type) DO UPDATE SET status = EXCLUDED.status",
                Date.valueOf(date), type, status);
    }

    private static void update(Connection db, String sql, Object... values) throws SQLException {
        try (PreparedStatement statement = db.prepareStatement(sql)) {
            for (int i = 0; i < values.length; i++) {
                statement.setObject(i + 1, values[i]);
            }
            statement.executeUpdate();
        }
    }

    private void transaction(Work work) throws SQLException {
        try (Connection db = dataSource.getConnection()) {
            db.setAutoCommit(false);
            boolean done = false;
            try {
                work.run(db);
                db.commit();
                done = true;
            } finally {
                if (!done) {
                    db.rollback();
                }
            }
        }
    }
}
