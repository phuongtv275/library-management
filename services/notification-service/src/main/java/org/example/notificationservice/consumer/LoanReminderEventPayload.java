package org.example.notificationservice.consumer;

import java.time.Instant;
import java.util.UUID;

public record LoanReminderEventPayload(
        UUID eventId,
        String eventType,
        Instant occurredAt,
        UUID loanId,
        UUID memberId,
        Instant dueDate
) {
}
