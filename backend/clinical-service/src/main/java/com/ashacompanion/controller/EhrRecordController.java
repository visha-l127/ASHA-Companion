package com.ashacompanion.controller;

import com.ashacompanion.dto.EhrRecordCreateRequestDTO;
import com.ashacompanion.dto.EhrRecordUpdateRequestDTO;
import com.ashacompanion.entity.EhrRecord;
import com.ashacompanion.entity.User;
import com.ashacompanion.exception.DuplicateEhrRecordException;
import com.ashacompanion.exception.ResourceNotFoundException;
import com.ashacompanion.repository.EhrRecordRepository;
import com.ashacompanion.repository.UserRepository;
import jakarta.annotation.PostConstruct;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.sql.SQLIntegrityConstraintViolationException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Set;
import java.util.List;

@RestController
@RequestMapping("/ehr-records")
public class EhrRecordController {

    private final EhrRecordRepository ehrRecordRepository;
    private final UserRepository userRepository;

    @Value("${app.seed.mock-data:false}")
    private boolean seedMockData;

    public EhrRecordController(EhrRecordRepository ehrRecordRepository, UserRepository userRepository) {
        this.ehrRecordRepository = ehrRecordRepository;
        this.userRepository = userRepository;
    }

    private User getCurrentUser() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated()) {
            throw new AccessDeniedException("Access denied: Not authenticated");
        }
        return userRepository.findByUsername(auth.getName())
                .orElseThrow(() -> new AccessDeniedException("Access denied: User not found"));
    }

    @PostConstruct
    public void seedMockRecords() {
        if (!seedMockData) {
            return;
        }
        if (ehrRecordRepository.count() == 0) {
            String defaultPhc = "PHC_N1_1786513619";

            EhrRecord rec1 = new EhrRecord();
            rec1.setRecordId("REC-001");
            rec1.setPatientName("Sunita Devi");
            rec1.setPatientAge(26);
            rec1.setPatientGender("F");
            rec1.setVillage("Madukkarai");
            rec1.setStatus("synced");
            rec1.setLastUpdated("2026-07-06 14:32");
            rec1.setDiagnosis("ANC 2nd Trimester Checkup - Normal");
            rec1.setTreatment("Folic Acid, Iron Supplements, Calcium advised");
            rec1.setWorkerId("ASHA-101");
            rec1.setType("maternal");
            rec1.setPhcFacility("Madukkarai PHC");
            rec1.setAshaName("Anjali Sharma");
            rec1.setPhcId(defaultPhc);
            rec1.setVerificationStatus("pending");
            ehrRecordRepository.save(rec1);

            EhrRecord rec2 = new EhrRecord();
            rec2.setRecordId("REC-002");
            rec2.setPatientName("Aarav Kumar");
            rec2.setPatientAge(1);
            rec2.setPatientGender("M");
            rec2.setVillage("Thondamuthur");
            rec2.setStatus("synced");
            rec2.setLastUpdated("2026-07-06 11:15");
            rec2.setDiagnosis("1st Measles & Rubella (MR) Vaccination");
            rec2.setTreatment("Administered 0.5ml subcutaneously. Post-vaccination fever counseling given.");
            rec2.setWorkerId("ASHA-102");
            rec2.setType("child_immunization");
            rec2.setPhcFacility("Thondamuthur PHC");
            rec2.setAshaName("Rajni Bala");
            rec2.setPhcId(defaultPhc);
            rec2.setVerificationStatus("pending");
            ehrRecordRepository.save(rec2);

            EhrRecord rec3 = new EhrRecord();
            rec3.setRecordId("REC-003");
            rec3.setPatientName("Ram Sharan");
            rec3.setPatientAge(52);
            rec3.setPatientGender("M");
            rec3.setVillage("Sulur");
            rec3.setStatus("pending");
            rec3.setLastUpdated("2026-07-07 09:45");
            rec3.setDiagnosis("NCD Screening - High Blood Pressure");
            rec3.setTreatment("BP 152/94 mmHg. Referred to PHC for Medical Officer consultation.");
            rec3.setWorkerId("ASHA-103");
            rec3.setType("ncd_screening");
            rec3.setPhcFacility("Sulur PHC");
            rec3.setAshaName("Kiran Devi");
            rec3.setPhcId(defaultPhc);
            rec3.setVerificationStatus("pending");
            ehrRecordRepository.save(rec3);

            EhrRecord rec4 = new EhrRecord();
            rec4.setRecordId("REC-004");
            rec4.setPatientName("Komal Gupta");
            rec4.setPatientAge(22);
            rec4.setPatientGender("F");
            rec4.setVillage("Madukkarai");
            rec4.setStatus("pending");
            rec4.setLastUpdated("2026-07-07 15:20");
            rec4.setDiagnosis("Mild Anaemia - Hb 10.2 g/dL");
            rec4.setTreatment("Iron-rich diet counseling. Standard iron-folic acid regimen started.");
            rec4.setWorkerId("ASHA-101");
            rec4.setType("maternal");
            rec4.setPhcFacility("Madukkarai PHC");
            rec4.setAshaName("Anjali Sharma");
            rec4.setPhcId(defaultPhc);
            rec4.setVerificationStatus("pending");
            ehrRecordRepository.save(rec4);
        }
    }

    private static final String DUPLICATE_RECORD_MESSAGE = "An EHR record with the specified record ID already exists";

    @GetMapping
    public ResponseEntity<List<EhrRecord>> getAllRecords() {
        User currentUser = getCurrentUser();
        String role = currentUser.getRole();
        List<EhrRecord> records;

        if ("ADMIN".equals(role)) {
            records = ehrRecordRepository.findAll();
        } else if ("PHC_SUPERVISOR".equals(role)) {
            String phcId = currentUser.getPhcId();
            records = (phcId != null && !phcId.isBlank()) ? ehrRecordRepository.findByPhcId(phcId) : List.of();
        } else if ("ASHA".equals(role)) {
            records = ehrRecordRepository.findByWorkerId(currentUser.getUsername());
        } else {
            throw new AccessDeniedException("Access denied: Insufficient privileges to read EHR records");
        }

        return ResponseEntity.ok(records);
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    @PostMapping
    public ResponseEntity<EhrRecord> createRecord(@Valid @RequestBody EhrRecordCreateRequestDTO request) {
        User currentUser = getCurrentUser();
        String role = currentUser.getRole();
        boolean isAdmin = "ADMIN".equals(role);
        boolean isSupervisor = "PHC_SUPERVISOR".equals(role);
        boolean isAsha = "ASHA".equals(role);

        if (!isAdmin && !isSupervisor && !isAsha) {
            throw new AccessDeniedException("Access denied: Insufficient privileges to create EHR record");
        }

        String requestedPhcId = trimToNull(request.getPhcId());
        String requestedWorkerId = trimToNull(request.getWorkerId());
        String resolvedPhcId;
        String resolvedWorkerId;

        if (isAsha) {
            if (currentUser.getPhcId() == null || currentUser.getPhcId().isBlank()) {
                throw new AccessDeniedException("Access denied: ASHA worker is not assigned to a PHC");
            }
            if (requestedPhcId != null && !requestedPhcId.equals(currentUser.getPhcId())) {
                throw new AccessDeniedException("Access denied: Cannot create EHR record for another PHC");
            }
            if (requestedWorkerId != null && !requestedWorkerId.equals(currentUser.getUsername())) {
                throw new AccessDeniedException("Access denied: Cannot create EHR record for another ASHA worker");
            }
            resolvedPhcId = currentUser.getPhcId();
            resolvedWorkerId = currentUser.getUsername();
        } else if (isSupervisor) {
            if (currentUser.getPhcId() == null || currentUser.getPhcId().isBlank()) {
                throw new AccessDeniedException("Access denied: Supervisor is not assigned to a PHC");
            }
            if (requestedPhcId != null && !requestedPhcId.equals(currentUser.getPhcId())) {
                throw new AccessDeniedException("Access denied: Cannot create EHR record for another PHC");
            }
            resolvedPhcId = currentUser.getPhcId();
            resolvedWorkerId = requestedWorkerId;
        } else {
            resolvedPhcId = (requestedPhcId != null) ? requestedPhcId : currentUser.getPhcId();
            resolvedWorkerId = requestedWorkerId;
        }

        if (!isAsha) {
            // Phase 3.19: supervisor/admin creation must name a real ASHA
            // worker in the record's PHC. Previously any string was stored,
            // and omitting workerId silently assigned the record to the
            // supervisor/admin, invisible to ASHA workers.
            if (resolvedWorkerId == null) {
                throw new IllegalArgumentException("workerId is required when a supervisor or admin creates an EHR record");
            }
            User worker = userRepository.findByUsername(resolvedWorkerId)
                    .orElseThrow(() -> new IllegalArgumentException("workerId must reference an existing ASHA worker in the record PHC"));
            if (!"ASHA".equals(worker.getRole())) {
                throw new IllegalArgumentException("workerId must reference an existing ASHA worker in the record PHC");
            }
            if (resolvedPhcId == null || resolvedPhcId.isBlank()) {
                resolvedPhcId = worker.getPhcId();
            }
            if (resolvedPhcId == null || !resolvedPhcId.equals(worker.getPhcId())) {
                throw new IllegalArgumentException("workerId must reference an existing ASHA worker in the record PHC");
            }
        }

        String normalizedRecordId = request.getRecordId().trim();
        if (ehrRecordRepository.findByRecordId(normalizedRecordId).isPresent()) {
            throw new DuplicateEhrRecordException(DUPLICATE_RECORD_MESSAGE);
        }

        String status = trimToNull(request.getStatus());
        if (status != null && !Set.of("synced", "pending", "failed").contains(status)) {
            throw new IllegalArgumentException("Status must be one of: synced, pending, failed");
        }

        EhrRecord record = new EhrRecord();
        record.setRecordId(normalizedRecordId);
        record.setPatientName(request.getPatientName().trim());
        record.setPatientAge(request.getPatientAge());
        record.setPatientGender(request.getPatientGender());
        record.setVillage(request.getVillage());
        record.setStatus(status != null ? status : "synced");
        record.setLastUpdated(request.getLastUpdated());
        record.setDiagnosis(request.getDiagnosis());
        record.setTreatment(request.getTreatment());
        record.setWorkerId(resolvedWorkerId);
        record.setType(request.getType());
        record.setPhcFacility(request.getPhcFacility());
        record.setAshaName(request.getAshaName());
        record.setPhcId(resolvedPhcId);

        // Server-controlled verification defaults (never accept client values on creation)
        record.setVerificationStatus("pending");
        record.setVerifiedBy(null);
        record.setVerifiedAt(null);
        record.setCorrectionNote(null);

        try {
            EhrRecord saved = ehrRecordRepository.save(record);
            return ResponseEntity.status(HttpStatus.CREATED).body(saved);
        } catch (DataIntegrityViolationException ex) {
            if (isDuplicateRecordViolation(normalizedRecordId, ex)) {
                throw new DuplicateEhrRecordException(DUPLICATE_RECORD_MESSAGE);
            }
            throw ex;
        }
    }

    private boolean isDuplicateRecordViolation(String recordId, DataIntegrityViolationException ex) {
        Throwable cause = ex;
        while (cause != null) {
            if (cause instanceof SQLIntegrityConstraintViolationException sqlEx && sqlEx.getErrorCode() == 1) {
                return true;
            }
            cause = cause.getCause();
        }
        try {
            return ehrRecordRepository.findByRecordId(recordId).isPresent();
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private static final Set<String> ALLOWED_VERIFICATION_STATUSES =
            Set.of("pending", "verified", "correction_requested");
    private static final Set<String> ALLOWED_RECORD_STATUSES =
            Set.of("synced", "pending", "failed");
    private static final DateTimeFormatter VERIFIED_AT_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    // Phase 3.19: PUT returns the same 404 for "does not exist" and for
    // "exists but not yours", so record IDs cannot be probed via 403 vs 404.
    private static ResourceNotFoundException recordNotFound() {
        return new ResourceNotFoundException("EHR record not found");
    }

    @PutMapping("/{recordId}")
    public ResponseEntity<EhrRecord> updateRecord(@PathVariable String recordId,
                                                  @Valid @RequestBody EhrRecordUpdateRequestDTO updateData) {
        User currentUser = getCurrentUser();
        EhrRecord existing = ehrRecordRepository.findByRecordId(recordId)
                .orElseThrow(EhrRecordController::recordNotFound);

        String role = currentUser.getRole();
        boolean isAdmin = "ADMIN".equals(role);
        boolean isSupervisor = "PHC_SUPERVISOR".equals(role);
        boolean isAsha = "ASHA".equals(role);

        boolean touchesVerificationFields =
                updateData.getVerificationStatus() != null
                || updateData.getVerifiedBy() != null
                || updateData.getVerifiedAt() != null
                || updateData.getCorrectionNote() != null;

        if (!isAdmin && !isSupervisor) {
            if (touchesVerificationFields || !isAsha
                    || existing.getWorkerId() == null
                    || !existing.getWorkerId().equals(currentUser.getUsername())) {
                throw recordNotFound();
            }
        }

        if (isSupervisor) {
            if (currentUser.getPhcId() == null || !currentUser.getPhcId().equals(existing.getPhcId())) {
                throw recordNotFound();
            }
        }

        if (updateData.getVerificationStatus() != null
                && !ALLOWED_VERIFICATION_STATUSES.contains(updateData.getVerificationStatus())) {
            throw new IllegalArgumentException(
                    "Verification status must be one of: pending, verified, correction_requested");
        }
        if (updateData.getStatus() != null
                && !ALLOWED_RECORD_STATUSES.contains(updateData.getStatus())) {
            throw new IllegalArgumentException("Status must be one of: synced, pending, failed");
        }

        if ((isAdmin || isSupervisor) && touchesVerificationFields) {
            if (updateData.getVerificationStatus() != null) {
                existing.setVerificationStatus(updateData.getVerificationStatus());
            }
            if (updateData.getCorrectionNote() != null) {
                existing.setCorrectionNote(updateData.getCorrectionNote());
            }
            // Phase 3.19: verifier identity and time are server-derived.
            // Client-supplied verifiedBy/verifiedAt are ignored, so a
            // supervisor cannot record verification by someone else or
            // backdate it. Format matches the existing frontend display.
            String verifierName = (currentUser.getName() != null && !currentUser.getName().isBlank())
                    ? currentUser.getName() : currentUser.getUsername();
            existing.setVerifiedBy(verifierName);
            existing.setVerifiedAt(LocalDateTime.now().format(VERIFIED_AT_FORMAT));
        }

        if (updateData.getDiagnosis() != null) {
            existing.setDiagnosis(updateData.getDiagnosis());
        }
        if (updateData.getTreatment() != null) {
            existing.setTreatment(updateData.getTreatment());
        }
        if (updateData.getStatus() != null) {
            existing.setStatus(updateData.getStatus());
        }
        if (updateData.getLastUpdated() != null) {
            existing.setLastUpdated(updateData.getLastUpdated());
        }

        EhrRecord saved = ehrRecordRepository.save(existing);
        return ResponseEntity.ok(saved);
    }
}
