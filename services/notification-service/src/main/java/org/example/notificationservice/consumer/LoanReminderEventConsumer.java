package org.example.notificationservice.consumer;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.example.notificationservice.entity.NotificationType;
import org.example.notificationservice.service.NotificationService;
import org.example.observability.CorrelationIdConstants;
import org.slf4j.MDC;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;

@Slf4j
@Component
@RequiredArgsConstructor
public class LoanReminderEventConsumer {

    private static final String EVENT_TYPE_DUE_SOON = "LOAN_DUE_SOON";
    private static final String EVENT_TYPE_OVERDUE = "LOAN_OVERDUE";

    private final NotificationService notificationService;
    private final ObjectMapper objectMapper;

    @KafkaListener(
            topics = "${notification.kafka.topics.loan-due-soon:library.loan.due-soon}",
            groupId = "${notification.kafka.consumer-group:notification-service-group}",
            containerFactory = "reminderKafkaListenerContainerFactory"
    )
    public void consumeDueSoon(ConsumerRecord<String, String> record, Acknowledgment acknowledgment) {
        handleReminder(record, acknowledgment, EVENT_TYPE_DUE_SOON, NotificationType.LOAN_DUE_SOON);
    }

    @KafkaListener(
            topics = "${notification.kafka.topics.loan-overdue:library.loan.overdue}",
            groupId = "${notification.kafka.consumer-group:notification-service-group}",
            containerFactory = "reminderKafkaListenerContainerFactory"
    )
    public void consumeOverdue(ConsumerRecord<String, String> record, Acknowledgment acknowledgment) {
        handleReminder(record, acknowledgment, EVENT_TYPE_OVERDUE, NotificationType.LOAN_OVERDUE);
    }

    private void handleReminder(
            ConsumerRecord<String, String> record,
            Acknowledgment acknowledgment,
            String expectedEventType,
            NotificationType type
    ) {
        String incomingCorrId = extractHeader(record, CorrelationIdConstants.CORRELATION_ID_HEADER);
        String correlationId = CorrelationIdConstants.resolveOrGenerate(incomingCorrId);
        MDC.put(CorrelationIdConstants.CORRELATION_ID_MDC_KEY, correlationId);
        try {
            LoanReminderEventPayload payload = objectMapper.readValue(record.value(), LoanReminderEventPayload.class);
            validatePayload(payload, expectedEventType);
            log.info("Consumed {} event topic={} eventId={} loanId={} partition={} offset={}",
                    expectedEventType, record.topic(), payload.eventId(), payload.loanId(),
                    record.partition(), record.offset());

            notificationService.recordLoanReminderNotification(payload, type, correlationId);
            if (acknowledgment != null) {
                acknowledgment.acknowledge();
            }
        } catch (Exception ex) {
            log.error("Failed to process {} record topic={} partition={} offset={}",
                    expectedEventType, record.topic(), record.partition(), record.offset(), ex);
            throw new IllegalStateException("Error processing " + expectedEventType + " message", ex);
        } finally {
            MDC.remove(CorrelationIdConstants.CORRELATION_ID_MDC_KEY);
        }
    }

    private void validatePayload(LoanReminderEventPayload payload, String expectedEventType) {
        if (payload == null
                || payload.eventId() == null
                || !expectedEventType.equals(payload.eventType())
                || payload.loanId() == null
                || payload.memberId() == null
                || payload.dueDate() == null) {
            throw new IllegalArgumentException("Invalid " + expectedEventType + " event envelope");
        }
    }

    private String extractHeader(ConsumerRecord<String, String> record, String headerName) {
        Header header = record.headers().lastHeader(headerName);
        if (header == null || header.value() == null) {
            return null;
        }
        return new String(header.value(), StandardCharsets.UTF_8);
    }
}
