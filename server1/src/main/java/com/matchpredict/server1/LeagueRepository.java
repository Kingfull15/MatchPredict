package com.matchpredict.server1;

import com.matchpredict.common.dto.LeagueRegistration;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Active leagues and the football competitions each one follows. */
final class LeagueRepository {
    private final DataSource dataSource;

    LeagueRepository(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    void save(LeagueRegistration league) throws SQLException {
        try (Connection db = dataSource.getConnection()) {
            db.setAutoCommit(false);
            try (PreparedStatement upsert = db.prepareStatement(
                    "INSERT INTO leagues (id, name) VALUES (?, ?) "
                            + "ON CONFLICT (id) DO UPDATE SET name = EXCLUDED.name");
                 PreparedStatement clear = db.prepareStatement("DELETE FROM subscriptions WHERE league_id = ?");
                 PreparedStatement add = db.prepareStatement(
                         "INSERT INTO subscriptions (league_id, football_league) VALUES (?, ?)")) {
                upsert.setInt(1, league.leagueId);
                upsert.setString(2, league.name);
                upsert.executeUpdate();
                clear.setInt(1, league.leagueId);
                clear.executeUpdate();
                for (String competition : league.competitions) {
                    add.setInt(1, league.leagueId);
                    add.setString(2, competition);
                    add.executeUpdate();
                }
                db.commit();
            } catch (SQLException e) {
                db.rollback();
                throw e;
            }
        }
    }

    void delete(int leagueId) throws SQLException {
        try (Connection db = dataSource.getConnection();
             PreparedStatement delete = db.prepareStatement("DELETE FROM leagues WHERE id = ?")) {
            delete.setInt(1, leagueId);
            delete.executeUpdate();
        }
    }

    List<LeagueRegistration> findAll() throws SQLException {
        Map<Integer, LeagueRegistration> leagues = new LinkedHashMap<>();
        try (Connection db = dataSource.getConnection();
             PreparedStatement query = db.prepareStatement(
                     "SELECT l.id, l.name, s.football_league FROM leagues l "
                             + "JOIN subscriptions s ON s.league_id = l.id ORDER BY l.id, s.football_league");
             ResultSet rows = query.executeQuery()) {
            while (rows.next()) {
                int id = rows.getInt(1);
                String name = rows.getString(2);
                leagues.computeIfAbsent(id, key -> new LeagueRegistration(key, name, new ArrayList<>()))
                        .competitions.add(rows.getString(3));
            }
        }
        return new ArrayList<>(leagues.values());
    }
}
