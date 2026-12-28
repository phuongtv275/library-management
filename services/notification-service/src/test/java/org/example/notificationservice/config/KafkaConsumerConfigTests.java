package org.example.notificationservice.config;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.example.observability.CorrelationIdConstants;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.listener.ConsumerRecordRecoverer;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

class KafkaConsumerConfigTests {

    @Test
    void routesFailedRecordsToLowercaseDltTopic() {
        KafkaConsumerConfig config = new KafkaConsumerConfig();

        TopicPartition target = config.resolveDltPartition("library.fine.created");

        assertThat(target.topic()).isEqualTo("library.fine.created.dlt");
        assertThat(target.partition()).isEqualTo(-1);
    }

    @Test
    void reminderRecovererLogsAndSkipsWithoutThrowingOrDltPublishing() {
        KafkaConsumerConfig config = new KafkaConsumerConfig();
        ConsumerRecordRecoverer recoverer = config.createReminderLogAndSkipRecoverer();

        ConsumerRecord<String, String> dueSoonRecord = new ConsumerRecord<>("library.loan.due-soon", 0, 1L, "loan-1", "{}");
        dueSoonRecord.headers().add(
                CorrelationIdConstants.CORRELATION_ID_HEADER,
                "trace-rem-1".getBytes(StandardCharsets.UTF_8)
        );
        ConsumerRecord<String, String> overdueRecord = new ConsumerRecord<>("library.loan.overdue", 0, 2L, "loan-2", "{}");

        assertThatCode(() -> recoverer.accept(dueSoonRecord, new RuntimeException("boom")))
                .doesNotThrowAnyException();
        assertThatCode(() -> recoverer.accept(overdueRecord, new RuntimeException("boom")))
                .doesNotThrowAnyException();
    }
}
