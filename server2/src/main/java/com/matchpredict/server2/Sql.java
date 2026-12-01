package com.matchpredict.server2;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/** Small helpers around plain JDBC. */
final class Sql {
    interface Row<T> {
        T map(ResultSet row) throws SQLException;
    }

    interface Work<T, E extends Exception> {
        T run(Connection db) throws SQLException, E;
    }

    private final DataSource dataSource;

    Sql(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    <T> List<T> list(Row<T> mapper, String sql, Object... values) throws SQLException {
        try (Connection db = dataSource.getConnection()) {
            return list(db, mapper, sql, values);
        }
    }

    /** The first row, or null if there is none. */
    <T> T first(Row<T> mapper, String sql, Object... values) throws SQLException {
        List<T> rows = list(mapper, sql, values);
        return rows.isEmpty() ? null : rows.get(0);
    }

    int update(String sql, Object... values) throws SQLException {
        try (Connection db = dataSource.getConnection()) {
            return update(db, sql, values);
        }
    }

    <T, E extends Exception> T transaction(Work<T, E> work) throws SQLException, E {
        try (Connection db = dataSource.getConnection()) {
            db.setAutoCommit(false);
            boolean done = false;
            try {
                T result = work.run(db);
                db.commit();
                done = true;
                return result;
            } finally {
                if (!done) {
                    db.rollback();
                }
            }
        }
    }

    static <T> List<T> list(Connection db, Row<T> mapper, String sql, Object... values) throws SQLException {
        try (PreparedStatement statement = prepare(db, sql, values);
             ResultSet rows = statement.executeQuery()) {
            List<T> result = new ArrayList<>();
            while (rows.next()) {
                result.add(mapper.map(rows));
            }
            return result;
        }
    }

    static int update(Connection db, String sql, Object... values) throws SQLException {
        try (PreparedStatement statement = prepare(db, sql, values)) {
            return statement.executeUpdate();
        }
    }

    private static PreparedStatement prepare(Connection db, String sql, Object[] values) throws SQLException {
        PreparedStatement statement = db.prepareStatement(sql);
        for (int i = 0; i < values.length; i++) {
            statement.setObject(i + 1, values[i]);
        }
        return statement;
    }
}
