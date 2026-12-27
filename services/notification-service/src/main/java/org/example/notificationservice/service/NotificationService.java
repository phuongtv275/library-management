package org.example.notificationservice.service;

import org.example.notificationservice.consumer.FineCreatedEventPayload;
import org.example.notificationservice.entity.Notification;

import java.util.Optional;

public interface NotificationService {

    Optional<Notification> recordFineNotification(FineCreatedEventPayload event, String correlationId);
}
