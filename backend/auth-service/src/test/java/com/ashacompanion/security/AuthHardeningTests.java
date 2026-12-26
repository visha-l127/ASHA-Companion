package com.ashacompanion.security;

import com.ashacompanion.auth.AuthServiceApplication;
import com.ashacompanion.controller.AuthController;
import com.ashacompanion.controller.UserController;
import com.ashacompanion.dto.LoginRequest;
import com.ashacompanion.dto.LoginResponse;
import com.ashacompanion.dto.RegisterRequest;
import com.ashacompanion.entity.User;
import com.ashacompanion.exception.DuplicateUsernameException;
import com.ashacompanion.exception.GlobalExceptionHandler;
import com.ashacompanion.repository.PHCRepository;
import com.ashacompanion.repository.UserRepository;
import com.ashacompanion.service.AuthService;
import com.ashacompanion.service.JwtService;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.support.PropertySourcesPlaceholderConfigurer;
import org.springframework.http.MediaType;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Phase 3.23 auth hardening: login throttling, 12-character password
 * policy, server-side mustChangePassword enforcement, and username case
 * normalization. Synthetic accounts/passwords only.
 */
class AuthHardeningTests {

    private static final String GOOD_PASSWORD = "CorrectHorse1!x";
    private static final String NEW_PASSWORD = "BrandNewPass1!x";

    private AnnotationConfigWebApplicationContext context;

    /** Test clock the tests can advance by hand (no sleeping). */
    private static final class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-12-26T00:00:00Z");

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneId.of("UTC");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private static String randomSecret() {
        byte[] bytes = new byte[36];
        new SecureRandom().nextBytes(bytes);
        return Base64.getEncoder().encodeToString(bytes);
    }

    private JwtService jwtService() {
        JwtService jwtService = new JwtService();
        ReflectionTestUtils.setField(jwtService, "secretKey", randomSecret());
        ReflectionTestUtils.setField(jwtService, "jwtExpiration", 3600000L);
        jwtService.validateSecret();
        return jwtService;
    }

    private User activeUser(BCryptPasswordEncoder encoder, String username, String role) {
        User user = new User("Test User", username, encoder.encode(GOOD_PASSWORD), role, "PHC_01");
        user.setId(5L);
        user.setStatus("active");
        return user;
    }

    private AuthService authService(UserRepository repo, BCryptPasswordEncoder encoder,
                                    JwtService jwt, LoginAttemptLimiter limiter) {
        return new AuthService(repo, encoder, jwt, mock(PHCRepository.class), limiter);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        if (context != null) {
            context.close();
            context = null;
        }
    }

    // ---------------------------------------------------------------
    // Login throttling
    // ---------------------------------------------------------------

    @Test
    void limiterLocksAfterMaxFailuresAndExpires() {
        MutableClock clock = new MutableClock();
        LoginAttemptLimiter limiter = new LoginAttemptLimiter(3, Duration.ofMinutes(15), clock);
        String key = "asha.one|203.0.113.7";

        limiter.recordFailure(key);
        limiter.recordFailure(key);
        assertFalse(limiter.isLocked(key));
        limiter.recordFailure(key);
        assertTrue(limiter.isLocked(key));

        // Failures while locked must not extend the lockout.
        clock.advance(Duration.ofMinutes(14));
        limiter.recordFailure(key);
        assertTrue(limiter.isLocked(key));
        clock.advance(Duration.ofMinutes(2));
        assertFalse(limiter.isLocked(key));

        // A different username+IP pair is unaffected, and success resets.
        limiter.recordFailure("asha.one|198.51.100.9");
        limiter.recordFailure("asha.one|198.51.100.9");
        limiter.recordSuccess("asha.one|198.51.100.9");
        limiter.recordFailure("asha.one|198.51.100.9");
        limiter.recordFailure("asha.one|198.51.100.9");
        assertFalse(limiter.isLocked("asha.one|198.51.100.9"));
    }

