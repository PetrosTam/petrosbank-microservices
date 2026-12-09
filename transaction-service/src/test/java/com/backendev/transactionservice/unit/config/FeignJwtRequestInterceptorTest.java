package com.backendev.transactionservice.unit.config;

import com.backendev.transactionservice.config.FeignJwtRequestInterceptor;
import feign.RequestTemplate;
import feign.Request;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.junit.jupiter.api.Test;
import java.security.SecureRandom;
import java.util.Base64;
import static org.junit.jupiter.api.Assertions.*;

class FeignJwtRequestInterceptorTest {
    private final String secret = Base64.getEncoder().encodeToString(new SecureRandom().generateSeed(32));
    private final FeignJwtRequestInterceptor interceptor = new FeignJwtRequestInterceptor(secret);

    @Test
    void attachesCredentialOnlyToAccountInternalOperations() {
        for (RequestTemplate request : new RequestTemplate[]{
                new RequestTemplate().method(Request.HttpMethod.PUT).uri("/api/v1/accounts/123"),
                new RequestTemplate().method(Request.HttpMethod.PUT).uri("/api/v1/accounts/123").target("http://account-service"),
                new RequestTemplate().method(Request.HttpMethod.GET).uri("/api/v1/accounts/validate-transfer").query("userId", "42")}) {
            interceptor.apply(request);
            assertTrue(request.headers().get("X-PetrosBank-Internal-Token").contains(secret));
        }
        for (RequestTemplate request : new RequestTemplate[]{
                new RequestTemplate().method(Request.HttpMethod.GET).uri("/api/v1/accounts/123"),
                new RequestTemplate().method(Request.HttpMethod.PUT).uri("/api/v1/accounts/123/status")}) {
            interceptor.apply(request);
            assertFalse(request.headers().containsKey("X-PetrosBank-Internal-Token"));
        }
    }
    @Test
    void backgroundProjectionUsesOnlyServiceCredential() {
        MockHttpServletRequest incoming = new MockHttpServletRequest();
        incoming.addHeader("Authorization", "Bearer customer-token");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(incoming));
        try {
            var request = new RequestTemplate().method(Request.HttpMethod.PUT).uri("/internal/v1/balance-projections/123");
            interceptor.apply(request);
            assertEquals(java.util.List.of(secret), java.util.List.copyOf(request.headers().get("X-PetrosBank-Internal-Token")));
            assertFalse(request.headers().containsKey("Authorization"));
        } finally { RequestContextHolder.resetRequestAttributes(); }
    }

    @Test
    void forwardsCallerJwtButNeverCopiesUntrustedInternalCredential() {
        MockHttpServletRequest incoming = new MockHttpServletRequest();
        incoming.addHeader("Authorization", "Bearer test-access-token");
        incoming.addHeader("X-PetrosBank-Internal-Token", "untrusted-caller-value");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(incoming));
        try {
            RequestTemplate request = new RequestTemplate().method(Request.HttpMethod.PUT).uri("/api/v1/accounts/123");
            interceptor.apply(request);
            assertEquals(java.util.List.of("Bearer test-access-token"), java.util.List.copyOf(request.headers().get("Authorization")));
            assertEquals(java.util.List.of(secret), java.util.List.copyOf(request.headers().get("X-PetrosBank-Internal-Token")));
        } finally {
            RequestContextHolder.resetRequestAttributes();
        }
    }
}
