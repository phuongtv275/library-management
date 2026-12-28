package org.example.circulationservice.service;

import org.example.circulationservice.dto.CreateLoanRequest;
import org.example.circulationservice.dto.LoanCreationResult;
import org.example.circulationservice.dto.LoanResponse;
import org.example.circulationservice.dto.ReminderTriggerResponse;
import org.example.circulationservice.dto.ReturnLoanRequest;

import java.util.List;
import java.util.UUID;

public interface LoanService {

    LoanCreationResult createLoan(String idempotencyKey, CreateLoanRequest request);

    LoanResponse renewLoan(UUID loanId);

    LoanResponse returnLoan(UUID loanId, ReturnLoanRequest request);

    ReminderTriggerResponse triggerDueReminders(int withinDays);

    List<LoanResponse> getLoansByMember(UUID memberId);
}