    @Test
    void loginLockoutIsGenericAndBlocksEvenCorrectPasswordUntilExpiry() {
        BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
        UserRepository repo = mock(UserRepository.class);
        User user = activeUser(encoder, "asha.one", "ASHA");
        when(repo.findByUsername("asha.one")).thenReturn(Optional.of(user));
        MutableClock clock = new MutableClock();
        AuthService service = authService(repo, encoder, jwtService(),
                new LoginAttemptLimiter(3, Duration.ofMinutes(15), clock));

        for (int i = 0; i < 3; i++) {
            BadCredentialsException ex = assertThrows(BadCredentialsException.class,
                    () -> service.login(new LoginRequest("Asha.One", "wrong-password-1"),
                            "203.0.113.7"));
            assertEquals("Invalid username or password", ex.getMessage());
        }
        // Locked: correct password gets the identical generic error.
        BadCredentialsException locked = assertThrows(BadCredentialsException.class,
                () -> service.login(new LoginRequest("asha.one", GOOD_PASSWORD), "203.0.113.7"));
        assertEquals("Invalid username or password", locked.getMessage());
        // Same account from another address is not locked.
        assertNotNull(service.login(new LoginRequest("asha.one", GOOD_PASSWORD),
                "198.51.100.9").getToken());
        // After the window, the original address works again.
        clock.advance(Duration.ofMinutes(16));
        assertNotNull(service.login(new LoginRequest("asha.one", GOOD_PASSWORD),
                "203.0.113.7").getToken());
    }

    @Test
    void successfulLoginResetsFailureCounter() {
        BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
        UserRepository repo = mock(UserRepository.class);
        when(repo.findByUsername("asha.one"))
                .thenReturn(Optional.of(activeUser(encoder, "asha.one", "ASHA")));
        AuthService service = authService(repo, encoder, jwtService(),
                new LoginAttemptLimiter(3, Duration.ofMinutes(15), new MutableClock()));

        for (int round = 0; round < 2; round++) {
            assertThrows(BadCredentialsException.class,
                    () -> service.login(new LoginRequest("asha.one", "wrong-password-1"), "203.0.113.7"));
            assertThrows(BadCredentialsException.class,
                    () -> service.login(new LoginRequest("asha.one", "wrong-password-1"), "203.0.113.7"));
            assertNotNull(service.login(new LoginRequest("asha.one", GOOD_PASSWORD),
                    "203.0.113.7").getToken());
        }
    }

    @Test
    void unknownUserAndMissingPasswordGetSameGenericError() {
        BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
        UserRepository repo = mock(UserRepository.class);
        when(repo.findByUsername(any())).thenReturn(Optional.empty());
        when(repo.findByUsernameIgnoreCase(any())).thenReturn(Optional.empty());
        AuthService service = authService(repo, encoder, jwtService(),
                new LoginAttemptLimiter(5, Duration.ofMinutes(15), new MutableClock()));

        BadCredentialsException unknown = assertThrows(BadCredentialsException.class,
                () -> service.login(new LoginRequest("no.such.user", GOOD_PASSWORD), "203.0.113.7"));
        BadCredentialsException missing = assertThrows(BadCredentialsException.class,
                () -> service.login(new LoginRequest("no.such.user", null), "203.0.113.7"));
        assertEquals("Invalid username or password", unknown.getMessage());
        assertEquals(unknown.getMessage(), missing.getMessage());
    }

    @Test
    void clientIpResolutionNeverTrustsForwardedForAndOnlyTrustsRealIpWhenEnabled() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("172.18.0.5");
        request.addHeader("X-Real-IP", "203.0.113.7");
        request.addHeader("X-Forwarded-For", "198.51.100.9");

        // Default: proxy headers ignored, TCP peer wins.
        assertEquals("172.18.0.5", AuthController.resolveClientIp(request, false));
        // Trusted-proxy topology: Caddy-written X-Real-IP wins, never XFF.
        assertEquals("203.0.113.7", AuthController.resolveClientIp(request, true));

