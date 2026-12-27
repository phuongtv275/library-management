package org.example.notificationservice.config;

import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class KafkaConsumerConfigTests {

    @Test
    void routesFailedRecordsToLowercaseDltTopic() {
        KafkaConsumerConfig config = new KafkaConsumerConfig();

        TopicPartition target = config.resolveDltPartition("library.fine.created");

        assertThat(target.topic()).isEqualTo("library.fine.created.dlt");
        assertThat(target.partition()).isEqualTo(-1);
    }
}
