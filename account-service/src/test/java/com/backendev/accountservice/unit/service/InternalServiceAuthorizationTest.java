package com.backendev.accountservice.unit.service;

import com.backendev.accountservice.exception.AccountAccessDeniedException;
import com.backendev.accountservice.service.InternalServiceAuthorization;
import org.junit.jupiter.api.Test;
import java.security.SecureRandom;
import java.util.Base64;
import static org.junit.jupiter.api.Assertions.*;

class InternalServiceAuthorizationTest {
    private static String key() {
        return Base64.getEncoder().encodeToString(new SecureRandom().generateSeed(32));
    }

    @Test
    void acceptsOnlyConfiguredCredential() {
        String secret = key();
        var authorization = new InternalServiceAuthorization(secret);
        assertDoesNotThrow(() -> authorization.requireTrustedService(secret));
        for (String invalid : new String[]{null, "", "bad", key()}) {
            assertThrows(AccountAccessDeniedException.class, () -> authorization.requireTrustedService(invalid));
        }
    }

    @Test
    void failsClosedWhenNotConfigured() {
        var authorization = new InternalServiceAuthorization("");
        assertThrows(AccountAccessDeniedException.class, () -> authorization.requireTrustedService(key()));
        assertThrows(AccountAccessDeniedException.class, () -> authorization.requireTrustedService(""));
    }

    @Test
    void rejectsMalformedConfiguredKey() {
        assertThrows(IllegalStateException.class, () -> new InternalServiceAuthorization("invalid"));
    }
}
