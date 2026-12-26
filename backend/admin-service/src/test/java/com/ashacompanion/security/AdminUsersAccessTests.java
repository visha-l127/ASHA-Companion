package com.ashacompanion.security;

import com.ashacompanion.controller.UserController;
import com.ashacompanion.entity.User;
import com.ashacompanion.exception.GlobalExceptionHandler;
import com.ashacompanion.repository.PHCRepository;
import com.ashacompanion.repository.UserRepository;
import com.ashacompanion.service.JwtService;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.support.PropertySourcesPlaceholderConfigurer;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockServletContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Phase 3.19: PHARMACIST must not list PHC users (phone/location exposure
 * via GET /users). Supervisor access to their own PHC list is retained,
 * consistent with the Admin/Supervisor user-management screens.
 */
class AdminUsersAccessTests {

    private AnnotationConfigWebApplicationContext context;
    private JwtService jwtService;
    private UserRepository userRepository;

    private static String randomSecret() {
        byte[] bytes = new byte[36];
        new SecureRandom().nextBytes(bytes);
        return Base64.getEncoder().encodeToString(bytes);
    }

    @Configuration
    @EnableWebMvc
    @Import({SecurityConfig.class, UserController.class, GlobalExceptionHandler.class})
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
    }

    private MockMvc buildMockMvc() {
        context = new AnnotationConfigWebApplicationContext();
        MockEnvironment env = new MockEnvironment()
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

        Filter springSecurityFilterChain = context.getBean("springSecurityFilterChain", Filter.class);
        return MockMvcBuilders.webAppContextSetup(context)
                .addFilters(springSecurityFilterChain)
                .build();
    }

    private String tokenFor(String username, String role, String phcId) {
        User u = new User("Test User", username, "encoded", role, phcId);
        u.setId(10L);
        u.setStatus("active");
        lenient().when(userRepository.findByUsername(username)).thenReturn(Optional.of(u));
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
    void pharmacistCannotListUsers() throws Exception {
        MockMvc mvc = buildMockMvc();
        String token = tokenFor("phar_one", "PHARMACIST", "PHC_A");

        mvc.perform(get("/users").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
        mvc.perform(get("/users/asha").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    // Phase 3.23: admin-created accounts store a lowercase username and are
    // flagged mustChangePassword (temporary password), and passwords under
    // 12 characters are rejected.
    @Test
    void adminCreatedSupervisorIsLowercaseAndMustChangePassword() throws Exception {
        MockMvc mvc = buildMockMvc();
        String token = tokenFor("admin_one", "ADMIN", null);
        PHCRepository phcRepository = context.getBean(PHCRepository.class);
        when(phcRepository.existsByCode("PHC_A")).thenReturn(true);
        when(userRepository.findByUsername("sup.new")).thenReturn(Optional.empty());
        when(userRepository.findByUsernameIgnoreCase("sup.new")).thenReturn(Optional.empty());
        when(userRepository.save(any(User.class))).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            u.setId(77L);
            return u;
        });

        mvc.perform(post("/users")
                        .header("Authorization", "Bearer " + token)
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"New Sup\",\"username\":\"Sup.New\","
                                + "\"password\":\"TempPassw0rd!x\",\"role\":\"PHC_SUPERVISOR\","
                                + "\"phcId\":\"PHC_A\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.username").value("sup.new"))
                .andExpect(jsonPath("$.mustChangePassword").value(true));

        org.mockito.ArgumentCaptor<User> captor = org.mockito.ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(captor.capture());
        org.junit.jupiter.api.Assertions.assertEquals("sup.new", captor.getValue().getUsername());
        org.junit.jupiter.api.Assertions.assertTrue(captor.getValue().isMustChangePassword());
    }

    @Test
    void adminCreateRejectsPasswordUnder12Characters() throws Exception {
        MockMvc mvc = buildMockMvc();
        String token = tokenFor("admin_one", "ADMIN", null);

        mvc.perform(post("/users")
                        .header("Authorization", "Bearer " + token)
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"New Sup\",\"username\":\"sup_short\","
                                + "\"password\":\"Short1!pass\",\"role\":\"PHC_SUPERVISOR\","
                                + "\"phcId\":\"PHC_A\"}"))
                .andExpect(status().isBadRequest());

        verify(userRepository, never()).save(any(User.class));
    }

    @Test
    void supervisorCanStillListOwnPhcUsers() throws Exception {
        MockMvc mvc = buildMockMvc();
        String token = tokenFor("sup_a", "PHC_SUPERVISOR", "PHC_A");
        when(userRepository.findByPhcId("PHC_A")).thenReturn(List.of());

        mvc.perform(get("/users").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
    }
}
