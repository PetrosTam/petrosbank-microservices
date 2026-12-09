package com.backendev.transactionservice.unit.jwt;

import com.backendev.transactionservice.exception.JwtAuthenticationException;
import com.backendev.transactionservice.jwt.JwtAuthenticationFilter;
import com.backendev.transactionservice.jwt.JwtTokenValidator;
import com.backendev.transactionservice.jwt.PublicEndpointMatcher;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.io.PrintWriter;
import java.io.StringWriter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class JwtAuthenticationFilterTest {
    @Mock
    private JwtTokenValidator tokenValidator;

    @Mock
    private PublicEndpointMatcher publicEndpointMatcher;

    @Mock
    private HttpServletRequest request;

    @Mock
    private HttpServletResponse response;

    @Mock
    private FilterChain filterChain;

    @Mock
    private Authentication authentication;

    private JwtAuthenticationFilter filter;
    private StringWriter stringWriter;

    @BeforeEach
    void setUp(){
        filter = new JwtAuthenticationFilter(tokenValidator, publicEndpointMatcher);
        stringWriter = new StringWriter();
        SecurityContextHolder.clearContext();
    }


    @Test
    void prometheusAccessRequiresExactGetAndDedicatedLocalPort() {
        var probe = new org.springframework.mock.web.MockHttpServletRequest("GET", "/actuator/prometheus");
        probe.setLocalPort(9091);
        org.junit.jupiter.api.Assertions.assertFalse(filter.isPrometheusRequest(probe));
        org.springframework.test.util.ReflectionTestUtils.setField(filter, "managementPort", 9091);
        org.junit.jupiter.api.Assertions.assertTrue(filter.isPrometheusRequest(probe));
        probe.setLocalPort(8083);
        org.junit.jupiter.api.Assertions.assertFalse(filter.isPrometheusRequest(probe));
        probe.setLocalPort(9091);
        probe.setMethod("POST");
        org.junit.jupiter.api.Assertions.assertFalse(filter.isPrometheusRequest(probe));
        probe.setMethod("GET");
        probe.setRequestURI("/actuator/prometheus/extra");
        org.junit.jupiter.api.Assertions.assertFalse(filter.isPrometheusRequest(probe));
        probe.setRequestURI("/actuator/prometheus");
        org.springframework.test.util.ReflectionTestUtils.setField(filter, "applicationPort", 9091);
        org.junit.jupiter.api.Assertions.assertFalse(filter.isPrometheusRequest(probe));
    }

    @Test
    void shouldSkipAuthenticationForPublicEndpoints() throws Exception {
        when(request.getRequestURI()).thenReturn("/api/public");
        when(request.getMethod()).thenReturn("GET");
        when(publicEndpointMatcher.isPublicEndpoint("/api/public")).thenReturn(true);

        filter.doFilter(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
        verifyNoInteractions(tokenValidator, response);
    }

    @Test
    void shouldAuthenticateValidToken() throws Exception {
        when(request.getRequestURI()).thenReturn("/api/users");
        when(request.getMethod()).thenReturn("GET");
        when(request.getHeader("Authorization")).thenReturn("Bearer valid-token");
        when(publicEndpointMatcher.isPublicEndpoint("/api/users")).thenReturn(false);
        when(tokenValidator.validateTokenAndCreateAuthentication("valid-token")).thenReturn(authentication);

        filter.doFilter(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isEqualTo(authentication);
    }

    @Test
    void shouldRejectInvalidToken() throws Exception {
        when(request.getRequestURI()).thenReturn("/api/users");
        when(request.getMethod()).thenReturn("GET");
        when(request.getHeader("Authorization")).thenReturn("Bearer invalid");
        when(publicEndpointMatcher.isPublicEndpoint("/api/users")).thenReturn(false);
        when(tokenValidator.validateTokenAndCreateAuthentication("invalid"))
                .thenThrow(new JwtAuthenticationException("Invalid"));
        when(response.getWriter()).thenReturn(new PrintWriter(stringWriter));

        filter.doFilter(request, response, filterChain);

        verify(response).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        verify(response).setContentType("application/json");
        verify(filterChain, never()).doFilter(request, response);
    }

    @Test
    void shouldFailClosedWhenSessionStoreUnavailable() throws Exception {
        when(request.getRequestURI()).thenReturn("/api/protected");
        when(request.getMethod()).thenReturn("GET");
        when(request.getHeader("Authorization")).thenReturn("Bearer valid-token");
        when(publicEndpointMatcher.isPublicEndpoint("/api/protected")).thenReturn(false);
        when(tokenValidator.validateTokenAndCreateAuthentication("valid-token"))
                .thenThrow(new IllegalStateException("Redis unavailable"));
        when(response.getWriter()).thenReturn(new PrintWriter(stringWriter));
        filter.doFilter(request, response, filterChain);
        verify(response).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        verify(filterChain, never()).doFilter(request, response);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }
}
