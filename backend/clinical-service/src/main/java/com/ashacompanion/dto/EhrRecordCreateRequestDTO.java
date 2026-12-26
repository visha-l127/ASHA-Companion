package com.ashacompanion.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@JsonIgnoreProperties(ignoreUnknown = true)
public class EhrRecordCreateRequestDTO {

    @NotBlank(message = "Record ID is required")
    @Size(max = 50, message = "Record ID must not exceed 50 characters")
    private String recordId;

    @NotBlank(message = "Patient name is required")
    @Size(max = 255, message = "Patient name must not exceed 255 characters")
    private String patientName;

    @Min(value = 0, message = "Patient age must be non-negative")
    @Max(value = 150, message = "Patient age must not exceed 150")
    private Integer patientAge;

    @Size(max = 10, message = "Patient gender must not exceed 10 characters")
    private String patientGender;

    @Size(max = 255, message = "Village must not exceed 255 characters")
    private String village;

    @Size(max = 20, message = "Status must not exceed 20 characters")
    @Pattern(regexp = "^(synced|pending|failed)$", message = "Status must be one of: synced, pending, failed")
    private String status;

    @Size(max = 255, message = "Last updated must not exceed 255 characters")
    private String lastUpdated;

    @Size(max = 1000, message = "Diagnosis must not exceed 1000 characters")
    private String diagnosis;

    @Size(max = 1000, message = "Treatment must not exceed 1000 characters")
    private String treatment;

    @Size(max = 255, message = "Worker ID must not exceed 255 characters")
    private String workerId;

    @Size(max = 50, message = "Record type must not exceed 50 characters")
    private String type;

    @Size(max = 255, message = "PHC facility must not exceed 255 characters")
    private String phcFacility;

    @Size(max = 255, message = "ASHA name must not exceed 255 characters")
    private String ashaName;

    @Size(max = 255, message = "PHC ID must not exceed 255 characters")
    private String phcId;

    public EhrRecordCreateRequestDTO() {
    }

    public String getRecordId() {
        return recordId;
    }

    public void setRecordId(String recordId) {
        this.recordId = recordId;
    }

    public String getPatientName() {
        return patientName;
    }

    public void setPatientName(String patientName) {
        this.patientName = patientName;
    }

    public Integer getPatientAge() {
        return patientAge;
    }

    public void setPatientAge(Integer patientAge) {
        this.patientAge = patientAge;
    }

    public String getPatientGender() {
        return patientGender;
    }

    public void setPatientGender(String patientGender) {
        this.patientGender = patientGender;
    }

    public String getVillage() {
        return village;
    }

    public void setVillage(String village) {
        this.village = village;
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

    public String getWorkerId() {
        return workerId;
    }

    public void setWorkerId(String workerId) {
        this.workerId = workerId;
    }

    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type;
    }

    public String getPhcFacility() {
        return phcFacility;
    }

    public void setPhcFacility(String phcFacility) {
        this.phcFacility = phcFacility;
    }

    public String getAshaName() {
        return ashaName;
    }

    public void setAshaName(String ashaName) {
        this.ashaName = ashaName;
    }

    public String getPhcId() {
        return phcId;
    }

    public void setPhcId(String phcId) {
        this.phcId = phcId;
    }
}
