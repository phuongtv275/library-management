package org.example.circulationservice.dto;

import org.example.circulationservice.entity.Loan;
import org.example.circulationservice.entity.LoanStatus;

import java.time.Instant;
import java.util.UUID;

public record LoanResponse(
        UUID loanId,
        UUID memberId,
        UUID bookId,
        UUID copyId,
        Instant borrowedAt,
        Instant dueDate,
        Instant returnedAt,
        int renewCount,
        LoanStatus status
) {

    public static LoanResponse from(Loan loan) {
        return new LoanResponse(
                loan.getId(),
                loan.getMemberId(),
                loan.getBookId(),
                loan.getCopyId(),
                loan.getBorrowedAt(),
                loan.getDueDate(),
                loan.getReturnedAt(),
                loan.getRenewCount(),
                loan.getStatus()
        );
    }
}
