package com.ashacompanion.service;

import com.ashacompanion.dto.LoginRequest;
import com.ashacompanion.dto.LoginResponse;
import com.ashacompanion.dto.RegisterRequest;
import com.ashacompanion.dto.UserResponseDTO;
import com.ashacompanion.entity.User;
import com.ashacompanion.exception.DuplicateUsernameException;
import com.ashacompanion.repository.UserRepository;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import com.ashacompanion.exception.ResourceNotFoundException;
import com.ashacompanion.repository.PHCRepository;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

import java.util.Optional;

@Service
public class AuthService {

    private final UserRepository userRepository;
    private final BCryptPasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final PHCRepository phcRepository;

    public AuthService(UserRepository userRepository, BCryptPasswordEncoder passwordEncoder, JwtService jwtService, PHCRepository phcRepository) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.phcRepository = phcRepository;
    }

    public User register(RegisterRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("Registration request is required");
        }

        String name = request.getName() != null ? request.getName().trim() : "";
        String username = request.getUsername() != null ? request.getUsername().trim() : "";
        String password = request.getPassword();
        String phcId = request.getPhcId() != null ? request.getPhcId().trim() : null;
        if (phcId != null && phcId.isEmpty()) {
            phcId = null;
        }
        String phone = request.getPhone() != null ? request.getPhone().trim() : null;
        if (phone != null && phone.isEmpty()) {
            phone = null;
        }

        // Phase 3.19: a PHC_SUPERVISOR may only register ASHA workers into
        // their own PHC (mirrors admin-service UserController scoping).
        // ADMIN is unrestricted. Anonymous self-registration only reaches
        // here when ALLOW_PUBLIC_REGISTRATION=true; in that deliberate demo
        // trade-off the registrant chooses the PHC but the role is still
        // forced to ASHA below.
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        boolean isSupervisor = auth != null && auth.isAuthenticated()
                && !"anonymousUser".equals(auth.getName())
                && auth.getAuthorities().stream()
                        .anyMatch(a -> "ROLE_PHC_SUPERVISOR".equals(a.getAuthority()));
        if (isSupervisor) {
            User caller = userRepository.findByUsername(auth.getName())
                    .orElseThrow(() -> new AccessDeniedException("Access denied: Supervisor account not found"));
            if (!"PHC_SUPERVISOR".equals(caller.getRole())) {
                throw new AccessDeniedException("Access denied: Supervisor account not found");
            }
            if (caller.getPhcId() == null || caller.getPhcId().isBlank()) {
                throw new AccessDeniedException("Access denied: Supervisor is not assigned to a PHC");
            }
            if (phcId != null && !phcId.equals(caller.getPhcId())) {
                throw new AccessDeniedException("Access denied: Cannot register an ASHA worker for another PHC");
            }
            phcId = caller.getPhcId();
        }

        if (name.isEmpty()) {
            throw new IllegalArgumentException("Name is required");
        }
        if (username.isEmpty()) {
            throw new IllegalArgumentException("Username is required");
        }
        if (password == null || password.trim().length() < 6) {
            throw new IllegalArgumentException("Password must be at least 6 characters long");
        }

        if (userRepository.existsByUsername(username)) {
            throw new DuplicateUsernameException("Username already exists: " + username);
        }

        // Validate PHC code if supplied
        if (phcId != null && !phcRepository.existsByCode(phcId)) {
            throw new ResourceNotFoundException("PHC not found with code: " + phcId);
        }

        // Force role to ASHA and active status on the backend (never trust client-supplied values)
        User user = new User(name, username, passwordEncoder.encode(password), "ASHA", phcId);
        user.setStatus("active");
        if (phone != null) {
            user.setPhone(phone);
        }
        return userRepository.save(user);
    }

    public LoginResponse login(LoginRequest loginRequest) {
        String identifier = loginRequest.getUsername() != null ? loginRequest.getUsername().trim() : "";
        User user = userRepository.findByUsername(identifier)
                .or(() -> userRepository.findByUsernameIgnoreCase(identifier))
                .or(() -> {
                    if (identifier.contains("@")) {
                        String prefix = identifier.substring(0, identifier.indexOf('@')).trim();
                        return userRepository.findByUsernameIgnoreCase(prefix);
                    }
                    return Optional.empty();
                })
                .orElseThrow(() -> new BadCredentialsException("Invalid username or password"));

        if (!passwordEncoder.matches(loginRequest.getPassword(), user.getPassword())) {
            throw new BadCredentialsException("Invalid username or password");
        }

        if (!"active".equalsIgnoreCase(user.getStatus())) {
            throw new AccessDeniedException("Account is inactive or suspended. Please contact your administrator.");
        }

        String token = jwtService.generateToken(user);
        UserResponseDTO userDto = new UserResponseDTO(user);
        return new LoginResponse(token, userDto);
    }

    public void changePassword(String username, String oldPassword, String newPassword) {
        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new ResourceNotFoundException("User not found with username: " + username));

        if (oldPassword == null || oldPassword.isBlank()) {
            throw new BadCredentialsException("Current password is required");
        }

        if (!passwordEncoder.matches(oldPassword, user.getPassword())) {
            throw new BadCredentialsException("Incorrect current password");
        }

        user.setPassword(passwordEncoder.encode(newPassword));
        userRepository.save(user);
    }
}