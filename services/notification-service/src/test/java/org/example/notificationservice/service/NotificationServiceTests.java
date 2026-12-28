package org.example.notificationservice.service;

import org.example.notificationservice.consumer.FineCreatedEventPayload;
import org.example.notificationservice.consumer.LoanReminderEventPayload;
import org.example.notificationservice.dto.NotificationResponse;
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
import java.util.List;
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

    @Test
    void recordsLoanDueSoonAndOverdueNotificationsAndDeduplicates() {
        UUID loanId = UUID.randomUUID();
        UUID memberId = UUID.randomUUID();
        Instant dueDate = Instant.parse("2027-01-08T08:00:00Z");

        LoanReminderEventPayload dueSoon = new LoanReminderEventPayload(
                UUID.randomUUID(), "LOAN_DUE_SOON", FIXED_NOW, loanId, memberId, dueDate
        );
        when(processedEventRepository.existsById(dueSoon.eventId())).thenReturn(false);
        when(notificationRepository.saveAndFlush(any(Notification.class))).thenAnswer(inv -> inv.getArgument(0));

        Notification dueSoonSaved = notificationService
                .recordLoanReminderNotification(dueSoon, NotificationType.LOAN_DUE_SOON, "trace-ds")
                .orElseThrow();
        assertThat(dueSoonSaved.getType()).isEqualTo(NotificationType.LOAN_DUE_SOON);
        assertThat(dueSoonSaved.getReferenceId()).isEqualTo(loanId);
        assertThat(dueSoonSaved.getStatus()).isEqualTo(NotificationStatus.SENT);
        assertThat(dueSoonSaved.getCorrelationId()).isEqualTo("trace-ds");
        assertThat(dueSoonSaved.getMessage()).contains("due soon").contains(loanId.toString());

        LoanReminderEventPayload overdue = new LoanReminderEventPayload(
                UUID.randomUUID(), "LOAN_OVERDUE", FIXED_NOW, loanId, memberId, dueDate
        );
        when(processedEventRepository.existsById(overdue.eventId())).thenReturn(false);

        Notification overdueSaved = notificationService
                .recordLoanReminderNotification(overdue, NotificationType.LOAN_OVERDUE, "trace-od")
                .orElseThrow();
        assertThat(overdueSaved.getType()).isEqualTo(NotificationType.LOAN_OVERDUE);
        assertThat(overdueSaved.getMessage()).contains("overdue").contains(loanId.toString());

        when(processedEventRepository.existsById(overdue.eventId())).thenReturn(true);
        assertThat(notificationService
                .recordLoanReminderNotification(overdue, NotificationType.LOAN_OVERDUE, "trace-od"))
                .isEmpty();
    }

    @Test
    void listsNotificationsByMemberOrderedByCreatedAtDesc() {
        UUID memberId = UUID.randomUUID();
        Notification notification = Notification.builder()
                .id(UUID.randomUUID())
                .memberId(memberId)
                .type(NotificationType.LOAN_DUE_SOON)
                .referenceId(UUID.randomUUID())
                .message("Reminder message")
                .status(NotificationStatus.SENT)
                .correlationId("trace-list-1")
                .createdAt(FIXED_NOW)
                .build();
        when(notificationRepository.findByMemberIdOrderByCreatedAtDesc(memberId)).thenReturn(List.of(notification));

        List<NotificationResponse> responses = notificationService.getNotificationsByMember(memberId);

        assertThat(responses).hasSize(1);
        assertThat(responses.get(0).id()).isEqualTo(notification.getId());
        assertThat(responses.get(0).type()).isEqualTo(NotificationType.LOAN_DUE_SOON);
        assertThat(responses.get(0).correlationId()).isEqualTo("trace-list-1");
    }
}
