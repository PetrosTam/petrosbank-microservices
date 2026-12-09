package com.backendev.userservice.security.jwt;

import com.backendev.userservice.audit.AuditEventType;
import com.backendev.userservice.exception.TokenExpiredException;
import com.backendev.userservice.service.AuditService;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.Jwts;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.util.Date;
import java.util.Map;
import java.util.UUID;

@Component
@Slf4j
public class JwtService {

    private final AuditService auditService;
    private final AccessSessionStore sessions;

    @Value("${JWT_SECRET}")
    private String secretKey;

    @Value("${security.jwt.access-token-expiration-ms:900000}")
    private long accessTokenExpirationMs;

    public JwtService(AuditService auditService, AccessSessionStore sessions) {
        this.auditService = auditService;
        this.sessions = sessions;
    }

    @PostConstruct
    void validateConfiguration() {
        getSigningKey();
        validateLifetime();
    }

    private void validateLifetime() {
        if (accessTokenExpirationMs < 1000 || accessTokenExpirationMs > AccessTokenClaims.MAX_LIFETIME_MS) {
            throw new IllegalStateException("JWT lifetime must be between 1000 and 900000 ms");
        }
    }

    public String generateToken(
            String username,
            Map<String, Object> claims
    ) {
        validateLifetime();
        Date issuedAt = new Date();
        Date expiration = new Date(
                issuedAt.getTime() + accessTokenExpirationMs
        );

        String token = Jwts.builder()
                .claims(claims)
                .subject(username)
                .issuer(AccessTokenClaims.ISSUER)
                .audience().add(AccessTokenClaims.AUDIENCE).and()
                .claim("token_use", "access")
                .id(UUID.randomUUID().toString())
                .issuedAt(issuedAt)
                .expiration(expiration)
                .signWith(getSigningKey(), Jwts.SIG.HS256)
                .compact();
        getClaims(token);
        return token;
    }

    public String extractUsername(String token) {
        return getClaims(token).getSubject();
    }

    public String extractUserId(String token) {
        return AccessTokenClaims.userId(getClaims(token));
    }

    public String extractTokenId(String token) {
        return getClaims(token).getId();
    }

    public Date extractExpiration(String token) {
        return getClaims(token).getExpiration();
    }

    public boolean validateToken(String token) {
        try {
            Claims claims = getClaims(token);
            return sessions.isActive(claims.get("sid", String.class), AccessTokenClaims.userId(claims));
        } catch (Exception exception) {
            return false;
        }
    }

    private Claims getClaims(String token) {
        try {
            return AccessTokenClaims.parse(token, getSigningKey());
        } catch (ExpiredJwtException exception) {
            String email = exception.getClaims() != null
                    ? exception.getClaims().getSubject()
                    : "unknown";

            auditService.auditLog(
                    AuditEventType.TOKEN_EXPIRED,
                    email,
                    "Token expired"
            );

            log.warn("JWT expired for subject={}", email);

            throw new TokenExpiredException(
                    "JWT expired. Please log in again.",
                    exception
            );
        }
    }

    private SecretKey getSigningKey() {
        return AccessTokenClaims.signingKey(secretKey);
    }
}