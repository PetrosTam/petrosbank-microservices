package com.backendev.userservice.integration;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;
import org.springframework.data.redis.core.StringRedisTemplate;

import javax.sql.DataSource;
import java.security.SecureRandom;
import java.sql.SQLException;
import java.util.Base64;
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

    private static final String REDIS_PASSWORD = UUID.randomUUID().toString().replace("-", "");
    private static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:8.12.2-alpine"))
            .withExposedPorts(6379).withCommand("redis-server", "--requirepass", REDIS_PASSWORD).withReuse(false);

    static {
        // Do not use @Container with this singleton: cached Spring contexts outlive test classes.
        POSTGRES.start();
        REDIS.start();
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
        registry.add("security.jwt.access-token-expiration-ms", () -> 900_000L);
        registry.add("spring.kafka.bootstrap-servers", () -> "127.0.0.1:1");
        registry.add("spring.kafka.listener.auto-startup", () -> false);
        registry.add("spring.data.redis.url", () -> "redis://:" + REDIS_PASSWORD + "@" + REDIS.getHost() + ":" + REDIS.getMappedPort(6379) + "/0");
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("spring.data.redis.password", () -> REDIS_PASSWORD);
        registry.add("eureka.client.enabled", () -> false);
        registry.add("spring.cloud.discovery.enabled", () -> false);
        registry.add("spring.cloud.service-registry.auto-registration.enabled", () -> false);
    }

    @Autowired
    private DataSource isolatedDataSource;

    @Autowired(required = false)
    private StringRedisTemplate isolatedRedis;

    @BeforeEach
    void requireIsolatedMigratedDatabase() throws SQLException {
        if (isolatedRedis != null) {
            var factory = isolatedRedis.getConnectionFactory();
            assertTrue(factory instanceof org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory);
            var lettuce = (org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory) factory;
            assertEquals(REDIS.getHost(), lettuce.getHostName(), "Refusing an external Redis host");
            assertEquals(REDIS.getMappedPort(6379).intValue(), lettuce.getPort(), "Refusing an external Redis port");
            assertEquals(0, lettuce.getDatabase());
        }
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
                assertEquals(3, history.getInt(1), "Expected Flyway migrations");
            }
            try (var roles = statement.executeQuery(
                    "SELECT count(*) FROM public.roles WHERE name IN ('ROLE_USER', 'ROLE_ADMIN')")) {
                assertTrue(roles.next());
                assertEquals(2, roles.getInt(1), "Flyway reference roles must exist");
            }
        }
    }

}
