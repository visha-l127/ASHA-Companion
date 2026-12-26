package com.ashacompanion.security;

import com.ashacompanion.controller.AuthController;
import com.ashacompanion.dto.RegisterRequest;
import com.ashacompanion.entity.User;
import com.ashacompanion.exception.GlobalExceptionHandler;
import com.ashacompanion.repository.PHCRepository;
import com.ashacompanion.repository.UserRepository;
import com.ashacompanion.service.AuthService;
import com.ashacompanion.service.JwtService;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.support.PropertySourcesPlaceholderConfigurer;
import org.springframework.http.MediaType;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.security.SecureRandom;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class RegistrationSecurityTests {

    private AnnotationConfigWebApplicationContext context;
    private JwtService jwtService;
    private UserRepository userRepository;
    private PHCRepository phcRepository;

    private static String randomSecret() {
        byte[] bytes = new byte[36];
        new SecureRandom().nextBytes(bytes);
        return Base64.getEncoder().encodeToString(bytes);
    }

    @Configuration
    @EnableWebMvc
    @Import({SecurityConfig.class, AuthController.class, GlobalExceptionHandler.class})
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
            // Generous limits: throttling itself is covered by
            // AuthHardeningTests; registration tests must not trip it.
            return new LoginAttemptLimiter(1000, java.time.Duration.ofMinutes(15),
                    java.time.Clock.systemUTC());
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

    private MockMvc buildMockMvc(boolean allowPublicRegistration) {
        context = new AnnotationConfigWebApplicationContext();
        MockEnvironment env = new MockEnvironment()
                .withProperty("app.security.allow-public-registration", String.valueOf(allowPublicRegistration))
                .withProperty("cors.enabled", "false")
                .withProperty("jwt.secret", randomSecret())
                .withProperty("jwt.expiration", "3600000")
                .withProperty("internal.service.key", randomSecret());
        context.setEnvironment(env);
        context.setServletContext(new MockServletContext());
        context.register(TestWebSecurityConfig.class);
        context.refresh();

        jwtService = context.getBean(JwtService.class);
        userRepository = context.getBean(UserRepository.class);
        phcRepository = context.getBean(PHCRepository.class);

        when(userRepository.existsByUsername(any())).thenReturn(false);
        when(phcRepository.existsByCode("PHC_01")).thenReturn(true);
        when(phcRepository.existsByCode("PHC_02")).thenReturn(true);
        User supervisor = new User("Supervisor One", "sup_user", "encoded", "PHC_SUPERVISOR", "PHC_01");
        supervisor.setStatus("active");
        lenient().when(userRepository.findByUsername("sup_user")).thenReturn(java.util.Optional.of(supervisor));
        when(userRepository.save(any(User.class))).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            u.setId(42L);
            return u;
        });

        Filter springSecurityFilterChain = context.getBean("springSecurityFilterChain", Filter.class);
        return MockMvcBuilders.webAppContextSetup(context)
                .addFilters(springSecurityFilterChain)
                .build();
    }

    private String tokenFor(String username, String role) {
        User u = new User("Test User", username, "encoded", role, "PHC_01");
        u.setId(10L);
        u.setStatus("active");
        return jwtService.generateToken(u);
    }

    @AfterEach
    void tearDown() {
        org.springframework.security.core.context.SecurityContextHolder.clearContext();
        if (context != null) {
            context.close();
            context = null;
        }
    }

    @Test
    void unauthenticatedRegistrationRejectedWhenPublicRegistrationDisabled() throws Exception {
        MockMvc mvc = buildMockMvc(false);

        mvc.perform(post("/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Field Worker\",\"username\":\"fw_01\",\"password\":\"Str0ngPass!x\",\"phcId\":\"PHC_01\"}"))
                .andExpect(status().isUnauthorized());

        verify(userRepository, never()).save(any(User.class));
    }

    @Test
    void publicRegistrationWorksWhenExplicitlyEnabledAndForcesAshaRole() throws Exception {
        MockMvc mvc = buildMockMvc(true);

        mvc.perform(post("/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Field Worker\",\"username\":\"fw_02\",\"password\":\"Str0ngPass!x\",\"phcId\":\"PHC_01\",\"role\":\"ADMIN\",\"status\":\"inactive\",\"id\":999}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("ASHA"))
                .andExpect(jsonPath("$.username").value("fw_02"));

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(captor.capture());
        assertEquals("ASHA", captor.getValue().getRole());
        assertEquals("active", captor.getValue().getStatus());
        assertEquals(42L, captor.getValue().getId());
        assertNotEquals("Str0ngPass!x", captor.getValue().getPassword());
    }

    @Test
    void publicRequestCannotCreateSupervisorEvenWhenEnabled() throws Exception {
        MockMvc mvc = buildMockMvc(true);

        mvc.perform(post("/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Attempt Sup\",\"username\":\"sup_try\",\"password\":\"Str0ngPass!x\",\"role\":\"PHC_SUPERVISOR\",\"phcId\":\"PHC_01\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("ASHA"));

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(captor.capture());
        assertEquals("ASHA", captor.getValue().getRole());
    }

    @Test
    void adminCanRegisterAshaWhenPublicRegistrationDisabled() throws Exception {
        MockMvc mvc = buildMockMvc(false);
        String adminToken = tokenFor("admin_user", "ADMIN");

        mvc.perform(post("/auth/register")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"New ASHA\",\"username\":\"asha_by_admin\",\"password\":\"Str0ngPass!x\",\"phcId\":\"PHC_01\",\"role\":\"ADMIN\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("ASHA"))
                .andExpect(jsonPath("$.username").value("asha_by_admin"));

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(captor.capture());
        assertEquals("ASHA", captor.getValue().getRole());
    }

    @Test
    void supervisorCanRegisterAshaWhenPublicRegistrationDisabled() throws Exception {
        MockMvc mvc = buildMockMvc(false);
        String supToken = tokenFor("sup_user", "PHC_SUPERVISOR");

        mvc.perform(post("/auth/register")
                        .header("Authorization", "Bearer " + supToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"New ASHA\",\"username\":\"asha_by_sup\",\"password\":\"Str0ngPass!x\",\"phcId\":\"PHC_01\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("ASHA"))
                .andExpect(jsonPath("$.username").value("asha_by_sup"));
    }

    @Test
    void ashaAndPharmacistCannotRegisterWhenPublicRegistrationDisabled() throws Exception {
        MockMvc mvc = buildMockMvc(false);
        String ashaToken = tokenFor("asha_user", "ASHA");
        String pharToken = tokenFor("phar_user", "PHARMACIST");

        String payload = "{\"name\":\"Blocked User\",\"username\":\"blocked_01\",\"password\":\"Str0ngPass!x\",\"phcId\":\"PHC_01\"}";

        mvc.perform(post("/auth/register")
                        .header("Authorization", "Bearer " + ashaToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isForbidden());

        mvc.perform(post("/auth/register")
                        .header("Authorization", "Bearer " + pharToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isForbidden());

        verify(userRepository, never()).save(any(User.class));
    }

    @Test
    void invalidOrIncompleteRegistrationDataRejectedWith400() throws Exception {
        MockMvc mvc = buildMockMvc(true);

        mvc.perform(post("/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"\",\"username\":\"\",\"password\":\"123\"}"))
                .andExpect(status().isBadRequest());

        mvc.perform(post("/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());

        verify(userRepository, never()).save(any(User.class));
    }

    @Test
    void supervisorCannotRegisterAshaIntoAnotherPhc() throws Exception {
        MockMvc mvc = buildMockMvc(false);
        String supToken = tokenFor("sup_user", "PHC_SUPERVISOR");

        mvc.perform(post("/auth/register")
                        .header("Authorization", "Bearer " + supToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Cross PHC\",\"username\":\"asha_cross\",\"password\":\"Str0ngPass!x\",\"phcId\":\"PHC_02\"}"))
                .andExpect(status().isForbidden());

        verify(userRepository, never()).save(any(User.class));
    }

    @Test
    void supervisorRegistrationWithoutPhcIsForcedToOwnPhc() throws Exception {
        MockMvc mvc = buildMockMvc(false);
        String supToken = tokenFor("sup_user", "PHC_SUPERVISOR");

        mvc.perform(post("/auth/register")
                        .header("Authorization", "Bearer " + supToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Own PHC\",\"username\":\"asha_own\",\"password\":\"Str0ngPass!x\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.phcId").value("PHC_01"));

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(captor.capture());
        assertEquals("PHC_01", captor.getValue().getPhcId());
    }

    @Test
    void adminCanRegisterAshaIntoAnyPhc() throws Exception {
        MockMvc mvc = buildMockMvc(false);
        String adminToken = tokenFor("admin_user", "ADMIN");

        mvc.perform(post("/auth/register")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Any PHC\",\"username\":\"asha_any\",\"password\":\"Str0ngPass!x\",\"phcId\":\"PHC_02\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.phcId").value("PHC_02"));
    }

    @Test
    void registerDtoIgnoresClientControlledFieldsInService() {
        UserRepository repo = mock(UserRepository.class);
        PHCRepository phcs = mock(PHCRepository.class);
        BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
        AuthService service = new AuthService(repo, encoder, new JwtService(), phcs,
                new LoginAttemptLimiter(1000, java.time.Duration.ofMinutes(15),
                        java.time.Clock.systemUTC()));

        when(repo.existsByUsername("fw_dto")).thenReturn(false);
        when(repo.existsByUsernameIgnoreCase("fw_dto")).thenReturn(false);
        when(phcs.existsByCode("PHC_01")).thenReturn(true);
        when(repo.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));

        RegisterRequest req = new RegisterRequest("DTO Worker", "  fw_dto  ", "Str0ngPass!x", "PHC_01", "9999900000");
        User saved = service.register(req);

        assertEquals("fw_dto", saved.getUsername());
        assertEquals("ASHA", saved.getRole());
        assertEquals("active", saved.getStatus());
        assertEquals("9999900000", saved.getPhone());
        assertTrue(encoder.matches("Str0ngPass!x", saved.getPassword()));
        assertThrows(IllegalArgumentException.class, () -> service.register(new RegisterRequest(" ", "u", "Str0ngPass!x", null, null)));
        assertThrows(IllegalArgumentException.class, () -> service.register(new RegisterRequest("Name", "u", "short", null, null)));
    }
}
