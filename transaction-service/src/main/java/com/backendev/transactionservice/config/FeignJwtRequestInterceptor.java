package com.backendev.transactionservice.config;

import feign.RequestInterceptor;
import feign.RequestTemplate;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

public class FeignJwtRequestInterceptor implements RequestInterceptor {
    private final String serviceSecret;

    public FeignJwtRequestInterceptor(String serviceSecret) {
        this.serviceSecret = serviceSecret;
        if (serviceSecret != null && !serviceSecret.isBlank()) {
            try {
                if (java.util.Base64.getDecoder().decode(serviceSecret).length != 32 || serviceSecret.length() != 44) {
                    throw new IllegalArgumentException();
                }
            } catch (IllegalArgumentException ex) {
                throw new IllegalStateException("Internal service secret must be 32 random bytes encoded in Base64");
            }
        }
    }
    @Override
    public void apply(RequestTemplate requestTemplate) {
        // This interceptor belongs only to AccountServiceClient. Never copy a caller's internal credential.
        String path = requestTemplate.path();
        if (path.startsWith("http://") || path.startsWith("https://")) {
            path = java.net.URI.create(path).getPath();
        }
        boolean projection = "PUT".equals(requestTemplate.method()) && path.matches("/internal/v1/balance-projections/[0-9]+");
        boolean internal = projection || ("PUT".equals(requestTemplate.method()) && path.matches("/api/v1/accounts/[0-9]+"))
                || ("GET".equals(requestTemplate.method()) && "/api/v1/accounts/validate-transfer".equals(path));
        if (internal && serviceSecret != null && !serviceSecret.isBlank()) {
            requestTemplate.header("X-PetrosBank-Internal-Token", serviceSecret);
        }
        // A background projection never requires or forwards a customer token.
        if (projection) return;
        RequestAttributes requestAttributes = RequestContextHolder.getRequestAttributes();

        if (requestAttributes instanceof ServletRequestAttributes attrs) {
            HttpServletRequest request = attrs.getRequest();

            // Get the Authorization header from the incoming request
            String authorizationHeader = request.getHeader("Authorization");

            if (authorizationHeader != null) {
                // Forward it to the outgoing Feign request
                requestTemplate.header("Authorization", authorizationHeader);
            }
        }
    }
}
