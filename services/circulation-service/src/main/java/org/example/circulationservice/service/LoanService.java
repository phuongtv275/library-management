package org.example.circulationservice.service;

import org.example.circulationservice.dto.CreateLoanRequest;
import org.example.circulationservice.dto.LoanCreationResult;
import org.example.circulationservice.dto.LoanResponse;

import java.util.List;
import java.util.UUID;

public interface LoanService {

    LoanCreationResult createLoan(String idempotencyKey, CreateLoanRequest request);

    List<LoanResponse> getLoansByMember(UUID memberId);
}
