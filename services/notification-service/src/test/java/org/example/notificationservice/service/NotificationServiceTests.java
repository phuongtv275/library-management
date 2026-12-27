package org.example.notificationservice.service;

import org.example.notificationservice.consumer.FineCreatedEventPayload;
import org.example.notificationservice.entity.Notification;
import org.example.notificationservice.entity.NotificationStatus;
import org.example.notificationservice.entity.NotificationType;
import org.example.notificationservice.repository.NotificationRepository;
import org.example.notificationservice.repository.ProcessedEventRepository;
import org.example.notificationservice.service.impl.NotificationServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NotificationServiceTests {

    private static final Instant FIXED_NOW = Instant.parse("2027-01-06T09:00:01Z");

    @Mock
    private NotificationRepository notificationRepository;

    @Mock
    private ProcessedEventRepository processedEventRepository;

    private NotificationService notificationService;

    @BeforeEach
    void setUp() {
        notificationService = new NotificationServiceImpl(
                notificationRepository,
                processedEventRepository,
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC)
        );
    }

    @Test
    void recordsFineNotificationWithCorrelationId() {
        FineCreatedEventPayload payload = new FineCreatedEventPayload(
                UUID.randomUUID(),
                "FINE_CREATED",
                FIXED_NOW,
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                3,
                new BigDecimal("15000.00"),
                "VND"
        );
        when(processedEventRepository.existsById(payload.eventId())).thenReturn(false);
        when(notificationRepository.saveAndFlush(any(Notification.class))).thenAnswer(inv -> inv.getArgument(0));

        Optional<Notification> result = notificationService.recordFineNotification(payload, "trace-f4-001");

        assertThat(result).isPresent();
        Notification saved = result.get();
        assertThat(saved.getType()).isEqualTo(NotificationType.FINE_CREATED);
        assertThat(saved.getStatus()).isEqualTo(NotificationStatus.SENT);
        assertThat(saved.getReferenceId()).isEqualTo(payload.fineId());
        assertThat(saved.getCorrelationId()).isEqualTo("trace-f4-001");
        assertThat(saved.getMessage()).contains("15000.00 VND").contains("3 day(s) late");
    }

    @Test
    void skipsDuplicateFineCreatedEvent() {
        UUID eventId = UUID.randomUUID();
        FineCreatedEventPayload payload = new FineCreatedEventPayload(
                eventId, "FINE_CREATED", FIXED_NOW, UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), 3, new BigDecimal("15000.00"), "VND"
        );
        when(processedEventRepository.existsById(eventId)).thenReturn(true);

        assertThat(notificationService.recordFineNotification(payload, "trace-dup")).isEmpty();
        verifyNoInteractions(notificationRepository);
    }
}
