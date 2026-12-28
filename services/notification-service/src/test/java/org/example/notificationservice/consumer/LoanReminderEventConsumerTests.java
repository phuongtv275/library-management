package org.example.notificationservice.consumer;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.example.notificationservice.entity.NotificationType;
import org.example.notificationservice.service.NotificationService;
import org.example.observability.CorrelationIdConstants;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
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
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class LoanReminderEventConsumerTests {

    @Mock
    private NotificationService notificationService;

    @Mock
    private Acknowledgment acknowledgment;

    @AfterEach
    void tearDown() {
        MDC.clear();
    }

    @Test
    void consumesDueSoonEventPropagatesCorrelationIdAcknowledgesAndCleansMdc() {
        LoanReminderEventConsumer consumer = new LoanReminderEventConsumer(notificationService, new ObjectMapper());
        UUID eventId = UUID.randomUUID();
        UUID loanId = UUID.randomUUID();
        UUID memberId = UUID.randomUUID();
        String json = """
                {
                  "eventId": "%s",
                  "eventType": "LOAN_DUE_SOON",
                  "occurredAt": "2027-01-01T08:00:00Z",
                  "loanId": "%s",
                  "memberId": "%s",
                  "dueDate": "2027-01-03T08:00:00Z"
                }
                """.formatted(eventId, loanId, memberId);
        ConsumerRecord<String, String> record = new ConsumerRecord<>("library.loan.due-soon", 0, 1L, loanId.toString(), json);
        record.headers().add(
                CorrelationIdConstants.CORRELATION_ID_HEADER,
                "trace-f5-due-soon".getBytes(StandardCharsets.UTF_8)
        );
        doAnswer(inv -> {
            assertThat(MDC.get(CorrelationIdConstants.CORRELATION_ID_MDC_KEY)).isEqualTo("trace-f5-due-soon");
            return Optional.empty();
        }).when(notificationService).recordLoanReminderNotification(
                any(LoanReminderEventPayload.class),
                eq(NotificationType.LOAN_DUE_SOON),
                eq("trace-f5-due-soon")
        );

        consumer.consumeDueSoon(record, acknowledgment);

        ArgumentCaptor<LoanReminderEventPayload> captor = ArgumentCaptor.forClass(LoanReminderEventPayload.class);
        verify(notificationService).recordLoanReminderNotification(
                captor.capture(),
                eq(NotificationType.LOAN_DUE_SOON),
                eq("trace-f5-due-soon")
        );
        assertThat(captor.getValue().loanId()).isEqualTo(loanId);
        verify(acknowledgment).acknowledge();
        assertThat(MDC.get(CorrelationIdConstants.CORRELATION_ID_MDC_KEY)).isNull();
    }

    @Test
    void consumesOverdueEventAndCleansMdc() {
        LoanReminderEventConsumer consumer = new LoanReminderEventConsumer(notificationService, new ObjectMapper());
        UUID eventId = UUID.randomUUID();
        UUID loanId = UUID.randomUUID();
        UUID memberId = UUID.randomUUID();
        String json = """
                {
                  "eventId": "%s",
                  "eventType": "LOAN_OVERDUE",
                  "occurredAt": "2027-01-05T08:00:00Z",
                  "loanId": "%s",
                  "memberId": "%s",
                  "dueDate": "2027-01-03T08:00:00Z"
                }
                """.formatted(eventId, loanId, memberId);
        ConsumerRecord<String, String> record = new ConsumerRecord<>("library.loan.overdue", 0, 2L, loanId.toString(), json);
        record.headers().add(
                CorrelationIdConstants.CORRELATION_ID_HEADER,
                "trace-f5-overdue".getBytes(StandardCharsets.UTF_8)
        );

        consumer.consumeOverdue(record, acknowledgment);

        verify(notificationService).recordLoanReminderNotification(
                any(LoanReminderEventPayload.class),
                eq(NotificationType.LOAN_OVERDUE),
                eq("trace-f5-overdue")
        );
        verify(acknowledgment).acknowledge();
        assertThat(MDC.get(CorrelationIdConstants.CORRELATION_ID_MDC_KEY)).isNull();
    }

    @Test
    void rejectsInvalidEnvelopeWithoutAcknowledgingAndStillCleansMdc() {
        LoanReminderEventConsumer consumer = new LoanReminderEventConsumer(notificationService, new ObjectMapper());
        String badJson = """
                {
                  "eventId": "%s",
                  "eventType": "LOAN_DUE_SOON",
                  "occurredAt": "2027-01-05T08:00:00Z",
                  "loanId": null,
                  "memberId": "%s",
                  "dueDate": "2027-01-03T08:00:00Z"
                }
                """.formatted(UUID.randomUUID(), UUID.randomUUID());
        ConsumerRecord<String, String> record = new ConsumerRecord<>("library.loan.overdue", 0, 3L, "bad", badJson);
        record.headers().add(
                CorrelationIdConstants.CORRELATION_ID_HEADER,
                "trace-bad".getBytes(StandardCharsets.UTF_8)
        );

        assertThatThrownBy(() -> consumer.consumeOverdue(record, acknowledgment))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(notificationService);
        verify(acknowledgment, never()).acknowledge();
        assertThat(MDC.get(CorrelationIdConstants.CORRELATION_ID_MDC_KEY)).isNull();
    }
}
