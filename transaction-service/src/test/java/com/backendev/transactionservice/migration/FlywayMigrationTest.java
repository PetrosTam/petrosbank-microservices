package com.backendev.transactionservice.migration;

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
            assertEquals(5, flyway.migrate().migrationsExecuted);
            flyway.validate();
            assertEquals(0, count(connection, "SELECT COUNT(*) FROM account_balances"));
            assertEquals(0, count(connection, "SELECT COUNT(*) FROM transactions"));
            assertEquals(0, count(connection, "SELECT COUNT(*) FROM transaction_idempotency"));
            assertEquals(0, count(connection, "SELECT COUNT(*) FROM transaction_outbox"));
            assertEquals(0, count(connection, "SELECT COUNT(*) FROM balance_projection"));
            assertEquals(0, flyway.migrate().migrationsExecuted);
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
    void upgradeFromV1PreservesValidBalanceAndRejectsNegativeValues() throws SQLException {
        String url = isolatedUrl();
        try (Connection connection = DriverManager.getConnection(url, "sa", "");
             var statement = connection.createStatement()) {
            Flyway.configure().dataSource(url, "sa", "").locations("classpath:db/migration")
                    .target("1").cleanDisabled(true).load().migrate();
            statement.execute("INSERT INTO account_balances VALUES (1, 25.50, CURRENT_TIMESTAMP)");
            assertEquals(1, Flyway.configure().dataSource(url, "sa", "").locations("classpath:db/migration")
                    .target("2").cleanDisabled(true).load().migrate().migrationsExecuted);
            assertEquals(1, count(connection, "SELECT COUNT(*) FROM account_balances WHERE balance = 25.50"));
            assertThrows(SQLException.class, () -> statement.execute("UPDATE account_balances SET balance = -1"));
            assertThrows(SQLException.class, () -> statement.execute("UPDATE account_balances SET balance = NULL"));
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
