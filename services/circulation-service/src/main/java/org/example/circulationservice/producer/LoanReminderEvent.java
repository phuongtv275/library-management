package org.example.circulationservice.producer;

import java.time.Instant;
import java.util.UUID;

public record LoanReminderEvent(
        UUID eventId,
        String eventType,
        Instant occurredAt,
        UUID loanId,
        UUID memberId,
        Instant dueDate
) {
}
