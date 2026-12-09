package com.matchpredict.server2;

import com.matchpredict.common.dto.Member;
import com.matchpredict.common.dto.PendingRequest;
import com.matchpredict.common.net.ServiceException;
import com.matchpredict.common.protocol.ErrorCode;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

/** Leagues, members, join requests and the delivery queue. */
final class LeagueRepository {
    record League(int id, String name, int adminId, String joinCode, List<String> competitions, int port,
                  String token, String status) {
    }

    record Decided(int leagueId, int userId, boolean accepted) {
    }

    record QueuedPacket(long id, String packetId, String type, String payload) {
    }

    private static final String COLUMNS =
            "l.id, l.name, l.admin_user_id, l.join_code, l.football_leagues, l.port, l.token, l.status";

    private final Sql sql;

    LeagueRepository(Sql sql) {
        this.sql = sql;
    }

    private static League league(ResultSet row) throws SQLException {
        return new League(row.getInt(1), row.getString(2), row.getInt(3), row.getString(4),
                List.of(row.getString(5).split(",")), row.getInt(6), row.getString(7), row.getString(8));
    }

    /** Stores a league in the CREATING state with its admin as the first member. */
    League insert(String name, int adminId, String joinCode, List<String> competitions, int port,
                  String token) throws SQLException {
        return sql.transaction(db -> {
            int id = Sql.list(db, row -> row.getInt(1),
                    "INSERT INTO leagues (name, admin_user_id, join_code, football_leagues, port, token, status) "
                            + "VALUES (?, ?, ?, ?, ?, ?, 'CREATING') RETURNING id",
                    name, adminId, joinCode, String.join(",", competitions), port, token).get(0);
            Sql.update(db, "INSERT INTO league_members (league_id, user_id) VALUES (?, ?)", id, adminId);
            return new League(id, name, adminId, joinCode, competitions, port, token, "CREATING");
        });
    }

    void markDeleting(int leagueId) throws SQLException {
        sql.update("UPDATE leagues SET status = 'DELETING' WHERE id = ?", leagueId);
    }

    /** Marks the league for deletion if this user is its admin. */
    void beginDelete(int leagueId, int adminId) throws SQLException, ServiceException {
        if (sql.update("UPDATE leagues SET status = 'DELETING' WHERE id = ? AND admin_user_id = ? "
                + "AND status = 'ACTIVE'", leagueId, adminId) != 1) {
            throw new ServiceException(ErrorCode.NOT_ADMIN, "Only the admin can delete this league");
        }
    }

    void transferAdmin(int leagueId, int adminId, int newAdminId) throws SQLException, ServiceException {
        sql.<Void, ServiceException>transaction(db -> {
            requireAdmin(db, leagueId, adminId);
            if (Sql.list(db, row -> true, "SELECT 1 FROM league_members WHERE league_id = ? AND user_id = ?",
                    leagueId, newAdminId).isEmpty()) {
                throw new ServiceException(ErrorCode.NOT_MEMBER, "That user is not a member");
            }
            Sql.update(db, "UPDATE leagues SET admin_user_id = ? WHERE id = ?", newAdminId, leagueId);
            return null;
        });
    }

    /**
     * Removes a member and queues the news for the league server in one step. An admin removes
     * somebody else; anybody but the admin removes themself.
     */
    void removeMember(int leagueId, int actingUserId, int userId, String packetId, String type, String payload)
            throws SQLException, ServiceException {
        sql.<Void, ServiceException>transaction(db -> {
            int adminId = adminForUpdate(db, leagueId);
            if (actingUserId != userId && actingUserId != adminId) {
                throw new ServiceException(ErrorCode.NOT_ADMIN, "Only the admin can remove members");
            }
            if (userId == adminId) {
                throw new ServiceException(ErrorCode.ADMIN_CANNOT_LEAVE, "Transfer the admin role first");
            }
            if (Sql.update(db, "DELETE FROM league_members WHERE league_id = ? AND user_id = ?",
                    leagueId, userId) != 1) {
                throw new ServiceException(ErrorCode.NOT_MEMBER, "That user is not a member");
            }
            Sql.update(db, "INSERT INTO delivery_queue (league_id, packet_id, type, payload) VALUES (?, ?, ?, ?)",
                    leagueId, packetId, type, payload);
            return null;
        });
    }

    private static void requireAdmin(Connection db, int leagueId, int userId) throws SQLException, ServiceException {
        if (adminForUpdate(db, leagueId) != userId) {
            throw new ServiceException(ErrorCode.NOT_ADMIN, "Only the admin can do that");
        }
    }

    /** The admin of an active league, locking its row until the transaction ends. */
    private static int adminForUpdate(Connection db, int leagueId) throws SQLException, ServiceException {
        List<Integer> admin = Sql.list(db, row -> row.getInt(1),
                "SELECT admin_user_id FROM leagues WHERE id = ? AND status = 'ACTIVE' FOR UPDATE", leagueId);
        if (admin.isEmpty()) {
            throw new ServiceException(ErrorCode.NOT_MEMBER, "No such league");
        }
        return admin.get(0);
    }

