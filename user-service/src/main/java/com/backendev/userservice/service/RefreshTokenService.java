package com.backendev.userservice.service;

import com.backendev.userservice.entity.RefreshToken;
import com.backendev.userservice.entity.Users;
import com.backendev.userservice.exception.InvalidRefreshTokenException;
import com.backendev.userservice.repository.RefreshTokenRepository;
import com.backendev.userservice.repository.UsersRepository;
import com.backendev.userservice.security.AppUserDetails;
import com.backendev.userservice.security.jwt.AccessSessionStore;
import lombok.AllArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;

@Service
@AllArgsConstructor
public class RefreshTokenService {
    private static final Duration SESSION_LIFETIME = Duration.ofDays(7);
    private static final SecureRandom RANDOM = new SecureRandom();
    private final RefreshTokenRepository refreshTokenRepository;
    private final UsersRepository usersRepository;
    private final AccessSessionStore sessions;

    public record IssuedToken(String value, String sessionId, AppUserDetails userDetails) {
        @Override public String toString() { return "IssuedToken[REDACTED]"; }
    }

    @Transactional(timeout = 15)
    public IssuedToken createRefreshToken(String email) {
        Users user = usersRepository.findByEmail(email).orElseThrow(InvalidRefreshTokenException::new);
        lockUser(user.getId());
        // Preserve the existing single active login policy; old access tokens now expire immediately too.
        for (RefreshToken old : refreshTokenRepository.findAllByUserAndRevokedFalse(user)) {
            sessions.revoke(old.getSessionId());
            old.setRevoked(true);
        }
        String sessionId = UUID.randomUUID().toString();
        Instant expiry = Instant.now().plus(SESSION_LIFETIME);
        IssuedToken issued = issue(user, sessionId, expiry);
        sessions.activate(sessionId, user.getId().toString(), Duration.between(Instant.now(), expiry));
        return issued;
    }

    @Transactional(timeout = 15, noRollbackFor = InvalidRefreshTokenException.class)
    public IssuedToken rotateRefreshToken(String raw) {
        RefreshToken old = lockAndFind(raw);
        String sessionId = old.getSessionId();
        // Reuse of a consumed token invalidates that family, not a later independent login.
        if (old.isRevoked() || !old.getExpiryDate().isAfter(Instant.now()) || sessionId == null) {
            revokeFamily(sessionId);
            throw new InvalidRefreshTokenException();
        }
        if (!sessions.isActive(sessionId, old.getUser().getId().toString())) {
            revokeFamily(sessionId);
            throw new InvalidRefreshTokenException();
        }
        old.setRevoked(true);
        return issue(old.getUser(), sessionId, old.getExpiryDate());
    }

    @Transactional(timeout = 15)
    public void revokeRefreshToken(String raw) {
        RefreshToken token = lockAndFind(raw);
        // An already consumed token may be used to log out its own family, idempotently.
        revokeFamily(token.getSessionId());
    }

    private RefreshToken lockAndFind(String raw) {
        String hash = tokenHash(raw);
        Long userId = refreshTokenRepository.findUserIdByTokenHash(hash)
                .orElseThrow(InvalidRefreshTokenException::new);
        // All login/rotation/logout operations acquire the same user-row lock first.
        lockUser(userId);
        return refreshTokenRepository.findByTokenHash(hash).orElseThrow(InvalidRefreshTokenException::new);
    }

    private void lockUser(Long id) {
        usersRepository.lockUserId(id).orElseThrow(InvalidRefreshTokenException::new);
    }

    private void revokeFamily(String sessionId) {
        if (sessionId == null) return;
        // Redis first: a partial cross-store failure may sign a customer out, never grant access.
        sessions.revoke(sessionId);
        for (RefreshToken token : refreshTokenRepository.findAllBySessionIdAndRevokedFalse(sessionId)) {
            token.setRevoked(true);
        }
    }

    private IssuedToken issue(Users user, String sessionId, Instant expiry) {
        byte[] random = new byte[32];
        RANDOM.nextBytes(random);
        String raw = Base64.getUrlEncoder().withoutPadding().encodeToString(random);
        RefreshToken stored = new RefreshToken();
        stored.setUser(user);
        stored.setSessionId(sessionId);
        stored.setTokenHash(tokenHash(raw));
        stored.setExpiryDate(expiry);
        stored.setRevoked(false);
        refreshTokenRepository.save(stored);
        return new IssuedToken(raw, sessionId, new AppUserDetails(user));
    }

    private static String tokenHash(String token) {
        if (token == null || !token.matches("[A-Za-z0-9_-]{43}")) throw new InvalidRefreshTokenException();
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }
}
