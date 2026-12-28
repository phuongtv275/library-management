package org.example.notificationservice.service;

import org.example.notificationservice.consumer.FineCreatedEventPayload;
import org.example.notificationservice.consumer.LoanReminderEventPayload;
import org.example.notificationservice.dto.NotificationResponse;
import org.example.notificationservice.entity.Notification;
import org.example.notificationservice.entity.NotificationType;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface NotificationService {

    Optional<Notification> recordFineNotification(FineCreatedEventPayload event, String correlationId);

    Optional<Notification> recordLoanReminderNotification(
            LoanReminderEventPayload event,
            NotificationType type,
            String correlationId
    );

    List<NotificationResponse> getNotificationsByMember(UUID memberId);
}