    void activate(int leagueId) throws SQLException {
        sql.update("UPDATE leagues SET status = 'ACTIVE' WHERE id = ?", leagueId);
    }

    void delete(int leagueId) throws SQLException {
        sql.update("DELETE FROM leagues WHERE id = ?", leagueId);
    }

    /** A league in any state, or null. */
    League find(int leagueId) throws SQLException {
        return sql.first(LeagueRepository::league,
                "SELECT " + COLUMNS + " FROM leagues l WHERE l.id = ?", leagueId);
    }

    League findActiveByCode(String code) throws SQLException {
        return sql.first(LeagueRepository::league,
                "SELECT " + COLUMNS + " FROM leagues l WHERE l.join_code = ? AND l.status = 'ACTIVE'", code);
    }

    List<League> byStatus(String status) throws SQLException {
        return sql.list(LeagueRepository::league,
                "SELECT " + COLUMNS + " FROM leagues l WHERE l.status = ? ORDER BY l.id", status);
    }

    List<League> activeOf(int userId) throws SQLException {
        return sql.list(LeagueRepository::league,
                "SELECT " + COLUMNS + " FROM leagues l JOIN league_members m ON m.league_id = l.id "
                        + "WHERE m.user_id = ? AND l.status = 'ACTIVE' ORDER BY LOWER(l.name), l.id", userId);
    }

    List<Integer> usedPorts() throws SQLException {
        return sql.list(row -> row.getInt(1), "SELECT port FROM leagues");
    }

    boolean isMember(int leagueId, int userId) throws SQLException {
        return sql.first(row -> true,
                "SELECT 1 FROM league_members WHERE league_id = ? AND user_id = ?", leagueId, userId) != null;
    }

    List<Member> members(int leagueId) throws SQLException {
        return sql.list(row -> new Member(row.getInt(1), row.getString(2)),
                "SELECT u.id, u.username FROM league_members m JOIN users u ON u.id = m.user_id "
                        + "WHERE m.league_id = ? ORDER BY m.joined_at", leagueId);
    }

    /** False if this user already has a pending request for the league. */
    boolean addJoinRequest(int leagueId, int userId) throws SQLException {
        return sql.update("INSERT INTO join_requests (league_id, user_id) VALUES (?, ?) "
                + "ON CONFLICT (league_id, user_id) WHERE status = 'PENDING' DO NOTHING", leagueId, userId) == 1;
    }

    List<PendingRequest> pendingFor(int adminId) throws SQLException {
        return sql.list(row -> {
            PendingRequest request = new PendingRequest();
            request.id = row.getLong(1);
            request.leagueId = row.getInt(2);
            request.leagueName = row.getString(3);
            request.username = row.getString(4);
            return request;
        }, "SELECT r.id, l.id, l.name, u.username FROM join_requests r "
                + "JOIN leagues l ON l.id = r.league_id JOIN users u ON u.id = r.user_id "
                + "WHERE l.admin_user_id = ? AND l.status = 'ACTIVE' AND r.status = 'PENDING' ORDER BY r.id", adminId);
    }

    /** Accepts or declines a pending request; only the admin of that league may do so. */
    Decided decide(long requestId, int adminId, boolean accept) throws SQLException, ServiceException {
        return sql.<Decided, ServiceException>transaction(db -> {
            List<Decided> rows = Sql.list(db,
                    row -> new Decided(row.getInt(1), row.getInt(2), accept),
                    "UPDATE join_requests r SET status = ? FROM leagues l "
                            + "WHERE r.id = ? AND r.status = 'PENDING' AND l.id = r.league_id "
                            + "AND l.admin_user_id = ? AND l.status = 'ACTIVE' RETURNING r.league_id, r.user_id",
                    accept ? "ACCEPTED" : "DECLINED", requestId, adminId);
            if (rows.isEmpty()) {
                throw new ServiceException(ErrorCode.NOT_ADMIN, "No such pending request for your leagues");
            }
            if (accept) {
                Sql.update(db, "INSERT INTO league_members (league_id, user_id) VALUES (?, ?) "
                        + "ON CONFLICT DO NOTHING", rows.get(0).leagueId(), rows.get(0).userId());
            }
            return rows.get(0);
        });
    }

    /** Queuing the same packet twice has no effect. */
    void enqueue(int leagueId, String packetId, String type, String payload) throws SQLException {
        sql.update("INSERT INTO delivery_queue (league_id, packet_id, type, payload) VALUES (?, ?, ?, ?) "
                + "ON CONFLICT (packet_id) DO NOTHING", leagueId, packetId, type, payload);
    }

    QueuedPacket nextPacket(int leagueId) throws SQLException {
        return sql.first(row -> new QueuedPacket(row.getLong(1), row.getString(2), row.getString(3),
                        row.getString(4)),
                "SELECT id, packet_id, type, payload FROM delivery_queue WHERE league_id = ? ORDER BY id LIMIT 1",
                leagueId);
    }

    void removePacket(long id) throws SQLException {
        sql.update("DELETE FROM delivery_queue WHERE id = ?", id);
    }
}
