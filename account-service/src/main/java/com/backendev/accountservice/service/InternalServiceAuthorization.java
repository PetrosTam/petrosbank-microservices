package com.backendev.accountservice.service;

import com.backendev.accountservice.exception.AccountAccessDeniedException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.security.MessageDigest;
import java.util.Base64;

/** Separate service credential; a customer JWT alone never authorizes balance synchronization. */
@Component
public class InternalServiceAuthorization {
    public static final String HEADER = "X-PetrosBank-Internal-Token";
    private final byte[] expected;

    public InternalServiceAuthorization(@Value("${PETROSBANK_INTERNAL_SECRET:}") String secret) {
        if (secret == null || secret.isBlank()) {
            expected = null;
        } else {
            try {
                expected = Base64.getDecoder().decode(secret);
                if (expected.length != 32 || secret.length() != 44) {
                    throw new IllegalArgumentException();
                }
            } catch (IllegalArgumentException ex) {
                throw new IllegalStateException("Internal service secret must be 32 random bytes encoded in Base64");
            }
        }
    }

    public static boolean isProjectionRequest(String method, String path) {
        return "PUT".equals(method) && path != null && path.matches("/internal/v1/balance-projections/[0-9]+");
    }

    public void requireTrustedService(String provided) {
        boolean valid = false;
        if (expected != null && provided != null && provided.length() == 44) {
            try {
                byte[] candidate = Base64.getDecoder().decode(provided);
                valid = candidate.length == 32 && MessageDigest.isEqual(expected, candidate);
            } catch (IllegalArgumentException ignored) {
                // Reject malformed credentials without logging them.
            }
        }
        if (!valid) {
            throw new AccountAccessDeniedException("Trusted service credential required");
        }
    }
}
