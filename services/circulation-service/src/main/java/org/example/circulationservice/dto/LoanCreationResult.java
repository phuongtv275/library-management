package org.example.circulationservice.dto;

public record LoanCreationResult(
        int statusCode,
        String responseBody,
        boolean problemResponse
) {
}
