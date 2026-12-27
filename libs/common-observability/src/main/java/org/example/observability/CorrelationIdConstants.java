package org.example.observability;

import java.util.UUID;

public final class CorrelationIdConstants {

    public static final String CORRELATION_ID_HEADER = "X-Correlation-Id";
    public static final String EVENT_ID_HEADER = "X-Event-Id";
    public static final String CORRELATION_ID_MDC_KEY = "correlationId";

    private CorrelationIdConstants() {
    }

    public static String resolveOrGenerate(String incoming) {
        if (incoming != null && !incoming.isBlank()) {
            return incoming.trim();
        }
        return UUID.randomUUID().toString();
    }
}
