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
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.support.PropertySourcesPlaceholderConfigurer;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.security.SecureRandom;
import java.sql.SQLIntegrityConstraintViolationException;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class EhrRecordReadAndDuplicateTests {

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

    private EhrRecord sampleRecord(String recordId, String patientName, String phcId, String workerId) {
        EhrRecord r = new EhrRecord();
        r.setId(1L);
        r.setRecordId(recordId);
        r.setPatientName(patientName);
        r.setPatientAge(25);
        r.setPatientGender("F");
        r.setVillage("Madukkarai");
        r.setStatus("synced");
        r.setLastUpdated("2026-12-25 10:00");
        r.setDiagnosis("ANC Checkup");
        r.setTreatment("IFA supplements");
        r.setWorkerId(workerId);
        r.setType("maternal");
        r.setPhcFacility("Madukkarai PHC");
        r.setAshaName("Anjali Sharma");
        r.setPhcId(phcId);
        r.setVerificationStatus("pending");
        return r;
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
    void unauthenticatedReadRejectedWith401() throws Exception {
        MockMvc mvc = buildMockMvc();

        mvc.perform(get("/ehr-records"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(ehrRecordRepository);
    }

    @Test
    void pharmacistReadAndPutRejectedBySecurityFilterChainWith403() throws Exception {
        MockMvc mvc = buildMockMvc();
        User pharmacist = stubUser("phar_one", "PHARMACIST", "PHC_A");
        String token = jwtService.generateToken(pharmacist);

        mvc.perform(get("/ehr-records")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());

        mvc.perform(put("/ehr-records/REC-100")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"diagnosis\":\"Unauthorized\"}"))
                .andExpect(status().isForbidden());

        verifyNoInteractions(ehrRecordRepository);
    }

    @Test
    void pharmacistAndUnknownRoleReadRejectedDirectlyByController() {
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
        assertThrows(AccessDeniedException.class, controller::getAllRecords);

        User unknown = new User();
        unknown.setUsername("guest_user");
        unknown.setRole("GUEST");
        when(users.findByUsername("guest_user")).thenReturn(Optional.of(unknown));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        "guest_user", "n/a", List.of(new SimpleGrantedAuthority("ROLE_GUEST"))
                )
        );
        assertThrows(AccessDeniedException.class, controller::getAllRecords);

        verifyNoInteractions(repo);
    }

    @Test
    void adminCanReadAllRecordsWithExpectedResponseShape() throws Exception {
        MockMvc mvc = buildMockMvc();
        User admin = stubUser("admin_user", "ADMIN", null);
        EhrRecord recA = sampleRecord("REC-A", "Patient A", "PHC_A", "asha_one");
        EhrRecord recB = sampleRecord("REC-B", "Patient B", "PHC_B", "asha_two");
        when(ehrRecordRepository.findAll()).thenReturn(List.of(recA, recB));

        mvc.perform(get("/ehr-records")
                        .header("Authorization", "Bearer " + jwtService.generateToken(admin)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].recordId").value("REC-A"))
                .andExpect(jsonPath("$[0].patientName").value("Patient A"))
                .andExpect(jsonPath("$[0].patientAge").value(25))
                .andExpect(jsonPath("$[0].patientGender").value("F"))
                .andExpect(jsonPath("$[0].village").value("Madukkarai"))
                .andExpect(jsonPath("$[0].status").value("synced"))
                .andExpect(jsonPath("$[0].workerId").value("asha_one"))
                .andExpect(jsonPath("$[0].type").value("maternal"))
                .andExpect(jsonPath("$[0].phcFacility").value("Madukkarai PHC"))
                .andExpect(jsonPath("$[0].ashaName").value("Anjali Sharma"))
                .andExpect(jsonPath("$[0].phcId").value("PHC_A"))
                .andExpect(jsonPath("$[0].verificationStatus").value("pending"))
                .andExpect(jsonPath("$[1].recordId").value("REC-B"));

        verify(ehrRecordRepository).findAll();
        verify(ehrRecordRepository, never()).findByPhcId(any());
        verify(ehrRecordRepository, never()).findByWorkerId(any());
    }

    @Test
    void ashaCanReadOnlyOwnRecords() throws Exception {
        MockMvc mvc = buildMockMvc();
        User asha = stubUser("asha_one", "ASHA", "PHC_A");
        EhrRecord own = sampleRecord("REC-OWN", "Own Patient", "PHC_A", "asha_one");
        when(ehrRecordRepository.findByWorkerId("asha_one")).thenReturn(List.of(own));

        mvc.perform(get("/ehr-records")
                        .header("Authorization", "Bearer " + jwtService.generateToken(asha)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].recordId").value("REC-OWN"))
                .andExpect(jsonPath("$[0].workerId").value("asha_one"));

        verify(ehrRecordRepository).findByWorkerId("asha_one");
        verify(ehrRecordRepository, never()).findByWorkerId("asha_two");
        verify(ehrRecordRepository, never()).findAll();
        verify(ehrRecordRepository, never()).findByPhcId(any());
    }

    @Test
    void supervisorCanReadOnlyAssignedPhcRecordsAndBlankPhcReturnsEmpty() throws Exception {
        MockMvc mvc = buildMockMvc();
        User supA = stubUser("sup_a", "PHC_SUPERVISOR", "PHC_A");
        User supNull = stubUser("sup_null", "PHC_SUPERVISOR", null);
        User supBlank = stubUser("sup_blank", "PHC_SUPERVISOR", "   ");
        EhrRecord recA = sampleRecord("REC-PHCA", "PHC A Patient", "PHC_A", "asha_one");
        when(ehrRecordRepository.findByPhcId("PHC_A")).thenReturn(List.of(recA));

        mvc.perform(get("/ehr-records")
                        .header("Authorization", "Bearer " + jwtService.generateToken(supA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].recordId").value("REC-PHCA"))
                .andExpect(jsonPath("$[0].phcId").value("PHC_A"));

        mvc.perform(get("/ehr-records")
                        .header("Authorization", "Bearer " + jwtService.generateToken(supNull)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        mvc.perform(get("/ehr-records")
                        .header("Authorization", "Bearer " + jwtService.generateToken(supBlank)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        verify(ehrRecordRepository, times(1)).findByPhcId("PHC_A");
        verify(ehrRecordRepository, never()).findByPhcId("PHC_B");
        verify(ehrRecordRepository, never()).findAll();
    }

    @Test
    void duplicateCreateReturns409WithoutOverwritingOrLeakingDetails() throws Exception {
        MockMvc mvc = buildMockMvc();
        User asha = stubUser("asha_one", "ASHA", "PHC_A");
        String token = jwtService.generateToken(asha);

        EhrRecord existing = sampleRecord("REC-DUP", "Original Patient", "PHC_A", "asha_one");
        when(ehrRecordRepository.findByRecordId("REC-DUP"))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(existing));
        when(ehrRecordRepository.save(any(EhrRecord.class))).thenAnswer(inv -> inv.getArgument(0));

        mvc.perform(post("/ehr-records")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"recordId\":\"REC-DUP\",\"patientName\":\"Original Patient\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.recordId").value("REC-DUP"));

        MvcResult dupResult = mvc.perform(post("/ehr-records")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"recordId\":\"  REC-DUP  \",\"patientName\":\"Overwrite Attempt\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.message").value("An EHR record with the specified record ID already exists"))
                .andReturn();

        String body = dupResult.getResponse().getContentAsString();
        assertFalse(body.toLowerCase().contains("sql"));
        assertFalse(body.contains("ORA-"));
        assertEquals("Original Patient", existing.getPatientName());
        verify(ehrRecordRepository, times(1)).save(any(EhrRecord.class));
    }

    @Test
    void uniqueConstraintRaceOracleErrorCode1Returns409WithoutSqlLeak() throws Exception {
        MockMvc mvc = buildMockMvc();
        User asha = stubUser("asha_one", "ASHA", "PHC_A");
        when(ehrRecordRepository.findByRecordId("REC-RACE")).thenReturn(Optional.empty());
        when(ehrRecordRepository.save(any(EhrRecord.class))).thenThrow(
                new DataIntegrityViolationException(
                        "could not execute statement [ORA-00001: unique constraint (ASHA.UK_EHR_RECORD_ID) violated]",
                        new SQLIntegrityConstraintViolationException("ORA-00001: unique constraint violated", "23000", 1)
                )
        );

        MvcResult res = mvc.perform(post("/ehr-records")
                        .header("Authorization", "Bearer " + jwtService.generateToken(asha))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"recordId\":\"REC-RACE\",\"patientName\":\"Race Patient\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.message").value("An EHR record with the specified record ID already exists"))
                .andReturn();

        String body = res.getResponse().getContentAsString();
        assertFalse(body.contains("ORA-"));
        assertFalse(body.contains("UK_EHR_RECORD_ID"));
        assertFalse(body.toLowerCase().contains("sql"));
    }

    @Test
    void genericUniqueConstraintRaceDetectedByRecheckReturns409() throws Exception {
        MockMvc mvc = buildMockMvc();
        User asha = stubUser("asha_one", "ASHA", "PHC_A");
        EhrRecord winner = sampleRecord("REC-RACE2", "Winning Patient", "PHC_A", "asha_two");
        when(ehrRecordRepository.findByRecordId("REC-RACE2"))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(winner));
        when(ehrRecordRepository.save(any(EhrRecord.class)))
                .thenThrow(new DataIntegrityViolationException("duplicate key violation"));

        mvc.perform(post("/ehr-records")
                        .header("Authorization", "Bearer " + jwtService.generateToken(asha))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"recordId\":\"REC-RACE2\",\"patientName\":\"Losing Patient\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.message").value("An EHR record with the specified record ID already exists"));

        verify(ehrRecordRepository, times(2)).findByRecordId("REC-RACE2");
    }

    @Test
    void nonDuplicateConstraintFailureDoesNotReturn409OrLeakSql() throws Exception {
        MockMvc mvc = buildMockMvc();
        User asha = stubUser("asha_one", "ASHA", "PHC_A");
        when(ehrRecordRepository.findByRecordId("REC-OTHER")).thenReturn(Optional.empty());
        when(ehrRecordRepository.save(any(EhrRecord.class))).thenThrow(
                new DataIntegrityViolationException(
                        "could not execute statement [ORA-01400: cannot insert NULL]",
                        new SQLIntegrityConstraintViolationException("ORA-01400: cannot insert NULL", "23000", 1400)
                )
        );

        MvcResult res = mvc.perform(post("/ehr-records")
                        .header("Authorization", "Bearer " + jwtService.generateToken(asha))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"recordId\":\"REC-OTHER\",\"patientName\":\"Other Patient\"}"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.status").value(500))
                .andExpect(jsonPath("$.message").value("An unexpected error occurred"))
                .andReturn();

        String body = res.getResponse().getContentAsString();
        assertFalse(body.contains("ORA-"));
        assertFalse(body.toLowerCase().contains("sql"));
    }

    @Test
    void unauthorizedCallerCannotProbeExistingRecordIdAndValidationStillReturns400() throws Exception {
        MockMvc mvc = buildMockMvc();
        User supA = stubUser("sup_a", "PHC_SUPERVISOR", "PHC_A");
        User asha = stubUser("asha_one", "ASHA", "PHC_A");

        mvc.perform(post("/ehr-records")
                        .header("Authorization", "Bearer " + jwtService.generateToken(supA))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"recordId\":\"REC-EXISTING\",\"patientName\":\"Probe\",\"phcId\":\"PHC_B\"}"))
                .andExpect(status().isForbidden());

        mvc.perform(post("/ehr-records")
                        .header("Authorization", "Bearer " + jwtService.generateToken(asha))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(ehrRecordRepository);
    }
}
