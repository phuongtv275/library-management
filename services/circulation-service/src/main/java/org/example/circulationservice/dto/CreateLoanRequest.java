package org.example.circulationservice.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import java.util.UUID;

public record CreateLoanRequest(
        @NotNull(message = "memberId is required")
        UUID memberId,

        @NotNull(message = "bookId is required")
        UUID bookId,

        @Min(value = 1, message = "loanDays must be at least 1")
        @Max(value = 30, message = "loanDays must not exceed 30")
        Integer loanDays
) {
}
