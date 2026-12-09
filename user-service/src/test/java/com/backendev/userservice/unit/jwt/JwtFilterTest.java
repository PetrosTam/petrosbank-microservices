package com.backendev.userservice.unit.jwt;

import com.backendev.userservice.security.AppUserServiceDetails;
import com.backendev.userservice.security.AppUserDetails;
import static org.mockito.Mockito.mock;
import com.backendev.userservice.security.jwt.JwtFilter;
import com.backendev.userservice.security.jwt.JwtService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class JwtFilterTest {

    @Mock
    private JwtService jwtService;

    @Mock
    private AppUserServiceDetails userServiceDetails;

    @Mock
    private FilterChain filterChain;

    private JwtFilter jwtFilter;

    private MockHttpServletRequest request;
    private MockHttpServletResponse response;

    @BeforeEach
    void setUp() {
        jwtFilter = new JwtFilter(jwtService, userServiceDetails);
        request = new MockHttpServletRequest();
        response = new MockHttpServletResponse();
        // Reset before each test
        SecurityContextHolder.clearContext();
    }

    @Test
    void prometheusAccessRequiresExactGetAndDedicatedLocalPort() {
        var probe = new org.springframework.mock.web.MockHttpServletRequest("GET", "/actuator/prometheus");
        probe.setLocalPort(9091);
        org.junit.jupiter.api.Assertions.assertFalse(jwtFilter.isPrometheusRequest(probe));
        org.springframework.test.util.ReflectionTestUtils.setField(jwtFilter, "managementPort", 9091);
        org.junit.jupiter.api.Assertions.assertTrue(jwtFilter.isPrometheusRequest(probe));
        probe.setLocalPort(8081);
        org.junit.jupiter.api.Assertions.assertFalse(jwtFilter.isPrometheusRequest(probe));
        probe.setLocalPort(9091);
        probe.setMethod("POST");
        org.junit.jupiter.api.Assertions.assertFalse(jwtFilter.isPrometheusRequest(probe));
        probe.setMethod("GET");
        probe.setRequestURI("/actuator/prometheus/extra");
        org.junit.jupiter.api.Assertions.assertFalse(jwtFilter.isPrometheusRequest(probe));
        probe.setRequestURI("/actuator/prometheus");
        org.springframework.test.util.ReflectionTestUtils.setField(jwtFilter, "applicationPort", 9091);
        org.junit.jupiter.api.Assertions.assertFalse(jwtFilter.isPrometheusRequest(probe));
    }

    @Test
    void shouldBypassJwtProcessingForSwaggerPath() throws ServletException, IOException {
        request.setRequestURI("/swagger-ui/index.html");

        jwtFilter.doFilter(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
        assertNull(SecurityContextHolder.getContext().getAuthentication());
    }

    @Test
    void shouldNotAuthenticateWhenNoAuthorizationHeader() throws ServletException, IOException {
        request.setRequestURI("/api/protected");

        jwtFilter.doFilter(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
        assertNull(SecurityContextHolder.getContext().getAuthentication());
    }

    @Test
    void shouldNotAuthenticateWhenAuthorizationHeaderIsMalformed() throws ServletException, IOException {
        request.setRequestURI("/api/protected");
        request.addHeader("Authorization", "Basic abc123");

        jwtFilter.doFilter(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
        assertNull(SecurityContextHolder.getContext().getAuthentication());
    }

    @Test
    void shouldAuthenticateUserWithValidToken() throws ServletException, IOException {
        String token = "valid.jwt.token";
        String username = "user@example.com";

        request.setRequestURI("/api/protected");
        request.addHeader("Authorization", "Bearer " + token);

        AppUserDetails userDetails = mock(AppUserDetails.class);
        when(userDetails.getUsername()).thenReturn(username);
        when(userDetails.getId()).thenReturn(123L);
        when(jwtService.extractUserId(token)).thenReturn("123");

        when(jwtService.extractUsername(token)).thenReturn(username);
        when(userServiceDetails.loadUserByUsername(username)).thenReturn(userDetails);
        when(jwtService.validateToken(token)).thenReturn(true);

        jwtFilter.doFilter(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
        assertEquals(username, SecurityContextHolder.getContext().getAuthentication().getName());
    }

    @Test
    void shouldNotAuthenticateWhenBearerTokenIsEmpty() throws ServletException, IOException {
        request.setRequestURI("/api/protected");
        request.addHeader("Authorization", "Bearer ");

        jwtFilter.doFilter(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
        assertNull(SecurityContextHolder.getContext().getAuthentication());
    }

    @Test
    void shouldSkipAuthenticationIfAlreadyAuthenticated() throws ServletException, IOException {
        request.setRequestURI("/api/protected");
        request.addHeader("Authorization", "Bearer valid.jwt.token");

        Authentication existingAuth = new UsernamePasswordAuthenticationToken("user", null, List.of());
        SecurityContextHolder.getContext().setAuthentication(existingAuth);

        jwtFilter.doFilter(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
        assertEquals("user", SecurityContextHolder.getContext().getAuthentication().getName());
    }

    @Test
    void rejectsSignedSubjectWithDifferentUserId() throws Exception {
        String token = "valid.jwt.token";
        request.setRequestURI("/api/protected");
        request.addHeader("Authorization", "Bearer " + token);
        AppUserDetails principal = mock(AppUserDetails.class);
        when(principal.getId()).thenReturn(123L);
        when(jwtService.extractUsername(token)).thenReturn("user@example.com");
        when(jwtService.extractUserId(token)).thenReturn("456");
        when(userServiceDetails.loadUserByUsername("user@example.com")).thenReturn(principal);
        jwtFilter.doFilter(request, response, filterChain);
        assertNull(SecurityContextHolder.getContext().getAuthentication());
    }
}
