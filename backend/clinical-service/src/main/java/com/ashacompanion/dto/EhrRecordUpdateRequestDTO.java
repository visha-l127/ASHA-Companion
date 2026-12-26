package com.ashacompanion.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

@JsonIgnoreProperties(ignoreUnknown = true)
public class EhrRecordUpdateRequestDTO {

    // Verification fields (restricted to ADMIN and PHC_SUPERVISOR).
    // verifiedBy/verifiedAt are accepted for frontend compatibility but are
    // ignored by the controller, which derives them server-side (Phase 3.19).
    @Size(max = 30, message = "Verification status must not exceed 30 characters")
    @Pattern(regexp = "^(pending|verified|correction_requested)$",
            message = "Verification status must be one of: pending, verified, correction_requested")
    private String verificationStatus;

    @Size(max = 255, message = "Verified by must not exceed 255 characters")
    private String verifiedBy;

    @Size(max = 255, message = "Verified at must not exceed 255 characters")
    private String verifiedAt;

    @Size(max = 1000, message = "Correction note must not exceed 1000 characters")
    private String correctionNote;

    // Clinical / status fields (permitted for ADMIN, PHC_SUPERVISOR within PHC, and owning ASHA)
    @Size(max = 1000, message = "Diagnosis must not exceed 1000 characters")
    private String diagnosis;

    @Size(max = 1000, message = "Treatment must not exceed 1000 characters")
    private String treatment;

    @Size(max = 20, message = "Status must not exceed 20 characters")
    @Pattern(regexp = "^(synced|pending|failed)$",
            message = "Status must be one of: synced, pending, failed")
    private String status;

    @Size(max = 255, message = "Last updated must not exceed 255 characters")
    private String lastUpdated;

    public EhrRecordUpdateRequestDTO() {
    }

    public String getVerificationStatus() {
        return verificationStatus;
    }

    public void setVerificationStatus(String verificationStatus) {
        this.verificationStatus = verificationStatus;
    }

    public String getVerifiedBy() {
        return verifiedBy;
    }

    public void setVerifiedBy(String verifiedBy) {
        this.verifiedBy = verifiedBy;
    }

    public String getVerifiedAt() {
        return verifiedAt;
    }

    public void setVerifiedAt(String verifiedAt) {
        this.verifiedAt = verifiedAt;
    }

    public String getCorrectionNote() {
        return correctionNote;
    }

    public void setCorrectionNote(String correctionNote) {
        this.correctionNote = correctionNote;
    }

    public String getDiagnosis() {
        return diagnosis;
    }

    public void setDiagnosis(String diagnosis) {
        this.diagnosis = diagnosis;
    }

    public String getTreatment() {
        return treatment;
    }

    public void setTreatment(String treatment) {
        this.treatment = treatment;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getLastUpdated() {
        return lastUpdated;
    }

    public void setLastUpdated(String lastUpdated) {
        this.lastUpdated = lastUpdated;
    }
}
