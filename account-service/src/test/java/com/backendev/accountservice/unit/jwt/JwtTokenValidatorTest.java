package com.backendev.accountservice.unit.jwt;

import com.backendev.accountservice.exception.JwtAuthenticationException;
import com.backendev.accountservice.jwt.JwtTokenValidator;
import com.backendev.accountservice.jwt.AccessSessionStore;
import java.util.UUID;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;

import javax.crypto.SecretKey;
import java.util.Base64;
import java.util.Date;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtTokenValidatorTest {

    private JwtTokenValidator validator;
    private SecretKey signingKey;
    private AccessSessionStore sessions;
    private static final String SID = UUID.randomUUID().toString();

    private static final String DEFAULT_USER_ID = "123";


    @BeforeEach
    void setUp() {
        signingKey = Jwts.SIG.HS256.key().build();
        String secretKeyString = Base64.getEncoder().encodeToString(signingKey.getEncoded());
        sessions = mock(AccessSessionStore.class);
        org.mockito.Mockito.lenient().when(sessions.isActive(SID, DEFAULT_USER_ID)).thenReturn(true);
        validator = new JwtTokenValidator(secretKeyString, sessions);
    }

    @Test
    void shouldValidateTokenWithUserIdAsString() {
        String token = createToken(List.of("ROLE_USER", "ROLE_ADMIN"));

        Authentication auth = validator.validateTokenAndCreateAuthentication(token);

        assertThat(auth.getName()).isEqualTo("123");
        assertThat(auth.getAuthorities()).hasSize(2);
        assertThat(auth.getAuthorities().stream().map(GrantedAuthority::getAuthority))
                .containsExactly("ROLE_USER", "ROLE_ADMIN");
    }

    @Test
    void shouldValidateTokenWithUserIdAsInteger() {
        String token = createTokenWithIntegerId(List.of("ROLE_USER"));

        Authentication auth = validator.validateTokenAndCreateAuthentication(token);

        assertThat(auth.getName()).isEqualTo("123");
        assertThat(auth.getAuthorities()).hasSize(1);
    }

    @Test
    void shouldRejectMissingUserIdEvenWithSubject() {
        String token = baseToken()
                .claim("roles", List.of("ROLE_USER"))
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + 300000))
                .signWith(signingKey)
                .compact();

        assertThatThrownBy(() -> validator.validateTokenAndCreateAuthentication(token))
                .isInstanceOf(JwtAuthenticationException.class);
    }

    @Test
    void shouldRejectEmptyRoles() {
        String token = createToken(List.of());

        assertThatThrownBy(() -> validator.validateTokenAndCreateAuthentication(token))
                .isInstanceOf(JwtAuthenticationException.class);
    }

    @Test
    void shouldRejectExpiredToken() {
        String token = baseToken()
                .claim("userId", "123")
                .issuedAt(new Date(System.currentTimeMillis() - 7200000)) // 2 hours ago
                .expiration(new Date(System.currentTimeMillis() - 3600000)) // 1 hour ago
                .signWith(signingKey)
                .compact();

        assertThatThrownBy(() -> validator.validateTokenAndCreateAuthentication(token))
                .isInstanceOf(JwtAuthenticationException.class)
                .hasMessageContaining("Token expired");
    }

    @Test
    void shouldRejectMalformedToken() {
        assertThatThrownBy(() -> validator.validateTokenAndCreateAuthentication("invalid.token"))
                .isInstanceOf(JwtAuthenticationException.class)
                .hasMessageContaining("Malformed token");
    }

    @Test
    void shouldRejectTokenWithoutUserId() {
        String token = baseToken()
                .claim("roles", List.of("ROLE_USER"))
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + 300000))
                .signWith(signingKey)
                .compact();

        assertThatThrownBy(() -> validator.validateTokenAndCreateAuthentication(token))
                .isInstanceOf(JwtAuthenticationException.class)
                .hasMessageContaining("Invalid access token");
    }

    @Test
    void shouldThrowExceptionForInvalidSecretKey() {
        assertThatThrownBy(() -> new JwtTokenValidator("invalid-key", sessions))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Invalid JWT secret key configuration");
    }

    private String createToken(List<String> roles) {
        return baseToken()
                .claim("userId", DEFAULT_USER_ID)
                .claim("roles", roles)
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + 300000))
                .signWith(signingKey)
                .compact();
    }

    private String createTokenWithIntegerId(List<String> roles) {
        return baseToken()
                .claim("userId", 123)
                .claim("roles", roles)
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + 300000))
                .signWith(signingKey)
                .compact();
    }
    private io.jsonwebtoken.JwtBuilder baseToken() {
        return Jwts.builder().subject("user@example.com").issuer("petrosbank-user-service")
                .audience().add("petrosbank-api").and().id(UUID.randomUUID().toString())
                .claim("sid", SID).claim("token_use", "access");
    }

    @Test
    void rejectsInactiveSession() {
        when(sessions.isActive(SID, DEFAULT_USER_ID)).thenReturn(false);
        assertThatThrownBy(() -> validator.validateTokenAndCreateAuthentication(createToken(List.of("ROLE_USER"))))
                .isInstanceOf(JwtAuthenticationException.class).hasMessageContaining("Session inactive");
    }

    @Test
    void rejectsWrongIssuer() {
        String token = baseToken().issuer("other-issuer").claim("userId", 123)
                .claim("roles", List.of("ROLE_USER")).issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + 300000)).signWith(signingKey).compact();
        assertThatThrownBy(() -> validator.validateTokenAndCreateAuthentication(token))
                .isInstanceOf(JwtAuthenticationException.class);
    }

    @Test
    void rejectsMissingExpiration() {
        String token = baseToken().claim("userId", 123).claim("roles", List.of("ROLE_USER"))
                .issuedAt(new Date()).signWith(signingKey).compact();
        assertThatThrownBy(() -> validator.validateTokenAndCreateAuthentication(token))
                .isInstanceOf(JwtAuthenticationException.class);
    }

    @Test
    void rejectsUnexpectedRole() {
        assertThatThrownBy(() -> validator.validateTokenAndCreateAuthentication(createToken(List.of("ROLE_SUPERUSER"))))
                .isInstanceOf(JwtAuthenticationException.class);
    }

    @Test
    void refusesAuthenticationWhenRedisUnavailable() {
        when(sessions.isActive(SID, DEFAULT_USER_ID)).thenThrow(new IllegalStateException("Redis unavailable"));
        assertThatThrownBy(() -> validator.validateTokenAndCreateAuthentication(createToken(List.of("ROLE_USER"))))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void rejectsWrongAudience() {
        String token = baseToken().claim("aud", List.of("another-api")).claim("userId", 123)
                .claim("roles", List.of("ROLE_USER")).issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + 300000)).signWith(signingKey).compact();
        assertThatThrownBy(() -> validator.validateTokenAndCreateAuthentication(token))
                .isInstanceOf(JwtAuthenticationException.class);
    }

    @Test
    void rejectsWrongTokenType() {
        String token = baseToken().claim("token_use", "refresh").claim("userId", 123)
                .claim("roles", List.of("ROLE_USER")).issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + 300000)).signWith(signingKey).compact();
        assertThatThrownBy(() -> validator.validateTokenAndCreateAuthentication(token))
                .isInstanceOf(JwtAuthenticationException.class);
    }
    @Test
    void rejectsWrongSignatureAlgorithm() {
        var otherAlgorithmKey = Jwts.SIG.HS384.key().build();
        var verifier = new JwtTokenValidator(Base64.getEncoder().encodeToString(otherAlgorithmKey.getEncoded()), sessions);
        String token = baseToken().claim("userId", 123).claim("roles", List.of("ROLE_USER"))
                .issuedAt(new Date()).expiration(new Date(System.currentTimeMillis() + 300000))
                .signWith(otherAlgorithmKey, Jwts.SIG.HS384).compact();
        assertThatThrownBy(() -> verifier.validateTokenAndCreateAuthentication(token))
                .isInstanceOf(JwtAuthenticationException.class);
    }

    @Test
    void rejectsMissingSessionId() {
        String token = baseToken().claim("sid", null).claim("userId", 123).claim("roles", List.of("ROLE_USER"))
                .issuedAt(new Date()).expiration(new Date(System.currentTimeMillis() + 300000))
                .signWith(signingKey).compact();
        assertThatThrownBy(() -> validator.validateTokenAndCreateAuthentication(token))
                .isInstanceOf(JwtAuthenticationException.class);
    }

    @Test
    void rejectsUnboundUserIdentity() {
        String token = baseToken().claim("userId", "999").claim("roles", List.of("ROLE_USER"))
                .issuedAt(new Date()).expiration(new Date(System.currentTimeMillis() + 300000))
                .signWith(signingKey).compact();
        assertThatThrownBy(() -> validator.validateTokenAndCreateAuthentication(token))
                .isInstanceOf(JwtAuthenticationException.class).hasMessageContaining("Session inactive");
    }

    @Test
    void rejectsFutureIssuedAt() {
        String token = baseToken().claim("userId", 123).claim("roles", List.of("ROLE_USER"))
                .issuedAt(new Date(System.currentTimeMillis() + 60000))
                .expiration(new Date(System.currentTimeMillis() + 300000)).signWith(signingKey).compact();
        assertThatThrownBy(() -> validator.validateTokenAndCreateAuthentication(token))
                .isInstanceOf(JwtAuthenticationException.class);
    }
    @Test
    void rejectsTokenSignedWithAnotherKey() {
        String token = baseToken().claim("userId", 123).claim("roles", List.of("ROLE_USER"))
                .issuedAt(new Date()).expiration(new Date(System.currentTimeMillis() + 300000))
                .signWith(Jwts.SIG.HS256.key().build(), Jwts.SIG.HS256).compact();
        assertThatThrownBy(() -> validator.validateTokenAndCreateAuthentication(token))
                .isInstanceOf(JwtAuthenticationException.class);
    }
}
