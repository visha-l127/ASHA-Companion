package com.ashacompanion.controller;

import com.ashacompanion.dto.PriorityVisitCreateRequestDTO;
import com.ashacompanion.dto.PriorityVisitUpdateRequestDTO;
import com.ashacompanion.entity.PriorityVisit;
import com.ashacompanion.service.PriorityVisitService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/priority-visits")
public class PriorityVisitController {

    @Autowired
    private PriorityVisitService priorityVisitService;

    @GetMapping
    public ResponseEntity<List<PriorityVisit>> getAllPriorityVisits() {
        return ResponseEntity.ok(priorityVisitService.getAllPriorityVisits());
    }

    @GetMapping("/{id}")
    public ResponseEntity<PriorityVisit> getPriorityVisitById(@PathVariable Long id) {
        return ResponseEntity.ok(priorityVisitService.getPriorityVisitById(id));
    }

    @PostMapping
    public ResponseEntity<PriorityVisit> createPriorityVisit(
            @Valid @RequestBody PriorityVisitCreateRequestDTO request) {
        PriorityVisit created = priorityVisitService.createPriorityVisit(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @PutMapping("/{id}")
    public ResponseEntity<PriorityVisit> updatePriorityVisit(
            @PathVariable Long id,
            @Valid @RequestBody PriorityVisitUpdateRequestDTO request) {
        PriorityVisit updated = priorityVisitService.updatePriorityVisit(id, request);
        return ResponseEntity.ok(updated);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deletePriorityVisit(@PathVariable Long id) {
        priorityVisitService.deletePriorityVisit(id);
        return ResponseEntity.noContent().build();
    }
}
