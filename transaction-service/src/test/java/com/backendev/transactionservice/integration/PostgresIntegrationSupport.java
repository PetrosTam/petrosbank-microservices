package com.backendev.transactionservice.integration;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.postgresql.PostgreSQLContainer;

import javax.sql.DataSource;
import java.security.SecureRandom;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A fresh, non-reusable database per test JVM; Testcontainers owns its lifecycle. */
@ActiveProfiles("test")
public abstract class PostgresIntegrationSupport {
    private static final String DATABASE = "petrosbank_it_" + UUID.randomUUID().toString().replace("-", "");
    private static final String JWT_SECRET = newSecret();
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7")
            .withDatabaseName(DATABASE)
            .withUsername("petrosbank_it")
            .withPassword(UUID.randomUUID().toString())
            .withReuse(false);

    static {
        // Do not use @Container with this singleton: cached Spring contexts outlive test classes.
        POSTGRES.start();
    }

    private static String newSecret() {
        byte[] key = new byte[64];
        new SecureRandom().nextBytes(key);
        return Base64.getEncoder().encodeToString(key);
    }

    @DynamicPropertySource
    static void isolatedProperties(DynamicPropertyRegistry registry) {
        // Both JPA and Flyway must use this container, never the developer's environment.
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.datasource.hikari.jdbc-url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.hikari.username", POSTGRES::getUsername);
        registry.add("spring.datasource.hikari.password", POSTGRES::getPassword);
        registry.add("spring.flyway.url", POSTGRES::getJdbcUrl);
        registry.add("spring.flyway.user", POSTGRES::getUsername);
        registry.add("spring.flyway.password", POSTGRES::getPassword);
        registry.add("spring.flyway.enabled", () -> true);
        registry.add("spring.flyway.baseline-on-migrate", () -> false);
        registry.add("spring.flyway.clean-disabled", () -> true);
        registry.add("spring.flyway.validate-on-migrate", () -> true);
        registry.add("spring.flyway.locations", () -> "classpath:db/migration");
        registry.add("spring.flyway.default-schema", () -> "public");
        registry.add("spring.flyway.schemas", () -> "public");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.jpa.open-in-view", () -> false);
        registry.add("spring.sql.init.mode", () -> "never");
        registry.add("JWT_SECRET", () -> JWT_SECRET);
        registry.add("spring.kafka.bootstrap-servers", () -> "127.0.0.1:1");
        registry.add("spring.kafka.listener.auto-startup", () -> false);
        registry.add("spring.data.redis.url", () -> "redis://127.0.0.1:1");
        registry.add("eureka.client.enabled", () -> false);
        registry.add("spring.cloud.discovery.enabled", () -> false);
        registry.add("spring.cloud.service-registry.auto-registration.enabled", () -> false);
    }

    @Autowired
    private DataSource isolatedDataSource;

    @BeforeEach
    void requireIsolatedMigratedDatabase() throws SQLException {
        // Inherited setup runs before the existing subclass deleteAll() fixtures.
        try (var connection = isolatedDataSource.getConnection(); var statement = connection.createStatement()) {
            assertEquals(POSTGRES.getJdbcUrl().split("\\?", 2)[0],
                    connection.getMetaData().getURL().split("\\?", 2)[0], "Unexpected JDBC target");
            assertEquals("PostgreSQL", connection.getMetaData().getDatabaseProductName());
            try (var database = statement.executeQuery("SELECT current_database(), current_setting('server_version_num')")) {
                assertTrue(database.next());
                assertEquals(DATABASE, database.getString(1), "Refusing to use an existing database");
                assertEquals("180007", database.getString(2));
            }
            try (var history = statement.executeQuery(
                    "SELECT count(*) FROM public.flyway_schema_history WHERE success AND version IS NOT NULL")) {
                assertTrue(history.next());
                assertEquals(1, history.getInt(1), "Expected Flyway migrations");
            }
        }
    }

    // Use the real application JWT filter/validator with an ephemeral signing key.
    protected static RequestPostProcessor authenticated() {
        return authenticated("user-123", "ROLE_USER");
    }

    protected static RequestPostProcessor authenticated(String userId, String role) {
        Instant now = Instant.now();
        String token = Jwts.builder()
                .subject("user@example.com")
                .claim("userId", userId)
                .claim("roles", List.of(role))
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(300)))
                .signWith(Keys.hmacShaKeyFor(Base64.getDecoder().decode(JWT_SECRET)))
                .compact();
        return request -> {
            request.addHeader("Authorization", "Bearer " + token);
            return request;
        };
    }
}
