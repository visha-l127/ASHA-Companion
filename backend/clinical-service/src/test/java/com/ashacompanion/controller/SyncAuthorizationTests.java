package com.ashacompanion.controller;

import com.ashacompanion.dto.PatientResponseDTO;
import com.ashacompanion.dto.sync.SyncOperationRequestDTO;
import com.ashacompanion.dto.sync.SyncOperationResponseDTO;
import com.ashacompanion.entity.Patient;
import com.ashacompanion.entity.Pregnancy;
import com.ashacompanion.entity.SyncOperation;
import com.ashacompanion.entity.User;
import com.ashacompanion.repository.PatientRepository;
import com.ashacompanion.repository.PregnancyRepository;
import com.ashacompanion.repository.SyncOperationRepository;
import com.ashacompanion.repository.UserRepository;
import com.ashacompanion.service.AntenatalVisitService;
import com.ashacompanion.service.ImmunizationService;
import com.ashacompanion.service.NutritionService;
import com.ashacompanion.service.PatientService;
import com.ashacompanion.service.PregnancyService;
import com.ashacompanion.service.SyncService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.client.RestTemplate;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Phase 3.20 (audit H2): clinical Sync writes are ASHA-only (Meiyappan's
 * decision); MEDICINE_TRANSACTION remains ADMIN/PHARMACIST with pharmacist
 * PHC scoping; idempotency responses are scoped to the original caller.
 */
@ExtendWith(MockitoExtension.class)
class SyncAuthorizationTests {

    @Mock private SyncOperationRepository syncOperationRepository;
    @Mock private UserRepository userRepository;
    @Mock private PatientService patientService;
    @Mock private PregnancyService pregnancyService;
    @Mock private AntenatalVisitService antenatalVisitService;
    @Mock private ImmunizationService immunizationService;
    @Mock private NutritionService nutritionService;
    @Mock private PatientRepository patientRepository;
    @Mock private PregnancyRepository pregnancyRepository;
    @Mock private RestTemplate restTemplate;

    private SyncService syncService;
    private Patient patient; // owned by ASHA id 3, PHC_A

    private User user(long id, String username, String role, String phcId) {
        User u = new User(username + " Display", username, "encoded", role, phcId);
        u.setId(id);
        return u;
    }

