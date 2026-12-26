package com.ashacompanion.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

/**
 * Phase 3.20: DTO for POST /priority-visits so clients cannot mass-assign
 * entity fields (id, ashaName). ashaId is the ASHA user's numeric id as a
 * string, matching the supervisor UI.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class PriorityVisitCreateRequestDTO {

    @NotBlank(message = "Patient name is required")
    @Size(max = 255, message = "Patient name must not exceed 255 characters")
    private String patientName;

    @Size(max = 255, message = "Village must not exceed 255 characters")
    private String village;

    @NotBlank(message = "ASHA id is required")
    @Size(max = 255, message = "ASHA id must not exceed 255 characters")
    private String ashaId;

    // Accepted for frontend compatibility but ignored: the server derives
    // ashaName from the resolved ASHA user (Phase 3.20).
    @Size(max = 255, message = "ASHA name must not exceed 255 characters")
    private String ashaName;

    @Size(max = 1000, message = "Condition must not exceed 1000 characters")
    private String condition;

    @Size(max = 255, message = "Urgency must not exceed 255 characters")
    @Pattern(regexp = "^(Critical|High|Medium|Low)$",
            message = "Urgency must be one of: Critical, High, Medium, Low")
    private String urgency;

    private LocalDate assignedDate;

    @Size(max = 255, message = "Status must not exceed 255 characters")
    @Pattern(regexp = "^(Pending|Completed)$",
            message = "Status must be one of: Pending, Completed")
    private String status;

    @Size(max = 1000, message = "Notes must not exceed 1000 characters")
    private String notes;

    public PriorityVisitCreateRequestDTO() {
    }

    public String getPatientName() { return patientName; }
    public void setPatientName(String patientName) { this.patientName = patientName; }
    public String getVillage() { return village; }
    public void setVillage(String village) { this.village = village; }
    public String getAshaId() { return ashaId; }
    public void setAshaId(String ashaId) { this.ashaId = ashaId; }
    public String getAshaName() { return ashaName; }
    public void setAshaName(String ashaName) { this.ashaName = ashaName; }
    public String getCondition() { return condition; }
    public void setCondition(String condition) { this.condition = condition; }
    public String getUrgency() { return urgency; }
    public void setUrgency(String urgency) { this.urgency = urgency; }
    public LocalDate getAssignedDate() { return assignedDate; }
    public void setAssignedDate(LocalDate assignedDate) { this.assignedDate = assignedDate; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getNotes() { return notes; }
    public void setNotes(String notes) { this.notes = notes; }
}
