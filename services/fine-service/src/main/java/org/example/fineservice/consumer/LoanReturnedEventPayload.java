package org.example.fineservice.consumer;

import java.time.Instant;
import java.util.UUID;

public record LoanReturnedEventPayload(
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
