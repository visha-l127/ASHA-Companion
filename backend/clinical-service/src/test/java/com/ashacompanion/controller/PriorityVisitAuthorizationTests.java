package com.ashacompanion.controller;

import com.ashacompanion.dto.PriorityVisitCreateRequestDTO;
import com.ashacompanion.dto.PriorityVisitUpdateRequestDTO;
import com.ashacompanion.entity.PriorityVisit;
import com.ashacompanion.entity.User;
import com.ashacompanion.exception.ResourceNotFoundException;
import com.ashacompanion.repository.PriorityVisitRepository;
import com.ashacompanion.repository.UserRepository;
import com.ashacompanion.service.PriorityVisitService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Phase 3.20 (audit H1): Priority Visits object-level authorization.
 * ashaId holds the ASHA user's numeric id as a string.
 */
@ExtendWith(MockitoExtension.class)
class PriorityVisitAuthorizationTests {

    @Mock
    private PriorityVisitRepository priorityVisitRepository;

    @Mock
    private UserRepository userRepository;

    @InjectMocks
    private PriorityVisitService service;

    private User ashaA;      // id 3, PHC_A
    private User ashaB;      // id 4, PHC_B
    private PriorityVisit visitA;   // assigned to ashaA
    private PriorityVisit visitB;   // assigned to ashaB
    private PriorityVisit visitUnknown; // ashaId does not resolve

    private User user(long id, String username, String role, String phcId) {
        User u = new User(username + " Display", username, "encoded", role, phcId);
        u.setId(id);
        return u;
    }

    private PriorityVisit visit(long id, String ashaId) {
        PriorityVisit v = new PriorityVisit();
        v.setId(id);
        v.setPatientName("Patient " + id);
        v.setVillage("Village");
        v.setAshaId(ashaId);
        v.setAshaName("Stored Name");
        v.setCondition("Condition");
        v.setUrgency("High");
        v.setStatus("Pending");
        v.setNotes("Notes");
        return v;
    }

