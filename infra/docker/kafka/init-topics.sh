#!/usr/bin/env bash
set -euo pipefail

BOOTSTRAP_SERVER="${KAFKA_BOOTSTRAP_SERVER:-kafka:9092}"
TOPICS=(
    "library.loan.returned"
    "library.loan.returned.dlt"
    "library.loan.due-soon"
    "library.loan.overdue"
    "library.fine.created"
    "library.fine.created.dlt"
)

for topic in "${TOPICS[@]}"; do
    echo "Ensuring Kafka topic exists: ${topic}"
    /opt/kafka/bin/kafka-topics.sh \
        --bootstrap-server "${BOOTSTRAP_SERVER}" \
        --create \
        --if-not-exists \
        --topic "${topic}" \
        --partitions 3 \
        --replication-factor 1
done

echo "Kafka topics initialized successfully."
