package com.ashacompanion.controller;

import com.ashacompanion.entity.EhrRecord;
import com.ashacompanion.entity.User;
import com.ashacompanion.exception.GlobalExceptionHandler;
import com.ashacompanion.repository.EhrRecordRepository;
import com.ashacompanion.repository.UserRepository;
import com.ashacompanion.security.InternalServiceAuthFilter;
import com.ashacompanion.security.JwtAuthenticationFilter;
import com.ashacompanion.security.SecurityConfig;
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
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class EhrRecordCreateSecurityTests {

    private AnnotationConfigWebApplicationContext context;
    private JwtService jwtService;
    private EhrRecordRepository ehrRecordRepository;
    private UserRepository userRepository;

    private static String randomSecret() {
        byte[] bytes = new byte[36];
        new SecureRandom().nextBytes(bytes);
        return Base64.getEncoder().encodeToString(bytes);
    }

    @Configuration
    @EnableWebMvc
    @Import({SecurityConfig.class, EhrRecordController.class, GlobalExceptionHandler.class})
    static class TestWebSecurityConfig {

        @Bean
        static PropertySourcesPlaceholderConfigurer propertySourcesPlaceholderConfigurer() {
            return new PropertySourcesPlaceholderConfigurer();
        }

        @Bean
        EhrRecordRepository ehrRecordRepository() {
            return mock(EhrRecordRepository.class);
        }

        @Bean
        UserRepository userRepository() {
            return mock(UserRepository.class);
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
                .withProperty("app.seed.mock-data", "false")
                .withProperty("jwt.secret", randomSecret())
                .withProperty("jwt.expiration", "3600000")
                .withProperty("internal.service.key", randomSecret());
        context.setEnvironment(env);
        context.setServletContext(new MockServletContext());
        context.register(TestWebSecurityConfig.class);
        context.refresh();

        jwtService = context.getBean(JwtService.class);
        ehrRecordRepository = context.getBean(EhrRecordRepository.class);
        userRepository = context.getBean(UserRepository.class);

        lenient().when(ehrRecordRepository.save(any(EhrRecord.class))).thenAnswer(inv -> inv.getArgument(0));

        Filter springSecurityFilterChain = context.getBean("springSecurityFilterChain", Filter.class);
        return MockMvcBuilders.webAppContextSetup(context)
                .addFilters(springSecurityFilterChain)
                .build();
    }

    private User stubUser(String username, String role, String phcId) {
        User u = new User();
        u.setId(10L);
        u.setUsername(username);
        u.setRole(role);
        u.setPhcId(phcId);
        when(userRepository.findByUsername(username)).thenReturn(Optional.of(u));
        return u;
    }

    private String tokenFor(User u) {
        return jwtService.generateToken(u);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        if (context != null) {
            context.close();
            context = null;
        }
    }

    @Test
    void unauthenticatedCreateRejectedWith401() throws Exception {
        MockMvc mvc = buildMockMvc();

        mvc.perform(post("/ehr-records")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"recordId\":\"REC-200\",\"patientName\":\"Sample Patient\"}"))
                .andExpect(status().isUnauthorized());

        verify(ehrRecordRepository, never()).save(any(EhrRecord.class));
    }

    @Test
    void pharmacistRejectedBySecurityFilterChainWith403() throws Exception {
        MockMvc mvc = buildMockMvc();
        User pharmacist = stubUser("phar_one", "PHARMACIST", "PHC_A");

        mvc.perform(post("/ehr-records")
                        .header("Authorization", "Bearer " + tokenFor(pharmacist))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"recordId\":\"REC-201\",\"patientName\":\"Sample Patient\"}"))
                .andExpect(status().isForbidden());

        verify(ehrRecordRepository, never()).save(any(EhrRecord.class));
    }

    @Test
    void pharmacistAndUnknownRoleRejectedDirectlyByController() {
        EhrRecordRepository repo = mock(EhrRecordRepository.class);
        UserRepository users = mock(UserRepository.class);
        EhrRecordController controller = new EhrRecordController(repo, users);

        User pharmacist = new User();
        pharmacist.setUsername("phar_direct");
        pharmacist.setRole("PHARMACIST");
        pharmacist.setPhcId("PHC_A");
        when(users.findByUsername("phar_direct")).thenReturn(Optional.of(pharmacist));

        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        "phar_direct", "n/a", List.of(new SimpleGrantedAuthority("ROLE_PHARMACIST"))
                )
        );

        com.ashacompanion.dto.EhrRecordCreateRequestDTO req = new com.ashacompanion.dto.EhrRecordCreateRequestDTO();
        req.setRecordId("REC-202");
        req.setPatientName("Sample Patient");

        assertThrows(AccessDeniedException.class, () -> controller.createRecord(req));

        User unknown = new User();
        unknown.setUsername("guest_user");
        unknown.setRole("GUEST");
        when(users.findByUsername("guest_user")).thenReturn(Optional.of(unknown));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        "guest_user", "n/a", List.of(new SimpleGrantedAuthority("ROLE_GUEST"))
                )
        );

        assertThrows(AccessDeniedException.class, () -> controller.createRecord(req));
        verify(repo, never()).save(any(EhrRecord.class));
    }

    @Test
    void ashaCanCreateRecordAndClientVerificationFieldsAreIgnored() throws Exception {
        MockMvc mvc = buildMockMvc();
        User asha = stubUser("asha_one", "ASHA", "PHC_A");

        String payload = """
                {
                  "id": 999,
                  "recordId": "REC-300",
                  "patientName": "Sample Mother",
                  "patientAge": 26,
                  "patientGender": "F",
                  "village": "Madukkarai",
                  "status": "pending",
                  "lastUpdated": "2026-12-25 14:30",
                  "diagnosis": "ANC 2nd Trimester",
                  "treatment": "Iron and Folic Acid",
                  "type": "maternal",
                  "phcFacility": "Madukkarai PHC",
                  "ashaName": "Anjali Sharma",
                  "verificationStatus": "verified",
                  "verifiedBy": "Fake Verifier",
                  "verifiedAt": "2026-12-25 15:00",
                  "correctionNote": "Injected note"
                }
                """;

        mvc.perform(post("/ehr-records")
                        .header("Authorization", "Bearer " + tokenFor(asha))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.recordId").value("REC-300"))
                .andExpect(jsonPath("$.patientName").value("Sample Mother"))
                .andExpect(jsonPath("$.patientAge").value(26))
                .andExpect(jsonPath("$.patientGender").value("F"))
                .andExpect(jsonPath("$.village").value("Madukkarai"))
                .andExpect(jsonPath("$.status").value("pending"))
                .andExpect(jsonPath("$.lastUpdated").value("2026-12-25 14:30"))
                .andExpect(jsonPath("$.diagnosis").value("ANC 2nd Trimester"))
                .andExpect(jsonPath("$.treatment").value("Iron and Folic Acid"))
                .andExpect(jsonPath("$.type").value("maternal"))
                .andExpect(jsonPath("$.phcFacility").value("Madukkarai PHC"))
                .andExpect(jsonPath("$.ashaName").value("Anjali Sharma"))
                .andExpect(jsonPath("$.workerId").value("asha_one"))
                .andExpect(jsonPath("$.phcId").value("PHC_A"))
                .andExpect(jsonPath("$.verificationStatus").value("pending"))
                .andExpect(jsonPath("$.verifiedBy").doesNotExist())
                .andExpect(jsonPath("$.verifiedAt").doesNotExist())
                .andExpect(jsonPath("$.correctionNote").doesNotExist());

        ArgumentCaptor<EhrRecord> captor = ArgumentCaptor.forClass(EhrRecord.class);
        verify(ehrRecordRepository).save(captor.capture());
        EhrRecord saved = captor.getValue();
        assertNull(saved.getId());
        assertEquals("pending", saved.getVerificationStatus());
        assertNull(saved.getVerifiedBy());
        assertNull(saved.getVerifiedAt());
        assertNull(saved.getCorrectionNote());
        assertEquals("asha_one", saved.getWorkerId());
        assertEquals("PHC_A", saved.getPhcId());
    }

    @Test
    void ashaCannotSpoofAnotherWorkerOrPhc() throws Exception {
        MockMvc mvc = buildMockMvc();
        User asha = stubUser("asha_one", "ASHA", "PHC_A");
        String token = tokenFor(asha);

        mvc.perform(post("/ehr-records")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"recordId\":\"REC-301\",\"patientName\":\"Sample Patient\",\"workerId\":\"asha_two\"}"))
                .andExpect(status().isForbidden());

        mvc.perform(post("/ehr-records")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"recordId\":\"REC-302\",\"patientName\":\"Sample Patient\",\"phcId\":\"PHC_B\"}"))
                .andExpect(status().isForbidden());

        verify(ehrRecordRepository, never()).save(any(EhrRecord.class));
    }

    @Test
    void supervisorCanCreateRecordInOwnPhcWithPendingVerificationDefaults() throws Exception {
        MockMvc mvc = buildMockMvc();
        User supervisor = stubUser("sup_a", "PHC_SUPERVISOR", "PHC_A");
        stubUser("asha_assigned", "ASHA", "PHC_A");

        String payload = """
                {
                  "recordId": "REC-400",
                  "patientName": "Child Sample",
                  "workerId": "asha_assigned",
                  "verificationStatus": "verified",
                  "verifiedBy": "Dr. Spoof"
                }
                """;

        mvc.perform(post("/ehr-records")
                        .header("Authorization", "Bearer " + tokenFor(supervisor))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.recordId").value("REC-400"))
                .andExpect(jsonPath("$.status").value("synced"))
                .andExpect(jsonPath("$.workerId").value("asha_assigned"))
                .andExpect(jsonPath("$.phcId").value("PHC_A"))
                .andExpect(jsonPath("$.verificationStatus").value("pending"))
                .andExpect(jsonPath("$.verifiedBy").doesNotExist());
    }

    @Test
    void supervisorCannotCreateRecordForAnotherPhcOrWithoutAssignedPhc() throws Exception {
        MockMvc mvc = buildMockMvc();
        User supervisorA = stubUser("sup_a", "PHC_SUPERVISOR", "PHC_A");
        User supervisorNone = stubUser("sup_none", "PHC_SUPERVISOR", null);

        mvc.perform(post("/ehr-records")
                        .header("Authorization", "Bearer " + tokenFor(supervisorA))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"recordId\":\"REC-401\",\"patientName\":\"Sample Patient\",\"phcId\":\"PHC_B\"}"))
                .andExpect(status().isForbidden());

        mvc.perform(post("/ehr-records")
                        .header("Authorization", "Bearer " + tokenFor(supervisorNone))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"recordId\":\"REC-402\",\"patientName\":\"Sample Patient\"}"))
                .andExpect(status().isForbidden());

        verify(ehrRecordRepository, never()).save(any(EhrRecord.class));
    }

    @Test
    void adminCanCreateRecordWithExplicitPhcAndWorkerButNotVerificationFields() throws Exception {
        MockMvc mvc = buildMockMvc();
        User admin = stubUser("admin_user", "ADMIN", null);
        stubUser("asha_b", "ASHA", "PHC_B");

        String payload = """
                {
                  "recordId": "REC-500",
                  "patientName": "Adult Screening",
                  "phcId": "PHC_B",
                  "workerId": "asha_b",
                  "verificationStatus": "verified",
                  "verifiedBy": "Admin User",
                  "verifiedAt": "2026-12-25 12:00",
                  "correctionNote": "Self-verified"
                }
                """;

        mvc.perform(post("/ehr-records")
                        .header("Authorization", "Bearer " + tokenFor(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.recordId").value("REC-500"))
                .andExpect(jsonPath("$.phcId").value("PHC_B"))
                .andExpect(jsonPath("$.workerId").value("asha_b"))
                .andExpect(jsonPath("$.status").value("synced"))
                .andExpect(jsonPath("$.verificationStatus").value("pending"))
                .andExpect(jsonPath("$.verifiedBy").doesNotExist())
                .andExpect(jsonPath("$.verifiedAt").doesNotExist())
                .andExpect(jsonPath("$.correctionNote").doesNotExist());
    }

    @Test
    void invalidOrIncompleteCreatePayloadsRejectedWith400() throws Exception {
        MockMvc mvc = buildMockMvc();
        User asha = stubUser("asha_one", "ASHA", "PHC_A");
        String token = tokenFor(asha);

        mvc.perform(post("/ehr-records")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());

        mvc.perform(post("/ehr-records")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"recordId\":\"  \",\"patientName\":\"Valid Name\"}"))
                .andExpect(status().isBadRequest());

        mvc.perform(post("/ehr-records")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"recordId\":\"REC-600\",\"patientName\":\"\"}"))
                .andExpect(status().isBadRequest());

        String overLongRecordId = "R".repeat(51);
        mvc.perform(post("/ehr-records")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"recordId\":\"" + overLongRecordId + "\",\"patientName\":\"Valid Name\"}"))
                .andExpect(status().isBadRequest());

        mvc.perform(post("/ehr-records")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"recordId\":\"REC-601\",\"patientName\":\"Valid Name\",\"patientAge\":-1}"))
                .andExpect(status().isBadRequest());

        verify(ehrRecordRepository, never()).save(any(EhrRecord.class));
    }

    @Test
    void supervisorWorkerIdMustBeRealAshaInOwnPhc() throws Exception {
        MockMvc mvc = buildMockMvc();
        User supervisor = stubUser("sup_a", "PHC_SUPERVISOR", "PHC_A");
        stubUser("phar_a", "PHARMACIST", "PHC_A");
        stubUser("asha_other_phc", "ASHA", "PHC_B");
        String token = tokenFor(supervisor);

        // Nonexistent worker
        mvc.perform(post("/ehr-records")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"recordId\":\"REC-700\",\"patientName\":\"Sample\",\"workerId\":\"ghost\"}"))
                .andExpect(status().isBadRequest());
        // Worker exists but is not an ASHA
        mvc.perform(post("/ehr-records")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"recordId\":\"REC-701\",\"patientName\":\"Sample\",\"workerId\":\"phar_a\"}"))
                .andExpect(status().isBadRequest());
        // ASHA in another PHC
        mvc.perform(post("/ehr-records")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"recordId\":\"REC-702\",\"patientName\":\"Sample\",\"workerId\":\"asha_other_phc\"}"))
                .andExpect(status().isBadRequest());
        // Omitted workerId (previously silently assigned to the supervisor)
        mvc.perform(post("/ehr-records")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"recordId\":\"REC-703\",\"patientName\":\"Sample\"}"))
                .andExpect(status().isBadRequest());

        verify(ehrRecordRepository, never()).save(any(EhrRecord.class));
    }

    @Test
    void ashaWithoutAssignedPhcCannotCreateRecord() throws Exception {
        MockMvc mvc = buildMockMvc();
        User asha = stubUser("asha_nophc", "ASHA", null);

        mvc.perform(post("/ehr-records")
                        .header("Authorization", "Bearer " + tokenFor(asha))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"recordId\":\"REC-704\",\"patientName\":\"Sample\"}"))
                .andExpect(status().isForbidden());

        verify(ehrRecordRepository, never()).save(any(EhrRecord.class));
    }
}