    @BeforeEach
    void setUp() {
        ashaA = user(3L, "asha_a", "ASHA", "PHC_A");
        ashaB = user(4L, "asha_b", "ASHA", "PHC_B");
        visitA = visit(1L, "3");
        visitB = visit(2L, "4");
        visitUnknown = visit(3L, "999");
        lenient().when(userRepository.findById(3L)).thenReturn(Optional.of(ashaA));
        lenient().when(userRepository.findById(4L)).thenReturn(Optional.of(ashaB));
        lenient().when(userRepository.findById(999L)).thenReturn(Optional.empty());
        lenient().when(priorityVisitRepository.save(any(PriorityVisit.class)))
                .thenAnswer(inv -> inv.getArgument(0));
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

    private PriorityVisitCreateRequestDTO createReq(String ashaId) {
        PriorityVisitCreateRequestDTO req = new PriorityVisitCreateRequestDTO();
        req.setPatientName("New Patient");
        req.setVillage("Village");
        req.setAshaId(ashaId);
        req.setAshaName("Spoofed Name");
        req.setCondition("Condition");
        req.setUrgency("Critical");
        req.setNotes("Instructions");
        return req;
    }

    @Test
    void pharmacistDeniedAllOperations() {
        authenticateAs(user(9L, "phar_one", "PHARMACIST", "PHC_A"));
        lenient().when(priorityVisitRepository.findAll()).thenReturn(List.of(visitA, visitB));
        when(priorityVisitRepository.findById(1L)).thenReturn(Optional.of(visitA));

        assertTrue(service.getAllPriorityVisits().isEmpty());
        assertThrows(ResourceNotFoundException.class, () -> service.getPriorityVisitById(1L));
        assertThrows(AccessDeniedException.class, () -> service.createPriorityVisit(createReq("3")));
        PriorityVisitUpdateRequestDTO upd = new PriorityVisitUpdateRequestDTO();
        upd.setStatus("Completed");
        assertThrows(ResourceNotFoundException.class, () -> service.updatePriorityVisit(1L, upd));
        assertThrows(ResourceNotFoundException.class, () -> service.deletePriorityVisit(1L));
        verify(priorityVisitRepository, never()).save(any());
        verify(priorityVisitRepository, never()).delete(any());
    }

    @Test
    void supervisorListOnlyOwnPhcAndExcludesUnknownAsha() {
        authenticateAs(user(20L, "sup_a", "PHC_SUPERVISOR", "PHC_A"));
        when(priorityVisitRepository.findAll()).thenReturn(List.of(visitA, visitB, visitUnknown));

        List<PriorityVisit> result = service.getAllPriorityVisits();

        assertEquals(1, result.size());
        assertEquals(1L, result.get(0).getId());
    }

    @Test
    void supervisorCrossPhcGetUpdateDeleteAre404() {
        authenticateAs(user(20L, "sup_a", "PHC_SUPERVISOR", "PHC_A"));
        when(priorityVisitRepository.findById(2L)).thenReturn(Optional.of(visitB));
        PriorityVisitUpdateRequestDTO upd = new PriorityVisitUpdateRequestDTO();
        upd.setStatus("Completed");

        assertThrows(ResourceNotFoundException.class, () -> service.getPriorityVisitById(2L));
        assertThrows(ResourceNotFoundException.class, () -> service.updatePriorityVisit(2L, upd));
        assertThrows(ResourceNotFoundException.class, () -> service.deletePriorityVisit(2L));
        verify(priorityVisitRepository, never()).save(any());
        verify(priorityVisitRepository, never()).delete(any());
    }

    @Test
    void supervisorCreateForOwnPhcAshaDerivesNameServerSide() {
        authenticateAs(user(20L, "sup_a", "PHC_SUPERVISOR", "PHC_A"));

        PriorityVisit created = service.createPriorityVisit(createReq("3"));

        assertEquals("3", created.getAshaId());
        assertEquals("asha_a Display", created.getAshaName());
        assertEquals("Pending", created.getStatus());
        assertNotNull(created.getAssignedDate());
    }

    @Test
    void supervisorCreateForOtherPhcAshaRejected() {
        authenticateAs(user(20L, "sup_a", "PHC_SUPERVISOR", "PHC_A"));

        assertThrows(IllegalArgumentException.class, () -> service.createPriorityVisit(createReq("4")));
        verify(priorityVisitRepository, never()).save(any());
    }

    @Test
    void createWithNonexistentOrNonAshaIdRejected() {
        authenticateAs(user(1L, "admin_user", "ADMIN", null));
        User supervisor = user(20L, "sup_a", "PHC_SUPERVISOR", "PHC_A");
        lenient().when(userRepository.findById(20L)).thenReturn(Optional.of(supervisor));

        assertThrows(IllegalArgumentException.class, () -> service.createPriorityVisit(createReq("999")));
        assertThrows(IllegalArgumentException.class, () -> service.createPriorityVisit(createReq("20")));
        assertThrows(IllegalArgumentException.class, () -> service.createPriorityVisit(createReq("asha_a")));
        verify(priorityVisitRepository, never()).save(any());
    }

    @Test
    void ashaSeesOnlyOwnVisitsByNumericId() {
        authenticateAs(ashaA);
        when(priorityVisitRepository.findAll()).thenReturn(List.of(visitA, visitB, visitUnknown));
        when(priorityVisitRepository.findById(1L)).thenReturn(Optional.of(visitA));
        when(priorityVisitRepository.findById(2L)).thenReturn(Optional.of(visitB));

        List<PriorityVisit> result = service.getAllPriorityVisits();
        assertEquals(1, result.size());
        assertEquals(1L, result.get(0).getId());
        assertEquals(1L, service.getPriorityVisitById(1L).getId());
        assertThrows(ResourceNotFoundException.class, () -> service.getPriorityVisitById(2L));
    }

    @Test
    void ashaCanUpdateOwnStatusAndNotesOnly() {
        authenticateAs(ashaA);
        when(priorityVisitRepository.findById(1L)).thenReturn(Optional.of(visitA));

        PriorityVisitUpdateRequestDTO ok = new PriorityVisitUpdateRequestDTO();
        ok.setStatus("Completed");
        ok.setNotes("Visited");
        PriorityVisit updated = service.updatePriorityVisit(1L, ok);
        assertEquals("Completed", updated.getStatus());
        assertEquals("Visited", updated.getNotes());

        PriorityVisitUpdateRequestDTO reassign = new PriorityVisitUpdateRequestDTO();
        reassign.setAshaId("4");
        assertThrows(AccessDeniedException.class, () -> service.updatePriorityVisit(1L, reassign));

        PriorityVisitUpdateRequestDTO rename = new PriorityVisitUpdateRequestDTO();
        rename.setPatientName("Tampered");
        assertThrows(AccessDeniedException.class, () -> service.updatePriorityVisit(1L, rename));
        assertEquals("Patient 1", visitA.getPatientName());
        assertEquals("3", visitA.getAshaId());
    }

    @Test
    void ashaCannotCreateOrDelete() {
        authenticateAs(ashaA);
        when(priorityVisitRepository.findById(1L)).thenReturn(Optional.of(visitA));

        assertThrows(AccessDeniedException.class, () -> service.createPriorityVisit(createReq("3")));
        assertThrows(AccessDeniedException.class, () -> service.deletePriorityVisit(1L));
        verify(priorityVisitRepository, never()).delete(any());
    }

    @Test
    void supervisorReassignOnlyWithinOwnPhcAndNameRederived() {
        authenticateAs(user(20L, "sup_a", "PHC_SUPERVISOR", "PHC_A"));
        when(priorityVisitRepository.findById(1L)).thenReturn(Optional.of(visitA));

        PriorityVisitUpdateRequestDTO crossPhc = new PriorityVisitUpdateRequestDTO();
        crossPhc.setAshaId("4");
        assertThrows(IllegalArgumentException.class, () -> service.updatePriorityVisit(1L, crossPhc));
        assertEquals("3", visitA.getAshaId());

        PriorityVisitUpdateRequestDTO spoof = new PriorityVisitUpdateRequestDTO();
        spoof.setAshaName("Spoofed Name");
        spoof.setStatus("Completed");
        PriorityVisit updated = service.updatePriorityVisit(1L, spoof);
        assertEquals("Stored Name", updated.getAshaName());
        assertEquals("Completed", updated.getStatus());
    }

    @Test
    void adminCanAccessAllAndDelete() {
        authenticateAs(user(1L, "admin_user", "ADMIN", null));
        when(priorityVisitRepository.findAll()).thenReturn(List.of(visitA, visitB, visitUnknown));
        when(priorityVisitRepository.findById(2L)).thenReturn(Optional.of(visitB));

        assertEquals(3, service.getAllPriorityVisits().size());
        assertEquals(2L, service.getPriorityVisitById(2L).getId());
        service.deletePriorityVisit(2L);
        verify(priorityVisitRepository).delete(visitB);
    }

    @Test
    void notFoundAndNotYoursBoth404() {
        authenticateAs(user(20L, "sup_a", "PHC_SUPERVISOR", "PHC_A"));
        when(priorityVisitRepository.findById(404L)).thenReturn(Optional.empty());
        when(priorityVisitRepository.findById(2L)).thenReturn(Optional.of(visitB));

        assertThrows(ResourceNotFoundException.class, () -> service.getPriorityVisitById(404L));
        assertThrows(ResourceNotFoundException.class, () -> service.getPriorityVisitById(2L));
    }
}
