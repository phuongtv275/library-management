package org.example.observability.servlet;

import org.example.observability.CorrelationIdConstants;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.http.ProblemDetail;

import static org.assertj.core.api.Assertions.assertThat;

class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    void returnsProblemDetailWithCorrelationIdAndTimestamp() {
        MDC.put(CorrelationIdConstants.CORRELATION_ID_MDC_KEY, "err-corr-42");

        ProblemDetail problem = handler.handleIllegalArgument(new IllegalArgumentException("Invalid input"));

        assertThat(problem.getStatus()).isEqualTo(400);
        assertThat(problem.getTitle()).isEqualTo("Bad Request");
        assertThat(problem.getDetail()).isEqualTo("Invalid input");
        assertThat(problem.getProperties())
                .containsEntry("correlationId", "err-corr-42")
                .containsKey("timestamp");
    }
}
