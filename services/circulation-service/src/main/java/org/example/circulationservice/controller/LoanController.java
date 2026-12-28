package org.example.circulationservice.controller;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.example.circulationservice.dto.CreateLoanRequest;
import org.example.circulationservice.dto.LoanCreationResult;
import org.example.circulationservice.dto.LoanResponse;
import org.example.circulationservice.dto.ReminderTriggerResponse;
import org.example.circulationservice.dto.ReturnLoanRequest;
import org.example.circulationservice.service.LoanService;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/loans")
@RequiredArgsConstructor
public class LoanController {

    private final LoanService loanService;

    @PostMapping
    public ResponseEntity<String> createLoan(
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody CreateLoanRequest request
    ) {
        LoanCreationResult result = loanService.createLoan(idempotencyKey, request);
        MediaType contentType = result.problemResponse()
                ? MediaType.APPLICATION_PROBLEM_JSON
                : MediaType.APPLICATION_JSON;
        return ResponseEntity.status(result.statusCode())
                .contentType(contentType)
                .body(result.responseBody());
    }

    @PutMapping("/{loanId}/renew")
    public ResponseEntity<LoanResponse> renewLoan(@PathVariable UUID loanId) {
        return ResponseEntity.ok(loanService.renewLoan(loanId));
    }

    @PostMapping("/{loanId}/return")
    public ResponseEntity<LoanResponse> returnLoan(
            @PathVariable UUID loanId,
            @RequestBody(required = false) ReturnLoanRequest request
    ) {
        return ResponseEntity.ok(loanService.returnLoan(loanId, request));
    }

    @PostMapping("/trigger-due-reminders")
    public ResponseEntity<ReminderTriggerResponse> triggerDueReminders(
            @RequestParam(defaultValue = "2") int withinDays
    ) {
        return ResponseEntity.accepted().body(loanService.triggerDueReminders(withinDays));
    }

    @GetMapping
    public ResponseEntity<List<LoanResponse>> getLoansByMember(@RequestParam UUID memberId) {
        return ResponseEntity.ok(loanService.getLoansByMember(memberId));
    }
}
