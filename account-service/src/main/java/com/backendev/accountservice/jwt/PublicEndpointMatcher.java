package com.backendev.accountservice.jwt;

import org.springframework.stereotype.Component;

import java.util.Set;

@Component
public class PublicEndpointMatcher {

    private final Set<String> publicPaths = Set.of(
            "/actuator/health",
            "/swagger-ui.html",
            "/api/v1/accounts/debug-auth",
            "/api/v1/accounts/ping"
    );

    private final Set<String> publicPrefixes = Set.of(
            "/api/public",
            "/v3/api-docs",
            "/swagger-ui"
    );

    public boolean isPublicEndpoint(String path) {
        if (path == null || path.isEmpty()) {
            return false;
        }
        return publicPaths.contains(path) || publicPrefixes.stream().anyMatch(prefix -> path.equals(prefix) || path.startsWith(prefix + "/"));
    }
}
