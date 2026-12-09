package com.backendev.userservice.integration.service;

import com.backendev.userservice.dto.AuthRequest;
import com.backendev.userservice.dto.AuthResponse;
import com.backendev.userservice.dto.UserRegistrationRequest;
import com.backendev.userservice.exception.InvalidRefreshTokenException;
import com.backendev.userservice.integration.PostgresIntegrationSupport;
import com.backendev.userservice.messaging.UserEventPublisher;
import com.backendev.userservice.security.jwt.JwtService;
import com.backendev.userservice.service.LoginService;
import com.backendev.userservice.service.UsersService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class TokenLifecycleIT extends PostgresIntegrationSupport {
    @MockitoBean private UserEventPublisher isolatedEventPublisher;
    @Autowired private UsersService users;
    @Autowired private LoginService login;
    @Autowired private JwtService jwt;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private javax.sql.DataSource dataSource;
    @Autowired private org.springframework.data.redis.core.StringRedisTemplate redis;
    private String email;
    private static final String PASSWORD = "Test-password123!";

    @BeforeEach
    void registerCustomer() {
        email = "token-" + UUID.randomUUID() + "@example.invalid";
        users.registerUser(UserRegistrationRequest.builder().firstName("Token").lastName("Test")
                .email(email).password(PASSWORD).phone("99999999").build());
    }

    @AfterEach
    void deleteOnlyThisTestCustomer() {
        if (email == null) return;
        jdbc.update("DELETE FROM refresh_tokens WHERE user_id IN (SELECT id FROM users WHERE email = ?)", email);
        jdbc.update("DELETE FROM user_roles WHERE user_id IN (SELECT id FROM users WHERE email = ?)", email);
        jdbc.update("DELETE FROM users WHERE email = ?", email);
        jdbc.update("DELETE FROM audit_logs WHERE email = ?", email);
    }

    private AuthResponse signIn() { return login.login(new AuthRequest(email, PASSWORD)); }

    @Test
    void storesOnlyHashAndRotatesWithFixedFamilyExpiry() throws Exception {
        AuthResponse first = signIn();
        String raw = first.getRefreshToken();
        assertTrue(raw.matches("[A-Za-z0-9_-]{43}"));
        String expectedHash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(raw.getBytes(StandardCharsets.US_ASCII)));
        assertEquals(expectedHash, jdbc.queryForObject("SELECT token_hash FROM refresh_tokens WHERE token_hash = ?", String.class, expectedHash));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM refresh_tokens WHERE token_hash = ?", Integer.class, raw));
        assertTrue(jwt.validateToken(first.getAccessToken()));
        String sid = jdbc.queryForObject("SELECT session_id FROM refresh_tokens WHERE token_hash = ?", String.class, expectedHash);
        Long ttl = redis.getExpire("petrosbank:auth:session:" + sid, TimeUnit.SECONDS);
        assertNotNull(ttl);
        assertTrue(ttl > 604700 && ttl <= 604800);
        AuthResponse second = login.refreshAccessToken(raw);
        assertNotEquals(raw, second.getRefreshToken());
        assertNotEquals(first.getAccessToken(), second.getAccessToken());
        assertTrue(jwt.validateToken(second.getAccessToken()));
        assertEquals(1, jdbc.queryForObject("SELECT count(DISTINCT expiry_date) FROM refresh_tokens WHERE user_id IN (SELECT id FROM users WHERE email = ?)", Integer.class, email));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM refresh_tokens WHERE NOT revoked AND user_id IN (SELECT id FROM users WHERE email = ?)", Integer.class, email));
    }

    @Test
    void replayRevokesWholeFamilyIncludingAlreadyIssuedAccessTokens() {
        AuthResponse first = signIn();
        AuthResponse rotated = login.refreshAccessToken(first.getRefreshToken());
        assertThrows(InvalidRefreshTokenException.class, () -> login.refreshAccessToken(first.getRefreshToken()));
        assertFalse(jwt.validateToken(first.getAccessToken()));
        assertFalse(jwt.validateToken(rotated.getAccessToken()));
        assertThrows(InvalidRefreshTokenException.class, () -> login.refreshAccessToken(rotated.getRefreshToken()));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM refresh_tokens WHERE NOT revoked AND user_id IN (SELECT id FROM users WHERE email = ?)", Integer.class, email));
    }

    @Test
    void logoutRevokesAccessAndRefreshEvenWithoutBearerHeader() {
        AuthResponse auth = signIn();
        login.logout(auth.getRefreshToken());
        login.logout(auth.getRefreshToken());
        assertFalse(jwt.validateToken(auth.getAccessToken()));
        assertThrows(InvalidRefreshTokenException.class, () -> login.refreshAccessToken(auth.getRefreshToken()));
    }

    @Test
    void newLoginReplacesPreviousFamilyButOldReplayDoesNotRevokeNewLogin() {
        AuthResponse first = signIn();
        AuthResponse second = signIn();
        assertFalse(jwt.validateToken(first.getAccessToken()));
        assertThrows(InvalidRefreshTokenException.class, () -> login.refreshAccessToken(first.getRefreshToken()));
        assertTrue(jwt.validateToken(second.getAccessToken()));
        assertNotNull(login.refreshAccessToken(second.getRefreshToken()).getAccessToken());
    }

    @Test
    void concurrentRotationHasExactlyOneWinnerAndReplayRevokesWinner() throws Exception {
        AuthResponse first = signIn();
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<AuthResponse> request = () -> {
                start.await();
                try { return login.refreshAccessToken(first.getRefreshToken()); }
                catch (InvalidRefreshTokenException expected) { return null; }
            };
            var a = executor.submit(request);
            var b = executor.submit(request);
            start.countDown();
            AuthResponse x = a.get(20, TimeUnit.SECONDS);
            AuthResponse y = b.get(20, TimeUnit.SECONDS);
            assertTrue((x == null) != (y == null), "Exactly one refresh request must win");
            AuthResponse winner = x != null ? x : y;
            assertFalse(jwt.validateToken(winner.getAccessToken()));
            assertThrows(InvalidRefreshTokenException.class, () -> login.refreshAccessToken(winner.getRefreshToken()));
        }
    }

    @Test
    void rejectsExpiredRefreshCredential() {
        AuthResponse auth = signIn();
        jdbc.update("UPDATE refresh_tokens SET expiry_date = CURRENT_TIMESTAMP - INTERVAL '1 second' WHERE user_id IN (SELECT id FROM users WHERE email = ?)", email);
        assertThrows(InvalidRefreshTokenException.class, () -> login.refreshAccessToken(auth.getRefreshToken()));
        assertFalse(jwt.validateToken(auth.getAccessToken()));
    }
    @Test
    void invalidatesPlaintextInPostgresUpgradeFromVersion2() {
        String schema = "token_upgrade_" + UUID.randomUUID().toString().replace("-", "");
        try {
            org.flywaydb.core.Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema)
                    .target("2").baselineOnMigrate(false).cleanDisabled(true).load().migrate();
            jdbc.update("INSERT INTO " + schema + ".users (id, email) VALUES (10, 'legacy@example.invalid')");
            jdbc.update("INSERT INTO " + schema + ".refresh_tokens (created_at, expiry_date, revoked, token, user_id) "
                    + "VALUES (CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, FALSE, 'legacy-secret', 10)");
            var flyway = org.flywaydb.core.Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema)
                    .baselineOnMigrate(false).cleanDisabled(true).load();
            assertEquals(1, flyway.migrate().migrationsExecuted);
            flyway.validate();
            assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM " + schema + ".refresh_tokens", Integer.class));
            assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM " + schema + ".refresh_tokens WHERE revoked AND token_hash LIKE 'legacy-invalid-%'", Integer.class));
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM " + schema + ".refresh_tokens WHERE token_hash = 'legacy-secret'", Integer.class));
            assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM " + schema + ".roles", Integer.class));
            assertEquals(0, flyway.migrate().migrationsExecuted);
        } finally {
            // Generated schema only, on the PostgreSQL target verified by the inherited safety guard.
            jdbc.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
        }
    }
    @Test
    void unknownAndMalformedRefreshCredentialsCannotRevokeAnExistingSession() {
        AuthResponse auth = signIn();
        assertThrows(InvalidRefreshTokenException.class, () -> login.refreshAccessToken("A".repeat(43)));
        assertThrows(InvalidRefreshTokenException.class, () -> login.refreshAccessToken("invalid"));
        assertTrue(jwt.validateToken(auth.getAccessToken()));
        assertNotNull(login.refreshAccessToken(auth.getRefreshToken()).getRefreshToken());
    }
}
