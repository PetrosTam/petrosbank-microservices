package com.backendev.transactionservice.jwt;

import com.backendev.transactionservice.exception.JwtAuthenticationException;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.MalformedJwtException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.stereotype.Component;
import javax.crypto.SecretKey;
import java.util.List;

@Component
public class JwtTokenValidator {
    private final SecretKey signingKey;
    private final AccessSessionStore sessions;

    public JwtTokenValidator(@Value("${JWT_SECRET}") String secretKey, AccessSessionStore sessions) {
        try { this.signingKey = AccessTokenClaims.signingKey(secretKey); }
        catch (RuntimeException e) { throw new IllegalStateException("Invalid JWT secret key configuration", e); }
        this.sessions = sessions;
    }

    public Authentication validateTokenAndCreateAuthentication(String token) {
        try {
            Claims claims = AccessTokenClaims.parse(token, signingKey);
            String userId = AccessTokenClaims.userId(claims);
            if (!sessions.isActive(claims.get("sid", String.class), userId)) {
                throw new JwtAuthenticationException("Session inactive");
            }
            var roles = ((List<?>) claims.get("roles")).stream()
                    .map(role -> new SimpleGrantedAuthority((String) role)).toList();
            var authentication = new UsernamePasswordAuthenticationToken(userId, null, roles);
            authentication.setDetails(claims);
            return authentication;
        } catch (ExpiredJwtException e) {
            throw new JwtAuthenticationException("Token expired", e);
        } catch (MalformedJwtException e) {
            throw new JwtAuthenticationException("Malformed token", e);
        } catch (JwtException | IllegalArgumentException e) {
            throw new JwtAuthenticationException("Invalid access token", e);
        }
    }
}
