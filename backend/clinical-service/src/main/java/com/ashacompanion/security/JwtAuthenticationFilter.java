package com.ashacompanion.security;

import com.ashacompanion.service.JwtService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Collections;
import java.util.List;

@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private final JwtService jwtService;

    public JwtAuthenticationFilter(JwtService jwtService) {
        this.jwtService = jwtService;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        
        final String authHeader = request.getHeader("Authorization");
        final String jwt;
        final String username;

        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            filterChain.doFilter(request, response);
            return;
        }

        // Internal service-to-service calls authenticate with the internal
        // key (filter runs before this one) and are not end users, so the
        // must-change-password gate below must never block them.
        org.springframework.security.core.Authentication existing =
                SecurityContextHolder.getContext().getAuthentication();
        if (existing != null && existing.getAuthorities().stream()
                .anyMatch(a -> "ROLE_INTERNAL_SERVICE".equals(a.getAuthority()))) {
            filterChain.doFilter(request, response);
            return;
        }

        jwt = authHeader.substring(7);
        try {
            username = jwtService.extractUsername(jwt);

            if (username != null && SecurityContextHolder.getContext().getAuthentication() == null) {
                if (jwtService.validateToken(jwt)) {
                    // Phase 3.23: a temporary-password account may only read
                    // its own profile and change its password until it does
                    // so. Enforced in every domain service from the JWT
                    // claim, so no service can be used to bypass it. There
                    // is no backend logout endpoint (logout is client-side
                    // token discard), so nothing else needs allowing.
                    if (jwtService.extractMustChangePassword(jwt)
                            && !isPasswordChangeAllowedPath(request)) {
                        response.setContentType("application/json");
                        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                        response.getWriter().write(
                                "{\"status\":403,\"code\":\"PASSWORD_CHANGE_REQUIRED\","
                                + "\"message\":\"Password change required\"}");
                        return;
                    }
                    String role = jwtService.extractRole(jwt);
                    if (role != null) {
                        String authorityName = role.startsWith("ROLE_") ? role : "ROLE_" + role;
                        List<SimpleGrantedAuthority> authorities = Collections.singletonList(
                                new SimpleGrantedAuthority(authorityName)
                        );
                        
                        UsernamePasswordAuthenticationToken authToken = new UsernamePasswordAuthenticationToken(
                                username,
                                null,
                                authorities
                        );
                        authToken.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
                        SecurityContextHolder.getContext().setAuthentication(authToken);
                    }
                }
            }
        } catch (Exception e) {
            // Log details if needed, but do not throw to avoid crashing filter chain
            logger.warn("JWT authentication failed: " + e.getMessage());
        }

        filterChain.doFilter(request, response);
    }

    private boolean isPasswordChangeAllowedPath(HttpServletRequest request) {
        String path = request.getRequestURI();
        String contextPath = request.getContextPath();
        if (contextPath != null && !contextPath.isEmpty() && path.startsWith(contextPath)) {
            path = path.substring(contextPath.length());
        }
        return "/auth/change-password".equals(path)
                || "/auth/login".equals(path)
                || "/users/profile".equals(path)
                || "/health".equals(path)
                || "/actuator/health".equals(path);
    }
}
