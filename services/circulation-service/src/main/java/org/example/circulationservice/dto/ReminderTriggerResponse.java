package org.example.circulationservice.dto;

import java.time.Instant;

public record ReminderTriggerResponse(
        int withinDays,
        int dueSoonPublished,
        int overduePublished,
        Instant triggeredAt
) {
}
