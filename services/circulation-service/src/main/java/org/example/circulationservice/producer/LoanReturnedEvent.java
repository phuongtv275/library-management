package org.example.circulationservice.producer;

import java.time.Instant;
import java.util.UUID;

public record LoanReturnedEvent(
        UUID eventId,
        String eventType,
        Instant occurredAt,
        UUID loanId,
        UUID memberId,
        UUID copyId,
        Instant dueDate,
        Instant returnedAt
) {
}
