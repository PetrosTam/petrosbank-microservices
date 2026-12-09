package com.backendev.userservice.security.jwt;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.security.authentication.AuthenticationServiceException;
import java.time.Duration;

/** A missing or unreadable active-session marker never grants access. */
@Component
public class AccessSessionStore {
    private static final String PREFIX = "petrosbank:auth:session:";
    private final StringRedisTemplate redis;

    public AccessSessionStore(StringRedisTemplate redis) { this.redis = redis; }

    public boolean isActive(String sessionId, String userId) {
        try {
            return userId != null && userId.equals(redis.opsForValue().get(PREFIX + sessionId));
        } catch (RuntimeException e) {
            throw new AuthenticationServiceException("Session storage unavailable", e);
        }
    }

    public void activate(String sessionId, String userId, Duration ttl) {
        try { redis.opsForValue().set(PREFIX + sessionId, userId, ttl); }
        catch (RuntimeException e) { throw new AuthenticationServiceException("Session storage unavailable", e); }
    }

    public void revoke(String sessionId) {
        try { if (sessionId != null) redis.delete(PREFIX + sessionId); }
        catch (RuntimeException e) { throw new AuthenticationServiceException("Session storage unavailable", e); }
    }
}
