package com.ashacompanion.service;

import com.ashacompanion.dto.PriorityVisitCreateRequestDTO;
import com.ashacompanion.dto.PriorityVisitUpdateRequestDTO;
import com.ashacompanion.entity.PriorityVisit;
import com.ashacompanion.entity.User;
import com.ashacompanion.exception.ResourceNotFoundException;
import com.ashacompanion.repository.PriorityVisitRepository;
import com.ashacompanion.repository.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import java.time.LocalDate;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Phase 3.20: object-level authorization for Priority Visits (audit H1).
 *
 * Identity: PriorityVisit.ashaId holds the ASHA user's numeric id as a
 * string (the supervisor UI sends String(u.id)). It is resolved by id,
 * never by username, and unknown/invalid values are excluded or rejected
 * rather than falling through to include-all.
 *
 * Matrix: ADMIN all; PHC_SUPERVISOR own PHC only; ASHA own visits only
 * (list/get, status/notes update; no create/delete); PHARMACIST denied
 * (also removed from the SecurityConfig matcher). Not-found and
 * not-yours both return 404 so visit ids cannot be probed.
 */
@Service
public class PriorityVisitService {

    @Autowired
    private PriorityVisitRepository priorityVisitRepository;

    @Autowired
    private UserRepository userRepository;

    private User currentUserOrNull() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated()) {
            return null;
        }
        return userRepository.findByUsername(auth.getName()).orElse(null);
    }

    private User requireCurrentUser() {
        User currentUser = currentUserOrNull();
        if (currentUser == null) {
            throw new AccessDeniedException("Access denied");
        }
        return currentUser;
    }

    /** Resolve an ashaId string to an ASHA user, or empty if invalid. */
    private Optional<User> resolveAsha(String ashaId) {
        if (ashaId == null) {
            return Optional.empty();
        }
        final Long id;
        try {
            id = Long.parseLong(ashaId.trim());
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
        return userRepository.findById(id)
                .filter(u -> "ASHA".equals(u.getRole()));
    }

    /**
     * Resolve and validate a client-supplied ashaId for create/reassign.
     * Nonexistent, non-ASHA, and (for supervisors) other-PHC targets all
     * fail identically so user ids cannot be probed across PHCs.
     */
    private User requireAssignableAsha(User caller, String ashaId) {
        User target = resolveAsha(ashaId)
                .orElseThrow(() -> new IllegalArgumentException("Invalid ASHA worker"));
        if ("PHC_SUPERVISOR".equals(caller.getRole())) {
            if (caller.getPhcId() == null || !caller.getPhcId().equals(target.getPhcId())) {
                throw new IllegalArgumentException("Invalid ASHA worker");
            }
        }
        return target;
    }

    private boolean canView(User caller, PriorityVisit visit) {
        String role = caller.getRole();
        if ("ADMIN".equals(role)) {
            return true;
        }
        if ("PHC_SUPERVISOR".equals(role)) {
            if (caller.getPhcId() == null) {
                return false;
            }
            return resolveAsha(visit.getAshaId())
                    .map(asha -> caller.getPhcId().equals(asha.getPhcId()))
                    .orElse(false);
        }
        if ("ASHA".equals(role)) {
            return caller.getId() != null
                    && String.valueOf(caller.getId()).equals(visit.getAshaId());
        }
        return false;
    }

    private PriorityVisit requireVisibleVisit(User caller, Long id) {
        PriorityVisit visit = priorityVisitRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Priority visit not found"));
        if (!canView(caller, visit)) {
            throw new ResourceNotFoundException("Priority visit not found");
        }
        return visit;
    }

    public List<PriorityVisit> getAllPriorityVisits() {
        User currentUser = currentUserOrNull();
        if (currentUser == null) {
            return Collections.emptyList();
        }
        String role = currentUser.getRole();
        if (!"ADMIN".equals(role) && !"PHC_SUPERVISOR".equals(role) && !"ASHA".equals(role)) {
            return Collections.emptyList();
        }
        return priorityVisitRepository.findAll().stream()
                .filter(v -> canView(currentUser, v))
                .collect(Collectors.toList());
    }

    public PriorityVisit getPriorityVisitById(Long id) {
        return requireVisibleVisit(requireCurrentUser(), id);
    }

    public PriorityVisit createPriorityVisit(PriorityVisitCreateRequestDTO request) {
        User caller = requireCurrentUser();
        if (!"ADMIN".equals(caller.getRole()) && !"PHC_SUPERVISOR".equals(caller.getRole())) {
            throw new AccessDeniedException("Access denied");
        }
        User target = requireAssignableAsha(caller, request.getAshaId());

        PriorityVisit visit = new PriorityVisit();
        visit.setPatientName(request.getPatientName());
        visit.setVillage(request.getVillage());
        visit.setAshaId(String.valueOf(target.getId()));
        // Server-derived; any client-supplied ashaName is ignored.
        visit.setAshaName(target.getName());
        visit.setCondition(request.getCondition());
        visit.setUrgency(request.getUrgency());
        visit.setAssignedDate(request.getAssignedDate() != null
                ? request.getAssignedDate() : LocalDate.now());
        visit.setStatus(request.getStatus() != null ? request.getStatus() : "Pending");
        visit.setNotes(request.getNotes());
        return priorityVisitRepository.save(visit);
    }

    public PriorityVisit updatePriorityVisit(Long id, PriorityVisitUpdateRequestDTO request) {
        User caller = requireCurrentUser();
        PriorityVisit existing = requireVisibleVisit(caller, id);

        if ("ASHA".equals(caller.getRole())) {
            // Own visit, but only status/notes may change.
            if (request.getPatientName() != null || request.getVillage() != null
                    || request.getAshaId() != null || request.getAshaName() != null
                    || request.getCondition() != null || request.getUrgency() != null
                    || request.getAssignedDate() != null) {
                throw new AccessDeniedException("Access denied");
            }
            if (request.getStatus() != null) {
                existing.setStatus(request.getStatus());
            }
            if (request.getNotes() != null) {
                existing.setNotes(request.getNotes());
            }
            return priorityVisitRepository.save(existing);
        }

        // ADMIN, or PHC_SUPERVISOR within own PHC (visibility checked above).
        if (request.getPatientName() != null) {
            existing.setPatientName(request.getPatientName());
        }
        if (request.getVillage() != null) {
            existing.setVillage(request.getVillage());
        }
        if (request.getAshaId() != null) {
            User target = requireAssignableAsha(caller, request.getAshaId());
            existing.setAshaId(String.valueOf(target.getId()));
            existing.setAshaName(target.getName());
        }
        // Client-supplied ashaName is always ignored (server-derived above).
        if (request.getCondition() != null) {
            existing.setCondition(request.getCondition());
        }
        if (request.getUrgency() != null) {
            existing.setUrgency(request.getUrgency());
        }
        if (request.getAssignedDate() != null) {
            existing.setAssignedDate(request.getAssignedDate());
        }
        if (request.getStatus() != null) {
            existing.setStatus(request.getStatus());
        }
        if (request.getNotes() != null) {
            existing.setNotes(request.getNotes());
        }
        return priorityVisitRepository.save(existing);
    }

    public void deletePriorityVisit(Long id) {
        User caller = requireCurrentUser();
        PriorityVisit existing = requireVisibleVisit(caller, id);
        if (!"ADMIN".equals(caller.getRole()) && !"PHC_SUPERVISOR".equals(caller.getRole())) {
            throw new AccessDeniedException("Access denied");
        }
        priorityVisitRepository.delete(existing);
    }
}
