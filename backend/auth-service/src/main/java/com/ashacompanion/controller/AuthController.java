package com.ashacompanion.controller;

import com.ashacompanion.dto.LoginRequest;
import com.ashacompanion.dto.LoginResponse;
import com.ashacompanion.dto.RegisterRequest;
import com.ashacompanion.dto.UserResponseDTO;
import com.ashacompanion.entity.User;
import com.ashacompanion.service.AuthService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.Map;

@RestController
@RequestMapping("/auth")
public class AuthController {

    private final AuthService authService;

    // Phase 3.23: only enable when auth-service is reachable exclusively
    // through Caddy -> api-gateway (Compose deployment). Caddy overwrites
    // X-Real-IP with the real client address, so it cannot be spoofed by
    // the client in that topology. In every other topology the header is
    // client-controlled and must be ignored; the TCP peer address is used
    // instead. X-Forwarded-For is never trusted (a chain anyone can prepend
    // to). See DEPLOYMENT.md.
    @Value("${app.security.login.trust-proxy-headers:false}")
    private boolean trustProxyHeaders;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    public static String resolveClientIp(HttpServletRequest request, boolean trustProxyHeaders) {
        if (trustProxyHeaders) {
            String realIp = request.getHeader("X-Real-IP");
            if (realIp != null) {
                String candidate = realIp.trim();
                // Single address only, conservative character set (IPv4/IPv6).
                if (!candidate.isEmpty() && candidate.length() <= 45
                        && candidate.chars().allMatch(c ->
                                (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f')
                                        || (c >= 'A' && c <= 'F') || c == '.' || c == ':')) {
                    return candidate;
                }
            }
        }
        String remoteAddr = request.getRemoteAddr();
        return remoteAddr == null || remoteAddr.isBlank() ? "unknown" : remoteAddr;
    }

    @PostMapping("/register")
    public ResponseEntity<UserResponseDTO> register(@Valid @RequestBody RegisterRequest request) {
        User savedUser = authService.register(request);
        UserResponseDTO response = new UserResponseDTO(savedUser);
        return ResponseEntity.ok(response);
    }

    @PostMapping("/login")
    public ResponseEntity<LoginResponse> login(@RequestBody LoginRequest loginRequest,
                                               HttpServletRequest request) {
        LoginResponse response = authService.login(
                loginRequest, resolveClientIp(request, trustProxyHeaders));
        return ResponseEntity.ok(response);
    }

    @GetMapping("/test/admin")
    public ResponseEntity<Map<String, String>> testAdmin() {
        Map<String, String> response = new HashMap<>();
        response.put("message", "Admin endpoint accessed successfully");
        return ResponseEntity.ok(response);
    }

    @GetMapping("/test/supervisor")
    public ResponseEntity<Map<String, String>> testSupervisor() {
        Map<String, String> response = new HashMap<>();
        response.put("message", "Supervisor endpoint accessed successfully");
        return ResponseEntity.ok(response);
    }

    @GetMapping("/test/asha")
    public ResponseEntity<Map<String, String>> testAsha() {
        Map<String, String> response = new HashMap<>();
        response.put("message", "ASHA endpoint accessed successfully");
        return ResponseEntity.ok(response);
    }

    @GetMapping("/test/pharmacist")
    public ResponseEntity<Map<String, String>> testPharmacist() {
        Map<String, String> response = new HashMap<>();
        response.put("message", "Pharmacist endpoint accessed successfully");
        return ResponseEntity.ok(response);
    }

    @PostMapping("/change-password")
    public ResponseEntity<Map<String, String>> changePassword(@RequestBody Map<String, String> request) {
        org.springframework.security.core.Authentication auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || "anonymousUser".equals(auth.getName())) {
            throw new org.springframework.security.access.AccessDeniedException("Authentication required");
        }

        String username = auth.getName();
        String newPassword = request.get("newPassword");
        String oldPassword = request.get("oldPassword");

        if (newPassword == null || newPassword.trim().length() < 12 || newPassword.length() > 72) {
            throw new IllegalArgumentException("New password must be between 12 and 72 characters long");
        }

        String freshToken = authService.changePassword(username, oldPassword, newPassword);

        Map<String, String> response = new HashMap<>();
        response.put("message", "Password updated successfully");
        // Fresh token without the mustChangePassword claim; clients must
        // replace their stored token with this one.
        response.put("token", freshToken);
        return ResponseEntity.ok(response);
    }
}