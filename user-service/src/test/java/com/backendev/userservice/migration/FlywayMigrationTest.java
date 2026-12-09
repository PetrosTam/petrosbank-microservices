package com.backendev.userservice.migration;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class FlywayMigrationTest {

    @Test
    void migratesEmptyDatabaseAndDoesNotReapplyMigrations() throws SQLException {
        String url = isolatedUrl();
        try (Connection connection = DriverManager.getConnection(url, "sa", "")) {
            Flyway flyway = flyway(url);
            assertEquals(3, flyway.migrate().migrationsExecuted);
            flyway.validate();
            assertEquals(0, count(connection, "SELECT COUNT(*) FROM users"));
            assertEquals(2, count(connection, "SELECT COUNT(*) FROM roles"));
            assertEquals(0, count(connection, "SELECT COUNT(*) FROM user_roles"));
            assertEquals(0, count(connection, "SELECT COUNT(*) FROM refresh_tokens"));
            assertEquals(0, count(connection, "SELECT COUNT(*) FROM audit_logs"));
            assertEquals(2, count(connection, "SELECT COUNT(*) FROM roles WHERE name IN ('ROLE_ADMIN', 'ROLE_USER')"));
            assertEquals(0, flyway.migrate().migrationsExecuted);
            assertEquals(0, count(connection, "SELECT COUNT(*) FROM users"));
            assertEquals(2, count(connection, "SELECT COUNT(*) FROM roles"));
            assertEquals(0, count(connection, "SELECT COUNT(*) FROM user_roles"));
            assertEquals(0, count(connection, "SELECT COUNT(*) FROM refresh_tokens"));
            assertEquals(0, count(connection, "SELECT COUNT(*) FROM audit_logs"));
            assertEquals(2, count(connection, "SELECT COUNT(*) FROM roles WHERE name IN ('ROLE_ADMIN', 'ROLE_USER')"));
        }
    }

    @Test
    void refusesNonEmptyUnmanagedSchema() throws SQLException {
        String url = isolatedUrl();
        try (Connection connection = DriverManager.getConnection(url, "sa", "");
             var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE retained_data (id BIGINT PRIMARY KEY)");
            statement.execute("INSERT INTO retained_data VALUES (1)");
            assertThrows(FlywayException.class, () -> flyway(url).migrate());
            assertEquals(1, count(connection, "SELECT COUNT(*) FROM retained_data"));
        }
    }

    @Test
    void invalidatesLegacyPlaintextWithoutDeletingItsRow() throws SQLException {
        String url = isolatedUrl();
        try (Connection connection = DriverManager.getConnection(url, "sa", "");
             var statement = connection.createStatement()) {
            Flyway.configure().dataSource(url, "sa", "").locations("classpath:db/migration")
                    .target("2").load().migrate();
            statement.execute("INSERT INTO users (id, email) VALUES (10, 'legacy@example.invalid')");
            statement.execute("INSERT INTO refresh_tokens (created_at, expiry_date, revoked, token, user_id) "
                    + "VALUES (CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, FALSE, 'legacy-secret', 10)");
            assertEquals(1, flyway(url).migrate().migrationsExecuted);
            assertEquals(1, count(connection, "SELECT COUNT(*) FROM refresh_tokens"));
            assertEquals(1, count(connection, "SELECT COUNT(*) FROM refresh_tokens WHERE revoked = TRUE AND token_hash LIKE 'legacy-invalid-%'"));
            assertEquals(0, count(connection, "SELECT COUNT(*) FROM refresh_tokens WHERE token_hash = 'legacy-secret'"));
        }
    }

    private static String isolatedUrl() {
        return "jdbc:h2:mem:flyway_" + UUID.randomUUID().toString().replace("-", "") + ";MODE=PostgreSQL";
    }

    private static Flyway flyway(String url) {
        return Flyway.configure().dataSource(url, "sa", "")
                .locations("classpath:db/migration")
                .baselineOnMigrate(false).cleanDisabled(true).load();
    }

    private static int count(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement(); var rows = statement.executeQuery(sql)) {
            rows.next();
            return rows.getInt(1);
        }
    }
}
