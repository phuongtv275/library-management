package org.example.fineservice.controller;

import lombok.RequiredArgsConstructor;
import org.example.fineservice.dto.FineResponse;
import org.example.fineservice.service.FineService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/fines")
@RequiredArgsConstructor
public class FineController {

    private final FineService fineService;

    @GetMapping
    public ResponseEntity<List<FineResponse>> getFinesByMember(@RequestParam UUID memberId) {
        return ResponseEntity.ok(fineService.getFinesByMember(memberId));
    }

    @PostMapping("/{fineId}/pay")
    public ResponseEntity<FineResponse> payFine(@PathVariable UUID fineId) {
        return ResponseEntity.ok(fineService.payFine(fineId));
    }
}
