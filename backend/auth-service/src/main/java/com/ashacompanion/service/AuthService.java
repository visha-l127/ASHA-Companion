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
import com.ashacompanion.security.LoginAttemptLimiter;

import java.util.Locale;
import java.util.Optional;

@Service
public class AuthService {

    private final UserRepository userRepository;
    private final BCryptPasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final PHCRepository phcRepository;
    private final LoginAttemptLimiter loginAttemptLimiter;
    // Compared against when the username does not exist (or the pair is
    // locked out) so those paths take about as long as a wrong password
    // and do not reveal, by timing, whether the account exists. Synthetic
    // value, not a credential.
    private final String dummyPasswordHash;

    public AuthService(UserRepository userRepository, BCryptPasswordEncoder passwordEncoder, JwtService jwtService, PHCRepository phcRepository, LoginAttemptLimiter loginAttemptLimiter) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.phcRepository = phcRepository;
        this.loginAttemptLimiter = loginAttemptLimiter;
        this.dummyPasswordHash = passwordEncoder.encode("synthetic-timing-equalizer-not-a-credential");
    }

    // Phase 3.23: usernames are case-insensitive identifiers. New accounts
    // are stored lowercase; lookups normalize the same way and still fall
    // back to a case-insensitive match so pre-existing mixed-case rows keep
    // working until they are migrated.
    static String normalizeUsername(String username) {
        return username == null ? "" : username.trim().toLowerCase(Locale.ROOT);
    }

    public User register(RegisterRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("Registration request is required");
        }

        String name = request.getName() != null ? request.getName().trim() : "";
        String username = normalizeUsername(request.getUsername());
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
        boolean isAdmin = auth != null && auth.isAuthenticated()
                && !"anonymousUser".equals(auth.getName())
                && auth.getAuthorities().stream()
                        .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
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
        if (password == null || password.trim().length() < 12 || password.length() > 72) {
            throw new IllegalArgumentException("Password must be between 12 and 72 characters long");
        }

        if (userRepository.existsByUsername(username)
                || userRepository.existsByUsernameIgnoreCase(username)) {
            throw new DuplicateUsernameException("Username already exists: " + username);
        }

        // Validate PHC code if supplied
        if (phcId != null && !phcRepository.existsByCode(phcId)) {
            throw new ResourceNotFoundException("PHC not found with code: " + phcId);
        }

        // Force role to ASHA and active status on the backend (never trust client-supplied values)
        User user = new User(name, username, passwordEncoder.encode(password), "ASHA", phcId);
        user.setStatus("active");
        // A password chosen by an admin/supervisor for someone else is a
        // temporary password and must be changed at first login. Anonymous
        // self-registration (only when explicitly enabled) chooses its own
        // password, so it is not flagged.
        user.setMustChangePassword(isAdmin || isSupervisor);
        if (phone != null) {
            user.setPhone(phone);
        }
        return userRepository.save(user);
    }

    public LoginResponse login(LoginRequest loginRequest) {
        return login(loginRequest, "unknown");
    }

    /**
     * Phase 3.23: {@code clientIp} is the address as seen by auth-service
     * (or the Caddy-set X-Real-IP when proxy headers are explicitly trusted;
     * see AuthController). Failed attempts are throttled per
     * normalized-username + client-IP pair. Every failure - unknown user,
     * wrong password, missing password, locked out - returns the identical
     * generic error so the response never reveals whether the account
     * exists or is locked.
     */
    public LoginResponse login(LoginRequest loginRequest, String clientIp) {
        String identifier = loginRequest != null && loginRequest.getUsername() != null
                ? loginRequest.getUsername().trim() : "";
        String suppliedPassword = loginRequest != null ? loginRequest.getPassword() : null;
        String throttleKey = normalizeUsername(identifier) + "|"
                + (clientIp == null || clientIp.isBlank() ? "unknown" : clientIp.trim());

        if (loginAttemptLimiter.isLocked(throttleKey)) {
            passwordEncoder.matches(suppliedPassword == null ? "" : suppliedPassword, dummyPasswordHash);
            throw new BadCredentialsException("Invalid username or password");
        }

        Optional<User> userOpt = userRepository.findByUsername(normalizeUsername(identifier))
                .or(() -> userRepository.findByUsernameIgnoreCase(identifier))
                .or(() -> {
                    if (identifier.contains("@")) {
                        String prefix = identifier.substring(0, identifier.indexOf('@')).trim();
                        return userRepository.findByUsername(normalizeUsername(prefix))
                                .or(() -> userRepository.findByUsernameIgnoreCase(prefix));
                    }
                    return Optional.empty();
                });

        if (userOpt.isEmpty()) {
            passwordEncoder.matches(suppliedPassword == null ? "" : suppliedPassword, dummyPasswordHash);
            loginAttemptLimiter.recordFailure(throttleKey);
            throw new BadCredentialsException("Invalid username or password");
        }
        User user = userOpt.get();

        if (suppliedPassword == null || suppliedPassword.isEmpty()
                || !passwordEncoder.matches(suppliedPassword, user.getPassword())) {
            loginAttemptLimiter.recordFailure(throttleKey);
            throw new BadCredentialsException("Invalid username or password");
        }

        if (!"active".equalsIgnoreCase(user.getStatus())) {
            throw new AccessDeniedException("Account is inactive or suspended. Please contact your administrator.");
        }

        loginAttemptLimiter.recordSuccess(throttleKey);
        String token = jwtService.generateToken(user);
        UserResponseDTO userDto = new UserResponseDTO(user);
        return new LoginResponse(token, userDto);
    }

    /**
     * Changes the password, clears the must-change flag, and returns a
     * fresh token. The fresh token matters: the token used to call this
     * endpoint may still carry mustChangePassword=true, which every service
     * would keep enforcing until it expired.
     */
    public String changePassword(String username, String oldPassword, String newPassword) {
        User user = userRepository.findByUsername(username)
                .or(() -> userRepository.findByUsernameIgnoreCase(username))
                .orElseThrow(() -> new ResourceNotFoundException("User not found with username: " + username));

        if (oldPassword == null || oldPassword.isBlank()) {
            throw new BadCredentialsException("Current password is required");
        }

        if (newPassword == null || newPassword.trim().length() < 12 || newPassword.length() > 72) {
            throw new IllegalArgumentException("New password must be between 12 and 72 characters long");
        }

        if (!passwordEncoder.matches(oldPassword, user.getPassword())) {
            throw new BadCredentialsException("Incorrect current password");
        }

        user.setPassword(passwordEncoder.encode(newPassword));
        user.setMustChangePassword(false);
        userRepository.save(user);
        return jwtService.generateToken(user);
    }
}