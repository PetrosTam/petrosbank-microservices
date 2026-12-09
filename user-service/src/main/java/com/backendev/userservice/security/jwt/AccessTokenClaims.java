package com.backendev.userservice.security.jwt;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** The access-token contract is identical in all three resource services. */
public final class AccessTokenClaims {
    public static final String ISSUER = "petrosbank-user-service";
    public static final String AUDIENCE = "petrosbank-api";
    public static final long MAX_LIFETIME_MS = 900_000L;
    private static final Set<String> ROLES = Set.of("ROLE_USER", "ROLE_ADMIN");

    private AccessTokenClaims() {}

    public static SecretKey signingKey(String encoded) {
        byte[] key = Base64.getDecoder().decode(encoded);
        if (key.length < 32) throw new IllegalArgumentException("JWT key must contain at least 32 bytes");
        return new SecretKeySpec(key, "HmacSHA256");
    }

    public static Claims parse(String token, SecretKey key) {
        if (token == null || token.length() > 8192) throw new JwtException("Invalid access token");
        // JJWT 0.12.6 cannot rebuild an empty signature registry.
        // Keep HS256 throughout configuration and remove every other standard algorithm.
        var signatures = Jwts.parser().verifyWith(key).sig();
        for (var algorithm : Jwts.SIG.get().values()) {
            if (!Jwts.SIG.HS256.getId().equals(algorithm.getId())) {
                signatures.remove(algorithm);
            }
        }
        Claims claims = signatures.and().build().parseSignedClaims(token).getPayload();
        if (!ISSUER.equals(claims.getIssuer()) || !Set.of(AUDIENCE).equals(claims.getAudience())
                || !"access".equals(claims.get("token_use"))
                || claims.getSubject() == null || claims.getSubject().isBlank()
                || !isUuid(claims.getId()) || !isUuid(claims.get("sid"))
                || userId(claims) == null || claims.getIssuedAt() == null || claims.getExpiration() == null) {
            throw new JwtException("Invalid access token claims");
        }
        Instant issued = claims.getIssuedAt().toInstant();
        Instant expires = claims.getExpiration().toInstant();
        if (issued.isAfter(Instant.now()) || !expires.isAfter(issued)
                || expires.isAfter(issued.plusMillis(MAX_LIFETIME_MS))) {
            throw new JwtException("Invalid access token lifetime");
        }
        if (!(claims.get("roles") instanceof List<?> roles) || roles.isEmpty()
                || roles.stream().anyMatch(role -> !(role instanceof String) || !ROLES.contains(role))) {
            throw new JwtException("Invalid access token roles");
        }
        return claims;
    }

    public static String userId(Claims claims) {
        Object value = claims.get("userId");
        if (!(value instanceof String || value instanceof Integer || value instanceof Long)) return null;
        String id = value.toString();
        try {
            long number = Long.parseLong(id);
            return number > 0 && Long.toString(number).equals(id) ? id : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static boolean isUuid(Object value) {
        if (!(value instanceof String id)) return false;
        try { return UUID.fromString(id).toString().equals(id); }
        catch (IllegalArgumentException ignored) { return false; }
    }
}