        MockHttpServletRequest spoofed = new MockHttpServletRequest();
        spoofed.setRemoteAddr("172.18.0.5");
        spoofed.addHeader("X-Real-IP", "203.0.113.7, 198.51.100.9");
        assertEquals("172.18.0.5", AuthController.resolveClientIp(spoofed, true));
    }

    // ---------------------------------------------------------------
    // Username normalization + password policy on register
    // ---------------------------------------------------------------

    @Test
    void registerStoresLowercaseUsernameAndRejectsCaseVariantDuplicate() {
        BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
        UserRepository repo = mock(UserRepository.class);
        PHCRepository phcs = mock(PHCRepository.class);
        when(phcs.existsByCode("PHC_01")).thenReturn(true);
        when(repo.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));
        AuthService service = new AuthService(repo, encoder, jwtService(), phcs,
                new LoginAttemptLimiter(5, Duration.ofMinutes(15), new MutableClock()));

        User saved = service.register(
                new RegisterRequest("Field Worker", "  Asha.One  ", GOOD_PASSWORD, "PHC_01", null));
        assertEquals("asha.one", saved.getUsername());
        // Anonymous self-registration chose its own password: not flagged.
        assertFalse(saved.isMustChangePassword());

        when(repo.existsByUsernameIgnoreCase("asha.one")).thenReturn(true);
        assertThrows(DuplicateUsernameException.class, () -> service.register(
                new RegisterRequest("Copy Cat", "ASHA.ONE", GOOD_PASSWORD, "PHC_01", null)));
    }

    @Test
    void registerByAdminFlagsMustChangePassword() {
        BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
        UserRepository repo = mock(UserRepository.class);
        PHCRepository phcs = mock(PHCRepository.class);
        when(phcs.existsByCode("PHC_01")).thenReturn(true);
        when(repo.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));
        AuthService service = new AuthService(repo, encoder, jwtService(), phcs,
                new LoginAttemptLimiter(5, Duration.ofMinutes(15), new MutableClock()));

        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("admin", null,
                        List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
        User saved = service.register(
                new RegisterRequest("Field Worker", "asha.two", GOOD_PASSWORD, "PHC_01", null));
        assertTrue(saved.isMustChangePassword());
    }

    @Test
    void registerAndChangePasswordRejectPasswordsUnder12Characters() {
        BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
        UserRepository repo = mock(UserRepository.class);
        AuthService service = authService(repo, encoder, jwtService(),
                new LoginAttemptLimiter(5, Duration.ofMinutes(15), new MutableClock()));

        // 11 characters: allowed under the old policy, rejected now.
        assertThrows(IllegalArgumentException.class, () -> service.register(
                new RegisterRequest("Field Worker", "asha.three", "Short1!pass", null, null)));

        User user = activeUser(encoder, "asha.one", "ASHA");
        when(repo.findByUsername("asha.one")).thenReturn(Optional.of(user));
        assertThrows(IllegalArgumentException.class,
                () -> service.changePassword("asha.one", GOOD_PASSWORD, "Short1!pass"));
        verify(repo, never()).save(any(User.class));
    }

    @Test
    void loginStillWorksForLegacyMixedCaseStoredUsername() {
        BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
        UserRepository repo = mock(UserRepository.class);
        User legacy = activeUser(encoder, "Admin", "ADMIN");
        when(repo.findByUsername("admin")).thenReturn(Optional.empty());
        when(repo.findByUsernameIgnoreCase("ADMIN")).thenReturn(Optional.of(legacy));
        AuthService service = authService(repo, encoder, jwtService(),
                new LoginAttemptLimiter(5, Duration.ofMinutes(15), new MutableClock()));

        LoginResponse response = service.login(new LoginRequest("ADMIN", GOOD_PASSWORD),
                "203.0.113.7");
        assertNotNull(response.getToken());
        assertEquals("Admin", response.getUser().getUsername());
    }

    // ---------------------------------------------------------------
    // mustChangePassword: flagging, clearing, enforcement
    // ---------------------------------------------------------------

    @Test
    void changePasswordClearsFlagAndReturnsFreshUnflaggedToken() {
        BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
        JwtService jwt = jwtService();
        UserRepository repo = mock(UserRepository.class);
        User user = activeUser(encoder, "asha.one", "ASHA");
        user.setMustChangePassword(true);
        when(repo.findByUsername("asha.one")).thenReturn(Optional.of(user));
        AuthService service = authService(repo, encoder, jwt,
                new LoginAttemptLimiter(5, Duration.ofMinutes(15), new MutableClock()));

        assertTrue(jwt.extractMustChangePassword(jwt.generateToken(user)));
        String freshToken = service.changePassword("asha.one", GOOD_PASSWORD, NEW_PASSWORD);
        assertFalse(user.isMustChangePassword());
        assertFalse(jwt.extractMustChangePassword(freshToken));
        assertTrue(encoder.matches(NEW_PASSWORD, user.getPassword()));
    }

    @Test
    void initialAdminIsFlaggedMustChangePassword() throws Exception {
        UserRepository repo = mock(UserRepository.class);
        when(repo.existsByUsername("admin")).thenReturn(false);
        CommandLineRunner runner = new AuthServiceApplication().initDatabase(
                repo, new BCryptPasswordEncoder(), "InitialAdminPass1!x");
        runner.run();

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(repo).save(captor.capture());
        assertEquals("admin", captor.getValue().getUsername());
        assertTrue(captor.getValue().isMustChangePassword());
    }

    @Configuration
    @EnableWebMvc
    @Import({SecurityConfig.class, AuthController.class, UserController.class,
            GlobalExceptionHandler.class})
    static class TestWebSecurityConfig {

        @Bean
        static PropertySourcesPlaceholderConfigurer propertySourcesPlaceholderConfigurer() {
            return new PropertySourcesPlaceholderConfigurer();
        }

        @Bean
        UserRepository userRepository() {
            return mock(UserRepository.class);
        }

        @Bean
        PHCRepository phcRepository() {
            return mock(PHCRepository.class);
        }

        @Bean
        JwtService jwtService() {
            return new JwtService();
        }

        @Bean
        JwtAuthenticationFilter jwtAuthenticationFilter(JwtService jwtService) {
            return new JwtAuthenticationFilter(jwtService);
        }

        @Bean
        InternalServiceAuthFilter internalServiceAuthFilter() {
            return new InternalServiceAuthFilter();
        }

        @Bean
        LoginAttemptLimiter loginAttemptLimiter() {
            return new LoginAttemptLimiter(1000, Duration.ofMinutes(15), Clock.systemUTC());
        }

        @Bean
        AuthService authService(UserRepository userRepository,
                                BCryptPasswordEncoder passwordEncoder,
                                JwtService jwtService,
                                PHCRepository phcRepository,
                                LoginAttemptLimiter loginAttemptLimiter) {
            return new AuthService(userRepository, passwordEncoder, jwtService, phcRepository,
                    loginAttemptLimiter);
        }
    }

    @Test
    void flaggedUserCanOnlyReadProfileAndChangePassword() throws Exception {
        context = new AnnotationConfigWebApplicationContext();
        MockEnvironment env = new MockEnvironment()
                .withProperty("app.security.allow-public-registration", "false")
                .withProperty("cors.enabled", "false")
                .withProperty("jwt.secret", randomSecret())
                .withProperty("jwt.expiration", "3600000")
                .withProperty("internal.service.key", randomSecret());
        context.setEnvironment(env);
        context.setServletContext(new MockServletContext());
        context.register(TestWebSecurityConfig.class);
        context.refresh();

        JwtService jwt = context.getBean(JwtService.class);
        UserRepository repo = context.getBean(UserRepository.class);
        BCryptPasswordEncoder encoder = context.getBean(BCryptPasswordEncoder.class);

        User flagged = activeUser(encoder, "asha.flagged", "ASHA");
        flagged.setMustChangePassword(true);
        lenient().when(repo.findByUsername("asha.flagged")).thenReturn(Optional.of(flagged));
        lenient().when(repo.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));
        String flaggedToken = jwt.generateToken(flagged);

        Filter chain = context.getBean("springSecurityFilterChain", Filter.class);
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).addFilters(chain).build();

        // Blocked from normal API use, with the machine-readable code.
        mvc.perform(get("/auth/test/asha").header("Authorization", "Bearer " + flaggedToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PASSWORD_CHANGE_REQUIRED"));
        // Allowed: own profile.
        mvc.perform(get("/users/profile").header("Authorization", "Bearer " + flaggedToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mustChangePassword").value(true));
        // Allowed: change password, and the response carries a fresh token.
        String body = mvc.perform(post("/auth/change-password")
                        .header("Authorization", "Bearer " + flaggedToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"oldPassword\":\"" + GOOD_PASSWORD
                                + "\",\"newPassword\":\"" + NEW_PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").exists())
                .andReturn().getResponse().getContentAsString();
        String freshToken = body.replaceAll(".*\"token\"\\s*:\\s*\"([^\"]+)\".*", "$1");
        assertFalse(jwt.extractMustChangePassword(freshToken));
        // The fresh token is no longer gated.
        mvc.perform(get("/auth/test/asha").header("Authorization", "Bearer " + freshToken))
                .andExpect(status().isOk());
    }
}
