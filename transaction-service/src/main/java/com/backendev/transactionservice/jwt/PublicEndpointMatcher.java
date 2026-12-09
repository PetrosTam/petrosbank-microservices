package com.backendev.transactionservice.jwt;

import org.springframework.stereotype.Component;

import java.util.Set;

@Component
public class PublicEndpointMatcher {
    private final Set<String> publicPaths = Set.of(
            "/actuator/health",
            "/swagger-ui.html",
            "/api/v1/transaction/debug-auth"
    );

    private final Set<String> publicPrefixes = Set.of(
            "/api/public",
            "/v3/api-docs",
            "/swagger-ui"
    );

    public boolean isPublicEndpoint(String path) {
        return path != null && (publicPaths.contains(path) ||
                publicPrefixes.stream().anyMatch(prefix -> path.equals(prefix) || path.startsWith(prefix + "/")));
    }
}
