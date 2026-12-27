package org.example.circulationservice.dto;

import java.time.Instant;

public record ReturnLoanRequest(Instant simulatedReturnedAt) {
}
