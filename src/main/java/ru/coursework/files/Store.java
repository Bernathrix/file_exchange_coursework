package ru.coursework.files;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

final class Store {
    record User(long id, String login, String passwordHash) {}
    record Session(long userId, String login, String csrfToken) {}
    record FileInfo(String id, String name, int size, long createdAt) {}
    record Download(String name, byte[] contents) {}
    record Link(String token, String name, int size, long expiresAt) {}

    private final String url;

    Store(Path database, String schema) throws SQLException {
        url = "jdbc:sqlite:" + database.toAbsolutePath();
        try (Connection connection = connect(); var statement = connection.createStatement()) {
            statement.execute("PRAGMA journal_mode = WAL");
            for (String command : schema.split(";")) {
                if (!command.isBlank()) statement.execute(command);
            }
        }
    }

    private Connection connect() throws SQLException {
        Connection connection = DriverManager.getConnection(url);
        try (var statement = connection.createStatement()) {
            statement.execute("PRAGMA foreign_keys = ON");
            statement.execute("PRAGMA busy_timeout = 5000");
            return connection;
        } catch (SQLException error) {
            connection.close();
            throw error;
        }
    }

    boolean register(String login, String passwordHash, long now) throws SQLException {
        return update("""
                INSERT INTO users(login, password_hash, created_at) VALUES (?, ?, ?)
                ON CONFLICT(login) DO NOTHING
                """, login, passwordHash, now) == 1;
    }

    User user(String login) throws SQLException {
        return first("SELECT id, login, password_hash FROM users WHERE login = ?",
                row -> new User(row.getLong(1), row.getString(2), row.getString(3)), login);
    }

    void createSession(String tokenHash, long userId, String csrf, long now, long expires) throws SQLException {
        update("DELETE FROM sessions WHERE expires_at <= ?", now);
        update("INSERT INTO sessions(token_hash, user_id, csrf_token, expires_at) VALUES (?, ?, ?, ?)",
                tokenHash, userId, csrf, expires);
    }

    Session session(String tokenHash, long now) throws SQLException {
        return first("""
                SELECT u.id, u.login, s.csrf_token FROM sessions s
                JOIN users u ON u.id = s.user_id WHERE s.token_hash = ? AND s.expires_at > ?
                """, row -> new Session(row.getLong(1), row.getString(2), row.getString(3)), tokenHash, now);
    }

    void removeSession(String tokenHash) throws SQLException {
        update("DELETE FROM sessions WHERE token_hash = ?", tokenHash);
    }

    boolean upload(String id, long owner, String name, byte[] bytes, long now, long quota) throws SQLException {
        return update("""
                INSERT INTO files(id, user_id, name, size, contents, created_at)
                SELECT ?, ?, ?, ?, ?, ?
                WHERE COALESCE((SELECT SUM(size) FROM files WHERE user_id = ?), 0) + ? <= ?
                """, id, owner, name, bytes.length, bytes, now, owner, bytes.length, quota) == 1;
    }

    List<FileInfo> files(long owner) throws SQLException {
        return select("""
                SELECT id, name, size, created_at FROM files WHERE user_id = ?
                ORDER BY created_at DESC, rowid DESC
                """, row -> new FileInfo(row.getString(1), row.getString(2), row.getInt(3), row.getLong(4)), owner);
    }

    long usedBytes(long owner) throws SQLException {
        return first("SELECT COALESCE(SUM(size), 0) FROM files WHERE user_id = ?",
                row -> row.getLong(1), owner);
    }

    Download ownedDownload(long owner, String id) throws SQLException {
        return first("SELECT name, contents FROM files WHERE user_id = ? AND id = ?",
                Store::download, owner, id);
    }

    boolean removeFile(long owner, String id) throws SQLException {
        return update("DELETE FROM files WHERE user_id = ? AND id = ?", owner, id) == 1;
    }

    boolean createLink(long owner, String fileId, String token, long now, long expires) throws SQLException {
        return update("""
                INSERT INTO shares(token, file_id, created_at, expires_at)
                SELECT ?, id, ?, ? FROM files WHERE id = ? AND user_id = ?
                """, token, now, expires, fileId, owner) == 1;
    }

    List<Link> links(long owner) throws SQLException {
        return select("""
                SELECT s.token, f.name, f.size, s.expires_at FROM shares s JOIN files f ON f.id = s.file_id
                WHERE f.user_id = ? ORDER BY s.created_at DESC, s.rowid DESC
                """, Store::link, owner);
    }

    Link publicLink(String token, long now) throws SQLException {
        return first("""
                SELECT s.token, f.name, f.size, s.expires_at FROM shares s JOIN files f ON f.id = s.file_id
                WHERE s.token = ? AND s.expires_at > ?
                """, Store::link, token, now);
    }

    Download sharedDownload(String token, long now) throws SQLException {
        return first("""
                SELECT f.name, f.contents FROM shares s JOIN files f ON f.id = s.file_id
                WHERE s.token = ? AND s.expires_at > ?
                """, Store::download, token, now);
    }

    boolean revokeLink(long owner, String token) throws SQLException {
        return update("""
                DELETE FROM shares WHERE token = ? AND file_id IN (SELECT id FROM files WHERE user_id = ?)
                """, token, owner) == 1;
    }

    private static Link link(ResultSet row) throws SQLException {
        return new Link(row.getString(1), row.getString(2), row.getInt(3), row.getLong(4));
    }

    private static Download download(ResultSet row) throws SQLException {
        return new Download(row.getString(1), row.getBytes(2));
    }

    private int update(String sql, Object... parameters) throws SQLException {
        try (Connection connection = connect(); var statement = connection.prepareStatement(sql)) {
            bind(statement, parameters);
            return statement.executeUpdate();
        }
    }

    private <T> T first(String sql, Mapper<T> mapper, Object... parameters) throws SQLException {
        List<T> rows = select(sql, mapper, parameters);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private <T> List<T> select(String sql, Mapper<T> mapper, Object... parameters) throws SQLException {
        try (Connection connection = connect(); var statement = connection.prepareStatement(sql)) {
            bind(statement, parameters);
            try (ResultSet result = statement.executeQuery()) {
                List<T> rows = new ArrayList<>();
                while (result.next()) rows.add(mapper.map(result));
                return rows;
            }
        }
    }

    private static void bind(java.sql.PreparedStatement statement, Object[] parameters) throws SQLException {
        for (int i = 0; i < parameters.length; i++) {
            if (parameters[i] instanceof byte[] bytes) statement.setBytes(i + 1, bytes);
            else statement.setObject(i + 1, parameters[i]);
        }
    }

    @FunctionalInterface
    private interface Mapper<T> {
        T map(ResultSet row) throws SQLException;
    }
}
