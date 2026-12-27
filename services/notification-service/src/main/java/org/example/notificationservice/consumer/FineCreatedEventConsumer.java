package org.example.notificationservice.consumer;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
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
public class FineCreatedEventConsumer {

    private static final String EXPECTED_EVENT_TYPE = "FINE_CREATED";

    private final NotificationService notificationService;
    private final ObjectMapper objectMapper;

    @KafkaListener(
            topics = "${notification.kafka.topics.fine-created:library.fine.created}",
            groupId = "${notification.kafka.consumer-group:notification-service-group}",
            containerFactory = "kafkaListenerContainerFactory"
    )
    public void consume(ConsumerRecord<String, String> record, Acknowledgment acknowledgment) {
        String incomingCorrId = extractHeader(record, CorrelationIdConstants.CORRELATION_ID_HEADER);
        String correlationId = CorrelationIdConstants.resolveOrGenerate(incomingCorrId);
        MDC.put(CorrelationIdConstants.CORRELATION_ID_MDC_KEY, correlationId);
        try {
            FineCreatedEventPayload payload = objectMapper.readValue(record.value(), FineCreatedEventPayload.class);
            validatePayload(payload);
            log.info("Consumed FINE_CREATED event topic={} eventId={} fineId={} loanId={} partition={} offset={}",
                    record.topic(), payload.eventId(), payload.fineId(), payload.loanId(),
                    record.partition(), record.offset());

            notificationService.recordFineNotification(payload, correlationId);
            if (acknowledgment != null) {
                acknowledgment.acknowledge();
            }
        } catch (Exception ex) {
            log.error("Failed to process FINE_CREATED record topic={} partition={} offset={}",
                    record.topic(), record.partition(), record.offset(), ex);
            throw new IllegalStateException("Error processing FINE_CREATED message", ex);
        } finally {
            MDC.remove(CorrelationIdConstants.CORRELATION_ID_MDC_KEY);
        }
    }

    private void validatePayload(FineCreatedEventPayload payload) {
        if (payload == null
                || payload.eventId() == null
                || !EXPECTED_EVENT_TYPE.equals(payload.eventType())
                || payload.fineId() == null
                || payload.loanId() == null
                || payload.memberId() == null
                || payload.amount() == null) {
            throw new IllegalArgumentException("Invalid FINE_CREATED event envelope");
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
