package org.example.fineservice.consumer;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.example.fineservice.service.FineService;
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
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class LoanReturnedEventConsumerTests {

    @Mock
    private FineService fineService;

    @Mock
    private Acknowledgment acknowledgment;

    @Test
    void setsAndClearsCorrelationIdInMdcAndAcknowledges() {
        LoanReturnedEventConsumer consumer = new LoanReturnedEventConsumer(fineService, new ObjectMapper());
        String json = """
                {
                  "eventId": "%s",
                  "eventType": "LOAN_RETURNED",
                  "occurredAt": "2027-01-06T09:00:00Z",
                  "loanId": "%s",
                  "memberId": "%s",
                  "copyId": "%s",
                  "dueDate": "2027-01-03T08:00:00Z",
                  "returnedAt": "2027-01-06T09:00:00Z"
                }
                """.formatted(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());

        ConsumerRecord<String, String> record = new ConsumerRecord<>("library.loan.returned", 0, 1L, "loan-1", json);
        record.headers().add(CorrelationIdConstants.CORRELATION_ID_HEADER, "trace-f4-1".getBytes(StandardCharsets.UTF_8));

        doAnswer(inv -> {
            assertThat(MDC.get(CorrelationIdConstants.CORRELATION_ID_MDC_KEY)).isEqualTo("trace-f4-1");
            return Optional.empty();
        }).when(fineService).processLoanReturned(any(LoanReturnedEventPayload.class));

        consumer.consume(record, acknowledgment);

        assertThat(MDC.get(CorrelationIdConstants.CORRELATION_ID_MDC_KEY)).isNull();
        verify(acknowledgment).acknowledge();
    }

    @Test
    void throwsOnInvalidPayloadAndStillClearsMdc() {
        LoanReturnedEventConsumer consumer = new LoanReturnedEventConsumer(fineService, new ObjectMapper());
        ConsumerRecord<String, String> record = new ConsumerRecord<>(
                "library.loan.returned", 0, 2L, "loan-bad", "{\"eventType\":\"WRONG\"}"
        );
        record.headers().add(CorrelationIdConstants.CORRELATION_ID_HEADER, "trace-bad".getBytes(StandardCharsets.UTF_8));

        assertThatThrownBy(() -> consumer.consume(record, acknowledgment))
                .isInstanceOf(IllegalStateException.class);
        assertThat(MDC.get(CorrelationIdConstants.CORRELATION_ID_MDC_KEY)).isNull();
    }
}
