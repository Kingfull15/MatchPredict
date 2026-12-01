package com.matchpredict.server2;

import at.favre.lib.crypto.bcrypt.BCrypt;
import com.matchpredict.common.dto.LoginRequest;
import com.matchpredict.common.dto.Member;
import com.matchpredict.common.dto.RegisterRequest;
import com.matchpredict.common.dto.Session;
import com.matchpredict.common.net.ServiceException;
import com.matchpredict.common.protocol.ErrorCode;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.SQLException;
import java.util.Base64;
import java.util.HexFormat;
import java.util.regex.Pattern;

/** Registration, login and session tokens. */
final class AccountService {
    private static final Pattern USERNAME = Pattern.compile("[A-Za-z0-9_]{3,20}");
    private static final Pattern EMAIL = Pattern.compile("[^@\\s]+@[^@\\s]+\\.[^@\\s]+");
    private static final int MIN_PASSWORD = 6;
    /** BCrypt ignores everything after this many bytes. */
    private static final int MAX_PASSWORD_BYTES = 72;
    private static final int BCRYPT_COST = 11;
    private static final String UNIQUE_VIOLATION = "23505";

    private final Sql sql;
    private final SecureRandom random = new SecureRandom();
    /** Verified when the user does not exist, so both failures take equally long. */
    private final String dummyHash = hashPassword("no-such-user");

    AccountService(Sql sql) {
        this.sql = sql;
    }

    Session register(RegisterRequest request) throws SQLException, ServiceException {
        String username = request.username == null ? "" : request.username.trim();
        String email = request.email == null ? "" : request.email.trim();
        if (!USERNAME.matcher(username).matches()) {
            throw new ServiceException(ErrorCode.INVALID_USERNAME);
        }
        if (email.length() > 254 || !EMAIL.matcher(email).matches()) {
            throw new ServiceException(ErrorCode.INVALID_EMAIL);
        }
        if (request.password == null || request.password.length() < MIN_PASSWORD
                || request.password.getBytes(StandardCharsets.UTF_8).length > MAX_PASSWORD_BYTES) {
            throw new ServiceException(ErrorCode.INVALID_PASSWORD);
        }
        try {
            int id = sql.first(row -> row.getInt(1),
                    "INSERT INTO users (username, email, password_hash) VALUES (?, ?, ?) RETURNING id",
                    username, email, hashPassword(request.password));
            return newSession(id, username);
        } catch (SQLException e) {
            if (UNIQUE_VIOLATION.equals(e.getSQLState())) {
                boolean emailTaken = e.getMessage().contains("users_email_key");
                throw new ServiceException(emailTaken ? ErrorCode.EMAIL_TAKEN : ErrorCode.USERNAME_TAKEN);
            }
            throw e;
        }
    }

    Session login(LoginRequest request) throws SQLException, ServiceException {
        if (request.username == null || request.password == null) {
            throw new ServiceException(ErrorCode.WRONG_CREDENTIALS);
        }
        record User(int id, String name, String hash) {
        }
        User user = sql.first(row -> new User(row.getInt(1), row.getString(2), row.getString(3)),
                "SELECT id, username, password_hash FROM users WHERE LOWER(username) = LOWER(?)",
                request.username.trim());
        boolean correct = request.password.getBytes(StandardCharsets.UTF_8).length <= MAX_PASSWORD_BYTES
                && BCrypt.verifyer().verify(request.password.toCharArray(),
                        user == null ? dummyHash : user.hash()).verified;
        if (user == null || !correct) {
            throw new ServiceException(ErrorCode.WRONG_CREDENTIALS);
        }
        return newSession(user.id(), user.name());
    }

    /** The user a token belongs to. */
    Member authenticate(String token) throws SQLException, ServiceException {
        Member user = token == null ? null : sql.first(
                row -> new Member(row.getInt(1), row.getString(2)),
                "SELECT u.id, u.username FROM sessions s JOIN users u ON u.id = s.user_id "
                        + "WHERE s.token_hash = ? AND s.expires_at > now()",
                sha256(token));
        if (user == null) {
            throw new ServiceException(ErrorCode.UNAUTHORIZED);
        }
        return user;
    }

    void logout(String token) throws SQLException {
        sql.update("DELETE FROM sessions WHERE token_hash = ?", sha256(token));
    }

    private Session newSession(int userId, String username) throws SQLException {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        sql.update("INSERT INTO sessions (token_hash, user_id, expires_at) "
                + "VALUES (?, ?, now() + INTERVAL '30 days')", sha256(token), userId);
        return new Session(token, userId, username);
    }

    private static String hashPassword(String password) {
        return BCrypt.withDefaults().hashToString(BCRYPT_COST, password.toCharArray());
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
