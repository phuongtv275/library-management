package org.example.notificationservice.service.impl;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.notificationservice.consumer.FineCreatedEventPayload;
import org.example.notificationservice.consumer.LoanReminderEventPayload;
import org.example.notificationservice.dto.NotificationResponse;
import org.example.notificationservice.entity.Notification;
import org.example.notificationservice.entity.NotificationStatus;
import org.example.notificationservice.entity.NotificationType;
import org.example.notificationservice.entity.ProcessedEvent;
import org.example.notificationservice.repository.NotificationRepository;
import org.example.notificationservice.repository.ProcessedEventRepository;
import org.example.notificationservice.service.NotificationService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class NotificationServiceImpl implements NotificationService {

    private final NotificationRepository notificationRepository;
    private final ProcessedEventRepository processedEventRepository;
    private final Clock clock;

    @Override
    @Transactional
    public Optional<Notification> recordFineNotification(FineCreatedEventPayload event, String correlationId) {
        if (processedEventRepository.existsById(event.eventId())) {
            log.info("Skipping duplicate FINE_CREATED eventId={} fineId={}", event.eventId(), event.fineId());
            return Optional.empty();
        }

        Instant now = Instant.now(clock);
        processedEventRepository.saveAndFlush(ProcessedEvent.builder()
                .eventId(event.eventId())
                .processedAt(now)
                .build());

        String currency = event.currency() != null && !event.currency().isBlank() ? event.currency() : "VND";
        String message = "Overdue fine of " + event.amount().toPlainString() + " " + currency
                + " (" + event.overdueDays() + " day(s) late) recorded for loan " + event.loanId() + ".";

        Notification notification = Notification.builder()
                .id(UUID.randomUUID())
                .memberId(event.memberId())
                .type(NotificationType.FINE_CREATED)
                .referenceId(event.fineId())
                .message(message)
                .status(NotificationStatus.SENT)
                .correlationId(correlationId)
                .createdAt(now)
                .build();

        Notification saved = notificationRepository.saveAndFlush(notification);
        log.info("Recorded FINE_CREATED notification id={} memberId={} fineId={} correlationId={}",
                saved.getId(), saved.getMemberId(), saved.getReferenceId(), saved.getCorrelationId());
        return Optional.of(saved);
    }

    @Override
    @Transactional
    public Optional<Notification> recordLoanReminderNotification(
            LoanReminderEventPayload event,
            NotificationType type,
            String correlationId
    ) {
        if (processedEventRepository.existsById(event.eventId())) {
            log.info("Skipping duplicate {} eventId={} loanId={}", type, event.eventId(), event.loanId());
            return Optional.empty();
        }

        Instant now = Instant.now(clock);
        processedEventRepository.saveAndFlush(ProcessedEvent.builder()
                .eventId(event.eventId())
                .processedAt(now)
                .build());

        String message = switch (type) {
            case LOAN_DUE_SOON -> "Reminder: loan " + event.loanId() + " is due soon on " + event.dueDate() + ".";
            case LOAN_OVERDUE -> "Alert: loan " + event.loanId()
                    + " is overdue (was due on " + event.dueDate() + "). Please return it as soon as possible.";
            default -> throw new IllegalArgumentException("Unsupported reminder notification type: " + type);
        };

        Notification notification = Notification.builder()
                .id(UUID.randomUUID())
                .memberId(event.memberId())
                .type(type)
                .referenceId(event.loanId())
                .message(message)
                .status(NotificationStatus.SENT)
                .correlationId(correlationId)
                .createdAt(now)
                .build();

        Notification saved = notificationRepository.saveAndFlush(notification);
        log.info("Recorded {} notification id={} memberId={} loanId={} correlationId={}",
                type, saved.getId(), saved.getMemberId(), saved.getReferenceId(), saved.getCorrelationId());
        return Optional.of(saved);
    }

    @Override
    @Transactional(readOnly = true)
    public List<NotificationResponse> getNotificationsByMember(UUID memberId) {
        return notificationRepository.findByMemberIdOrderByCreatedAtDesc(memberId).stream()
                .map(NotificationResponse::from)
                .toList();
    }
}
