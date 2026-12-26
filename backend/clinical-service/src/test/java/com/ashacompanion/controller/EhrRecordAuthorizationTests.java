package com.ashacompanion.controller;

import com.ashacompanion.dto.EhrRecordUpdateRequestDTO;
import com.ashacompanion.entity.EhrRecord;
import com.ashacompanion.entity.User;
import com.ashacompanion.repository.EhrRecordRepository;
import com.ashacompanion.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.ResponseEntity;
import com.ashacompanion.exception.ResourceNotFoundException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class EhrRecordAuthorizationTests {

    @Mock
    private EhrRecordRepository ehrRecordRepository;

    @Mock
    private UserRepository userRepository;

    @InjectMocks
    private EhrRecordController controller;

    private EhrRecord existingRecord;

    @BeforeEach
    void setUp() {
        existingRecord = new EhrRecord();
        existingRecord.setId(1L);
        existingRecord.setRecordId("REC-100");
        existingRecord.setPatientName("Sample Patient");
        existingRecord.setPhcId("PHC_A");
        existingRecord.setWorkerId("asha_one");
        existingRecord.setDiagnosis("Initial diagnosis");
        existingRecord.setTreatment("Initial treatment");
        existingRecord.setVerificationStatus("pending");

        when(ehrRecordRepository.findByRecordId("REC-100")).thenReturn(Optional.of(existingRecord));
        lenient().when(ehrRecordRepository.save(any(EhrRecord.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void authenticateAs(String username, String role, String phcId) {
        User u = new User();
        u.setId(10L);
        u.setName(username + " Display");
        u.setUsername(username);
        u.setRole(role);
        u.setPhcId(phcId);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        username,
                        "n/a",
                        List.of(new SimpleGrantedAuthority("ROLE_" + role))
                )
        );
        when(userRepository.findByUsername(username)).thenReturn(Optional.of(u));
    }

    @Test
    void adminCanUpdateVerificationFields() {
        authenticateAs("admin_user", "ADMIN", null);
        EhrRecordUpdateRequestDTO req = new EhrRecordUpdateRequestDTO();
        req.setVerificationStatus("verified");
        req.setVerifiedBy("Admin User");
        req.setVerifiedAt("2026-12-25 10:00");
        req.setCorrectionNote("Reviewed");

        ResponseEntity<EhrRecord> res = controller.updateRecord("REC-100", req);

        assertEquals(200, res.getStatusCode().value());
        assertEquals("verified", res.getBody().getVerificationStatus());
        // Phase 3.19: client-supplied verifiedBy/verifiedAt are ignored.
        assertEquals("admin_user Display", res.getBody().getVerifiedBy());
        assertNotEquals("2026-12-25 10:00", res.getBody().getVerifiedAt());
        assertTrue(res.getBody().getVerifiedAt().matches("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}"));
        assertEquals("Reviewed", res.getBody().getCorrectionNote());
        verify(ehrRecordRepository).save(existingRecord);
    }

    @Test
    void supervisorCanUpdateVerificationFieldsWithinOwnPhc() {
        authenticateAs("sup_a", "PHC_SUPERVISOR", "PHC_A");
        EhrRecordUpdateRequestDTO req = new EhrRecordUpdateRequestDTO();
        req.setVerificationStatus("correction_requested");
        req.setVerifiedBy("Supervisor A");
        req.setVerifiedAt("2026-12-25 10:05");
        req.setCorrectionNote("Re-check BP reading");

        ResponseEntity<EhrRecord> res = controller.updateRecord("REC-100", req);

        assertEquals(200, res.getStatusCode().value());
        assertEquals("correction_requested", res.getBody().getVerificationStatus());
        assertEquals("sup_a Display", res.getBody().getVerifiedBy());
        assertNotEquals("2026-12-25 10:05", res.getBody().getVerifiedAt());
        assertEquals("Re-check BP reading", res.getBody().getCorrectionNote());
        verify(ehrRecordRepository).save(existingRecord);
    }

    @Test
    void supervisorCannotUpdateRecordInAnotherPhc() {
        authenticateAs("sup_b", "PHC_SUPERVISOR", "PHC_B");
        EhrRecordUpdateRequestDTO req = new EhrRecordUpdateRequestDTO();
        req.setVerificationStatus("verified");

        assertThrows(ResourceNotFoundException.class, () -> controller.updateRecord("REC-100", req));
        assertEquals("pending", existingRecord.getVerificationStatus());
        verify(ehrRecordRepository, never()).save(any(EhrRecord.class));
    }

    @Test
    void supervisorWithNullPhcCannotUpdateRecord() {
        authenticateAs("sup_none", "PHC_SUPERVISOR", null);
        EhrRecordUpdateRequestDTO req = new EhrRecordUpdateRequestDTO();
        req.setVerificationStatus("verified");

        assertThrows(ResourceNotFoundException.class, () -> controller.updateRecord("REC-100", req));
        verify(ehrRecordRepository, never()).save(any(EhrRecord.class));
    }

    @Test
    void ashaCannotModifyAnyVerificationField() {
        authenticateAs("asha_one", "ASHA", "PHC_A");

        EhrRecordUpdateRequestDTO r1 = new EhrRecordUpdateRequestDTO();
        r1.setVerificationStatus("verified");
        assertThrows(ResourceNotFoundException.class, () -> controller.updateRecord("REC-100", r1));

        EhrRecordUpdateRequestDTO r2 = new EhrRecordUpdateRequestDTO();
        r2.setVerifiedBy("asha_one");
        assertThrows(ResourceNotFoundException.class, () -> controller.updateRecord("REC-100", r2));

        EhrRecordUpdateRequestDTO r3 = new EhrRecordUpdateRequestDTO();
        r3.setCorrectionNote("Tampered");
        assertThrows(ResourceNotFoundException.class, () -> controller.updateRecord("REC-100", r3));

        EhrRecordUpdateRequestDTO r4 = new EhrRecordUpdateRequestDTO();
        r4.setVerifiedAt("2026-12-25 10:10");
        assertThrows(ResourceNotFoundException.class, () -> controller.updateRecord("REC-100", r4));

        assertEquals("pending", existingRecord.getVerificationStatus());
        verify(ehrRecordRepository, never()).save(any(EhrRecord.class));
    }

    @Test
    void ashaCanPerformLegitimateClinicalUpdateOnOwnRecord() {
        authenticateAs("asha_one", "ASHA", "PHC_A");
        EhrRecordUpdateRequestDTO req = new EhrRecordUpdateRequestDTO();
        req.setDiagnosis("Follow-up ANC - stable");
        req.setTreatment("Continued iron and calcium");
        req.setStatus("synced");
        req.setLastUpdated("2026-12-25 11:00");

        ResponseEntity<EhrRecord> res = controller.updateRecord("REC-100", req);

        assertEquals(200, res.getStatusCode().value());
        assertEquals("Follow-up ANC - stable", res.getBody().getDiagnosis());
        assertEquals("Continued iron and calcium", res.getBody().getTreatment());
        assertEquals("pending", res.getBody().getVerificationStatus());
        assertNull(res.getBody().getVerifiedBy());
        verify(ehrRecordRepository).save(existingRecord);
    }

    @Test
    void ashaCannotUpdateAnotherAshasRecord() {
        authenticateAs("asha_two", "ASHA", "PHC_A");
        EhrRecordUpdateRequestDTO req = new EhrRecordUpdateRequestDTO();
        req.setDiagnosis("Unauthorized edit");

        assertThrows(ResourceNotFoundException.class, () -> controller.updateRecord("REC-100", req));
        assertEquals("Initial diagnosis", existingRecord.getDiagnosis());
        verify(ehrRecordRepository, never()).save(any(EhrRecord.class));
    }

    @Test
    void pharmacistCannotModifyVerificationOrEhrRecords() {
        authenticateAs("phar_one", "PHARMACIST", "PHC_A");

        EhrRecordUpdateRequestDTO rVer = new EhrRecordUpdateRequestDTO();
        rVer.setVerificationStatus("verified");
        rVer.setVerifiedBy("phar_one");
        assertThrows(ResourceNotFoundException.class, () -> controller.updateRecord("REC-100", rVer));

        EhrRecordUpdateRequestDTO rClin = new EhrRecordUpdateRequestDTO();
        rClin.setDiagnosis("Pharmacy edit");
        assertThrows(ResourceNotFoundException.class, () -> controller.updateRecord("REC-100", rClin));

        assertEquals("pending", existingRecord.getVerificationStatus());
        assertEquals("Initial diagnosis", existingRecord.getDiagnosis());
        verify(ehrRecordRepository, never()).save(any(EhrRecord.class));
    }

    @Test
    void invalidVerificationAndRecordStatusRejected() {
        authenticateAs("sup_a", "PHC_SUPERVISOR", "PHC_A");
        EhrRecordUpdateRequestDTO badVerification = new EhrRecordUpdateRequestDTO();
        badVerification.setVerificationStatus("approved");
        assertThrows(IllegalArgumentException.class,
                () -> controller.updateRecord("REC-100", badVerification));

        EhrRecordUpdateRequestDTO badStatus = new EhrRecordUpdateRequestDTO();
        badStatus.setStatus("archived");
        assertThrows(IllegalArgumentException.class,
                () -> controller.updateRecord("REC-100", badStatus));
        verify(ehrRecordRepository, never()).save(any(EhrRecord.class));
    }

    @Test
    void putNotFoundAndForbiddenAreIndistinguishable() {
        authenticateAs("sup_b", "PHC_SUPERVISOR", "PHC_B");
        when(ehrRecordRepository.findByRecordId("REC-MISSING")).thenReturn(Optional.empty());
        EhrRecordUpdateRequestDTO req = new EhrRecordUpdateRequestDTO();
        req.setDiagnosis("Probe");

        ResourceNotFoundException forbidden = assertThrows(ResourceNotFoundException.class,
                () -> controller.updateRecord("REC-100", req));
        ResourceNotFoundException missing = assertThrows(ResourceNotFoundException.class,
                () -> controller.updateRecord("REC-MISSING", req));
        assertEquals(forbidden.getMessage(), missing.getMessage());
        verify(ehrRecordRepository, never()).save(any(EhrRecord.class));
    }
}
