package com.backendev.transactionservice.jwt;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import java.time.Duration;

/** A missing or unreadable active-session marker never grants access. */
@Component
public class AccessSessionStore {
    private static final String PREFIX = "petrosbank:auth:session:";
    private final StringRedisTemplate redis;

    public AccessSessionStore(StringRedisTemplate redis) { this.redis = redis; }

    public boolean isActive(String sessionId, String userId) {
        return userId != null && userId.equals(redis.opsForValue().get(PREFIX + sessionId));
    }
}
