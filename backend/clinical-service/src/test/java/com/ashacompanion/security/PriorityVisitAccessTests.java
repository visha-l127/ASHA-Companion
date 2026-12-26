package com.ashacompanion.security;

import com.ashacompanion.controller.PriorityVisitController;
import com.ashacompanion.entity.User;
import com.ashacompanion.exception.GlobalExceptionHandler;
import com.ashacompanion.repository.PriorityVisitRepository;
import com.ashacompanion.repository.UserRepository;
import com.ashacompanion.service.JwtService;
import com.ashacompanion.service.PriorityVisitService;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Phase 3.20 (audit H1): PHARMACIST is denied /priority-visits/** at the
 * SecurityConfig matcher, consistent with the Phase 3.17 EHR decision.
 * Supervisor access is retained.
 */
class PriorityVisitAccessTests {

    private AnnotationConfigWebApplicationContext context;
    private JwtService jwtService;
    private UserRepository userRepository;
    private PriorityVisitRepository priorityVisitRepository;

    private static String randomSecret() {
        byte[] bytes = new byte[36];
        new SecureRandom().nextBytes(bytes);
        return Base64.getEncoder().encodeToString(bytes);
    }

    @Configuration
    @EnableWebMvc
    @Import({SecurityConfig.class, PriorityVisitController.class,
            PriorityVisitService.class, GlobalExceptionHandler.class})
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
        PriorityVisitRepository priorityVisitRepository() {
            return mock(PriorityVisitRepository.class);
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
        priorityVisitRepository = context.getBean(PriorityVisitRepository.class);

        Filter springSecurityFilterChain = context.getBean("springSecurityFilterChain", Filter.class);
        return MockMvcBuilders.webAppContextSetup(context)
                .addFilters(springSecurityFilterChain)
                .build();
    }

    private String tokenFor(String username, String role, String phcId) {
        User u = new User("Test User", username, "encoded", role, phcId);
        u.setId(10L);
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
    void pharmacistDeniedPriorityVisits() throws Exception {
        MockMvc mvc = buildMockMvc();
        String token = tokenFor("phar_one", "PHARMACIST", "PHC_A");

        mvc.perform(get("/priority-visits").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
        mvc.perform(get("/priority-visits/1").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
        mvc.perform(post("/priority-visits").header("Authorization", "Bearer " + token)
                        .contentType("application/json")
                        .content("{\"patientName\":\"P\",\"ashaId\":\"3\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/priority-visits/1").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    @Test
    void supervisorCanStillListPriorityVisits() throws Exception {
        MockMvc mvc = buildMockMvc();
        String token = tokenFor("sup_a", "PHC_SUPERVISOR", "PHC_A");
        when(priorityVisitRepository.findAll()).thenReturn(List.of());

        mvc.perform(get("/priority-visits").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
    }
}
