package org.example.notificationservice.dto;

import org.example.notificationservice.entity.Notification;
import org.example.notificationservice.entity.NotificationStatus;
import org.example.notificationservice.entity.NotificationType;

import java.time.Instant;
import java.util.UUID;

public record NotificationResponse(
        UUID id,
        UUID memberId,
        NotificationType type,
        UUID referenceId,
        String message,
        NotificationStatus status,
        String correlationId,
        Instant createdAt
) {

    public static NotificationResponse from(Notification notification) {
        return new NotificationResponse(
                notification.getId(),
                notification.getMemberId(),
                notification.getType(),
                notification.getReferenceId(),
                notification.getMessage(),
                notification.getStatus(),
                notification.getCorrelationId(),
                notification.getCreatedAt()
        );
    }
}