    @BeforeEach
    void setUp() {
        syncService = new SyncService(syncOperationRepository, userRepository,
                patientService, pregnancyService, antenatalVisitService,
                immunizationService, nutritionService, patientRepository,
                pregnancyRepository, new ObjectMapper(), restTemplate);
        patient = new Patient();
        patient.setId(100L);
        patient.setAshaWorkerId(3L);
        patient.setPhcId("PHC_A");
        lenient().when(syncOperationRepository.findByOperationId(anyString()))
                .thenReturn(Optional.empty());
        lenient().when(syncOperationRepository.save(any(SyncOperation.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        lenient().when(restTemplate.postForObject(contains("/internal/audit-logs"), any(), eq(Void.class)))
                .thenReturn(null);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void authenticateAs(User u) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(u.getUsername(), "n/a",
                        List.of(new SimpleGrantedAuthority("ROLE_" + u.getRole()))));
        lenient().when(userRepository.findByUsername(u.getUsername())).thenReturn(Optional.of(u));
    }

    private SyncOperationRequestDTO op(String operationId, String entityType,
                                       String entityId, String operationType,
                                       Object payload) {
        SyncOperationRequestDTO req = new SyncOperationRequestDTO();
        req.setOperationId(operationId);
        req.setEntityType(entityType);
        req.setEntityId(entityId);
        req.setOperationType(operationType);
        req.setPayload(payload);
        req.setClientTimestamp(LocalDateTime.now());
        return req;
    }

    private void assertNoClinicalWrites() {
        verify(patientService, never()).createPatient(any());
        verify(patientService, never()).updatePatient(any(), any());
        verify(pregnancyService, never()).createPregnancy(any());
        verify(pregnancyService, never()).updatePregnancy(any(), any());
        verify(antenatalVisitService, never()).createVisit(any(), any());
        verify(immunizationService, never()).createImmunization(any());
        verify(nutritionService, never()).createNutritionRecord(any());
    }

    @Test
    void pharmacistClinicalSyncWritesFailWithNoWrite() {
        authenticateAs(user(9L, "phar_one", "PHARMACIST", "PHC_A"));

        SyncOperationResponseDTO r1 = syncService.processSingleOperation(
                op("op-p1", "PATIENT", "100", "UPDATE", Map.of("name", "Tampered")));
        SyncOperationResponseDTO r2 = syncService.processSingleOperation(
                op("op-p2", "PREGNANCY", "0", "CREATE", Map.of("patientId", 100)));
        SyncOperationResponseDTO r3 = syncService.processSingleOperation(
                op("op-p3", "IMMUNIZATION", "0", "CREATE", Map.of("patientId", 100)));

        assertEquals("FAILED", r1.getStatus());
        assertEquals("FAILED", r2.getStatus());
        assertEquals("FAILED", r3.getStatus());
        assertNoClinicalWrites();
        verify(patientRepository, never()).findById(any());
    }

    @Test
    void supervisorAndAdminClinicalSyncWritesFailWithNoWrite() {
        authenticateAs(user(20L, "sup_a", "PHC_SUPERVISOR", "PHC_A"));
        SyncOperationResponseDTO r1 = syncService.processSingleOperation(
                op("op-s1", "PATIENT", "100", "UPDATE", Map.of("name", "Tampered")));
        SyncOperationResponseDTO r2 = syncService.processSingleOperation(
                op("op-s2", "NUTRITION_RECORD", "0", "CREATE", Map.of("patientId", 100)));
        assertEquals("FAILED", r1.getStatus());
        assertEquals("FAILED", r2.getStatus());

        authenticateAs(user(1L, "admin_user", "ADMIN", null));
        SyncOperationResponseDTO r3 = syncService.processSingleOperation(
                op("op-a1", "ANTENATAL_VISIT", "55", "CREATE", Map.of()));
        SyncOperationResponseDTO r4 = syncService.processSingleOperation(
                op("op-a2", "PREGNANCY", "55", "UPDATE", Map.of()));
        assertEquals("FAILED", r3.getStatus());
        assertEquals("FAILED", r4.getStatus());

        assertNoClinicalWrites();
    }

    @Test
    void nonOwningAshaClinicalSyncStillFails() {
        authenticateAs(user(4L, "asha_b", "ASHA", "PHC_B"));
        when(patientRepository.findById(100L)).thenReturn(Optional.of(patient));

        SyncOperationResponseDTO res = syncService.processSingleOperation(
                op("op-b1", "PATIENT", "100", "UPDATE", Map.of("name", "Tampered")));

        assertEquals("FAILED", res.getStatus());
        verify(patientService, never()).updatePatient(any(), any());
    }

    @Test
    void owningAshaClinicalSyncStillProcessed() {
        authenticateAs(user(3L, "asha_a", "ASHA", "PHC_A"));
        when(patientRepository.findById(100L)).thenReturn(Optional.of(patient));
        PatientResponseDTO updated = new PatientResponseDTO();
        updated.setId(100L);
        when(patientService.updatePatient(eq(100L), any())).thenReturn(updated);

        SyncOperationResponseDTO res = syncService.processSingleOperation(
                op("op-own1", "PATIENT", "100", "UPDATE", Map.of("name", "Updated Name")));

        assertEquals("PROCESSED", res.getStatus());
        verify(patientService).updatePatient(eq(100L), any());
    }

    @Test
    void owningAshaPregnancyCreateStillProcessed() {
        authenticateAs(user(3L, "asha_a", "ASHA", "PHC_A"));
        when(patientRepository.findById(100L)).thenReturn(Optional.of(patient));
        com.ashacompanion.dto.PregnancyResponseDTO created =
                new com.ashacompanion.dto.PregnancyResponseDTO();
        created.setId(55L);
        when(pregnancyService.createPregnancy(any())).thenReturn(created);

        SyncOperationResponseDTO res = syncService.processSingleOperation(
                op("op-own2", "PREGNANCY", "0", "CREATE", Map.of("patientId", 100)));

        assertEquals("PROCESSED", res.getStatus());
        assertEquals("55", res.getEntityId());
    }

    @Test
    void duplicateOperationIdFromDifferentUserLeaksNothing() {
        SyncOperation prior = new SyncOperation();
        prior.setOperationId("op-dup");
        prior.setEntityType("PATIENT");
        prior.setEntityId("100");
        prior.setOperationType("UPDATE");
        prior.setStatus("PROCESSED");
        prior.setUserId(3L);
        when(syncOperationRepository.findByOperationId("op-dup")).thenReturn(Optional.of(prior));

        authenticateAs(user(4L, "asha_b", "ASHA", "PHC_B"));
        SyncOperationResponseDTO res = syncService.processSingleOperation(
                op("op-dup", "PATIENT", "999", "UPDATE", Map.of("name", "Probe")));

        assertEquals("DUPLICATE", res.getStatus());
        assertNull(res.getEntityId());
        assertNull(res.getConflictType());
        assertNoClinicalWrites();
        verify(syncOperationRepository, never()).save(any());
    }

    @Test
    void duplicateOperationIdFromSameUserReturnsPriorDetails() {
        SyncOperation prior = new SyncOperation();
        prior.setOperationId("op-dup2");
        prior.setEntityType("PATIENT");
        prior.setEntityId("100");
        prior.setOperationType("UPDATE");
        prior.setStatus("PROCESSED");
        prior.setUserId(3L);
        when(syncOperationRepository.findByOperationId("op-dup2")).thenReturn(Optional.of(prior));

        authenticateAs(user(3L, "asha_a", "ASHA", "PHC_A"));
        SyncOperationResponseDTO res = syncService.processSingleOperation(
                op("op-dup2", "PATIENT", "100", "UPDATE", Map.of("name", "Retry")));

        assertEquals("DUPLICATE", res.getStatus());
        assertEquals("100", res.getEntityId());
        assertEquals("PATIENT", res.getEntityType());
        assertNoClinicalWrites();
    }

    @Test
    void pharmacistMedicineTransactionStillWorksWithinOwnPhc() {
        authenticateAs(user(9L, "phar_one", "PHARMACIST", "PHC_A"));
        when(restTemplate.postForObject(contains("/internal/sync/receive-stock"), any(), eq(Map.class)))
                .thenReturn(Map.of("id", 777));

        SyncOperationResponseDTO res = syncService.processSingleOperation(
                op("op-med1", "MEDICINE_TRANSACTION", "0", "CREATE",
                        Map.of("medicineId", 5, "quantity", 10, "phcId", "PHC_A")));

        assertEquals("PROCESSED", res.getStatus());
        assertEquals("777", res.getEntityId());
    }

    @Test
    void pharmacistMedicineTransactionForOtherPhcFails() {
        authenticateAs(user(9L, "phar_one", "PHARMACIST", "PHC_A"));

        SyncOperationResponseDTO res = syncService.processSingleOperation(
                op("op-med2", "MEDICINE_TRANSACTION", "0", "CREATE",
                        Map.of("medicineId", 5, "quantity", 10, "phcId", "PHC_B")));

        assertEquals("FAILED", res.getStatus());
        verify(restTemplate, never()).postForObject(
                contains("/internal/sync/receive-stock"), any(), eq(Map.class));
    }

    @Test
    void ashaMedicineTransactionStillDenied() {
        authenticateAs(user(3L, "asha_a", "ASHA", "PHC_A"));

        SyncOperationResponseDTO res = syncService.processSingleOperation(
                op("op-med3", "MEDICINE_TRANSACTION", "0", "CREATE",
                        Map.of("medicineId", 5, "quantity", 10, "phcId", "PHC_A")));

        assertEquals("FAILED", res.getStatus());
        verify(restTemplate, never()).postForObject(
                contains("/internal/sync/receive-stock"), any(), eq(Map.class));
    }
}
