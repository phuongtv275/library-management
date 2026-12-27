package org.example.fineservice.producer;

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
import java.util.concurrent.TimeUnit;

@Slf4j
@Component
@RequiredArgsConstructor
public class FineEventProducer {

    private static final long SEND_TIMEOUT_SECONDS = 5L;

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;

    @Value("${fine.kafka.topics.fine-created:library.fine.created}")
    private String fineCreatedTopic;

    public void publishFineCreated(FineCreatedEvent event) {
        String payload = objectMapper.writeValueAsString(event);
        String correlationId = CorrelationIdConstants.resolveOrGenerate(
                MDC.get(CorrelationIdConstants.CORRELATION_ID_MDC_KEY)
        );

        ProducerRecord<String, String> record = new ProducerRecord<>(
                fineCreatedTopic,
                event.loanId().toString(),
                payload
        );
        record.headers().add(
                CorrelationIdConstants.CORRELATION_ID_HEADER,
                correlationId.getBytes(StandardCharsets.UTF_8)
        );
        record.headers().add(
                CorrelationIdConstants.EVENT_ID_HEADER,
                event.eventId().toString().getBytes(StandardCharsets.UTF_8)
        );

        try {
            kafkaTemplate.send(record).get(SEND_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            log.info("Published FINE_CREATED event topic={} eventId={} fineId={} loanId={}",
                    fineCreatedTopic, event.eventId(), event.fineId(), event.loanId());
        } catch (Exception ex) {
            if (ex instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw new IllegalStateException("Failed to publish FINE_CREATED event for fineId=" + event.fineId(), ex);
        }
    }
}
