package org.example.notificationservice.consumer;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.example.notificationservice.service.NotificationService;
import org.example.observability.CorrelationIdConstants;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.MDC;
import org.springframework.kafka.support.Acknowledgment;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class FineCreatedEventConsumerTests {

    @Mock
    private NotificationService notificationService;

    @Mock
    private Acknowledgment acknowledgment;

    @Test
    void setsAndClearsCorrelationIdInMdcAndAcknowledges() {
        FineCreatedEventConsumer consumer = new FineCreatedEventConsumer(notificationService, new ObjectMapper());
        String json = """
                {
                  "eventId": "%s",
                  "eventType": "FINE_CREATED",
                  "occurredAt": "2027-01-06T09:00:01Z",
                  "fineId": "%s",
                  "loanId": "%s",
                  "memberId": "%s",
                  "overdueDays": 3,
                  "amount": 15000.00,
                  "currency": "VND"
                }
                """.formatted(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());

        ConsumerRecord<String, String> record = new ConsumerRecord<>("library.fine.created", 0, 1L, "loan-1", json);
        record.headers().add(CorrelationIdConstants.CORRELATION_ID_HEADER, "trace-f4-001".getBytes(StandardCharsets.UTF_8));

        doAnswer(inv -> {
            assertThat(MDC.get(CorrelationIdConstants.CORRELATION_ID_MDC_KEY)).isEqualTo("trace-f4-001");
            return Optional.empty();
        }).when(notificationService).recordFineNotification(any(FineCreatedEventPayload.class), eq("trace-f4-001"));

        consumer.consume(record, acknowledgment);

        assertThat(MDC.get(CorrelationIdConstants.CORRELATION_ID_MDC_KEY)).isNull();
        verify(acknowledgment).acknowledge();
    }

    @Test
    void throwsOnInvalidPayloadAndClearsMdc() {
        FineCreatedEventConsumer consumer = new FineCreatedEventConsumer(notificationService, new ObjectMapper());
        ConsumerRecord<String, String> record = new ConsumerRecord<>(
                "library.fine.created", 0, 2L, "loan-bad", "{\"eventType\":\"WRONG\"}"
        );
        record.headers().add(CorrelationIdConstants.CORRELATION_ID_HEADER, "trace-bad".getBytes(StandardCharsets.UTF_8));

        assertThatThrownBy(() -> consumer.consume(record, acknowledgment))
                .isInstanceOf(IllegalStateException.class);
        assertThat(MDC.get(CorrelationIdConstants.CORRELATION_ID_MDC_KEY)).isNull();
    }
}
