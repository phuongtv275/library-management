package org.example.circulationservice.producer;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.example.observability.CorrelationIdConstants;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Slf4j
@Component
@RequiredArgsConstructor
public class LoanEventProducer {

    private static final long SEND_TIMEOUT_SECONDS = 5L;

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;

    @Value("${circulation.kafka.topics.loan-returned:library.loan.returned}")
    private String loanReturnedTopic;

    @Value("${circulation.kafka.topics.loan-due-soon:library.loan.due-soon}")
    private String loanDueSoonTopic;

    @Value("${circulation.kafka.topics.loan-overdue:library.loan.overdue}")
    private String loanOverdueTopic;

    public void publishLoanReturned(LoanReturnedEvent event) {
        publish(loanReturnedTopic, event.loanId().toString(), event.eventId(), event.eventType(), event);
    }

    public void publishLoanDueSoon(LoanReminderEvent event) {
        publish(loanDueSoonTopic, event.loanId().toString(), event.eventId(), event.eventType(), event);
    }

    public void publishLoanOverdue(LoanReminderEvent event) {
        publish(loanOverdueTopic, event.loanId().toString(), event.eventId(), event.eventType(), event);
    }

    private void publish(String topic, String key, UUID eventId, String eventType, Object event) {
        String payload = objectMapper.writeValueAsString(event);
        String correlationId = CorrelationIdConstants.resolveOrGenerate(
                MDC.get(CorrelationIdConstants.CORRELATION_ID_MDC_KEY)
        );

        ProducerRecord<String, String> record = new ProducerRecord<>(topic, key, payload);
        record.headers().add(
                CorrelationIdConstants.CORRELATION_ID_HEADER,
                correlationId.getBytes(StandardCharsets.UTF_8)
        );
        record.headers().add(
                CorrelationIdConstants.EVENT_ID_HEADER,
                eventId.toString().getBytes(StandardCharsets.UTF_8)
        );

        try {
            kafkaTemplate.send(record).get(SEND_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            log.info("Published {} event topic={} eventId={} loanId={}", eventType, topic, eventId, key);
        } catch (Exception ex) {
            if (ex instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw new IllegalStateException("Failed to publish " + eventType + " event for loanId=" + key, ex);
        }
    }
}
