package org.example.fineservice.producer;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record FineCreatedEvent(
        UUID eventId,
        String eventType,
        Instant occurredAt,
        UUID fineId,
        UUID loanId,
        UUID memberId,
        int overdueDays,
        BigDecimal amount,
        String currency
) {
}
