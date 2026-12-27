package org.example.notificationservice.consumer;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record FineCreatedEventPayload(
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
