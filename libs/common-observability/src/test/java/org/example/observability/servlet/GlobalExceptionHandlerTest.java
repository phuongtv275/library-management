package org.example.observability.servlet;

import org.example.observability.CorrelationIdConstants;
import org.example.observability.exception.LibraryErrorCode;
import org.example.observability.exception.LibraryException;
import org.example.observability.web.PagedResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.net.URI;
import java.util.List;
import java.util.UUID;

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
        assertThat(problem.getType()).isEqualTo(URI.create("https://library.local/errors/bad-request"));
        assertThat(problem.getTitle()).isEqualTo("Bad Request");
        assertThat(problem.getDetail()).isEqualTo("Invalid input");
        assertThat(problem.getProperties())
                .containsEntry("correlationId", "err-corr-42")
                .containsKey("timestamp");
    }

    @Test
    void handlesLibraryExceptionWithRfc7807Fields() {
        MDC.put(CorrelationIdConstants.CORRELATION_ID_MDC_KEY, "lib-corr-1");

        ProblemDetail notFound = handler.handleLibraryException(
                new LibraryException(LibraryErrorCode.RESOURCE_NOT_FOUND, "Book not found")
        );
        assertThat(notFound.getStatus()).isEqualTo(404);
        assertThat(notFound.getType()).isEqualTo(URI.create("https://library.local/errors/resource-not-found"));
        assertThat(notFound.getTitle()).isEqualTo("Resource Not Found");
        assertThat(notFound.getDetail()).isEqualTo("Book not found");
        assertThat(notFound.getProperties()).containsEntry("correlationId", "lib-corr-1");

        ProblemDetail outOfStock = handler.handleLibraryException(
                new LibraryException(LibraryErrorCode.OUT_OF_STOCK, "No copies left")
        );
        assertThat(outOfStock.getStatus()).isEqualTo(409);
        assertThat(outOfStock.getType()).isEqualTo(URI.create("https://library.local/errors/out-of-stock"));

        ProblemDetail businessRule = handler.handleLibraryException(
                new LibraryException(LibraryErrorCode.BUSINESS_RULE_VIOLATION, "Card suspended")
        );
        assertThat(businessRule.getStatus()).isEqualTo(422);
        assertThat(businessRule.getType()).isEqualTo(URI.create("https://library.local/errors/business-rule-violation"));
    }

    @Test
    void handlesMethodArgumentTypeMismatchAsBadRequest() {
        MethodArgumentTypeMismatchException ex = new MethodArgumentTypeMismatchException(
                "not-a-uuid", UUID.class, "bookId", null, new IllegalArgumentException("Invalid UUID")
        );

        ProblemDetail problem = handler.handleTypeMismatch(ex);

        assertThat(problem.getStatus()).isEqualTo(400);
        assertThat(problem.getType()).isEqualTo(URI.create("https://library.local/errors/bad-request"));
        assertThat(problem.getDetail()).contains("not-a-uuid").contains("bookId");
    }

    @Test
    void handlesMissingRequestHeaderAsBadRequest() {
        MissingRequestHeaderException ex = new MissingRequestHeaderException("Idempotency-Key", null);

        ProblemDetail problem = handler.handleMissingHeader(ex);

        assertThat(problem.getStatus()).isEqualTo(400);
        assertThat(problem.getType()).isEqualTo(URI.create("https://library.local/errors/bad-request"));
        assertThat(problem.getDetail()).isEqualTo("Required header 'Idempotency-Key' is missing");
    }

    @Test
    void handlesMissingQueryParamAsBadRequest() {
        MissingServletRequestParameterException ex = new MissingServletRequestParameterException("memberId", "UUID");

        ProblemDetail problem = handler.handleMissingParam(ex);

        assertThat(problem.getStatus()).isEqualTo(400);
        assertThat(problem.getType()).isEqualTo(URI.create("https://library.local/errors/bad-request"));
        assertThat(problem.getDetail()).isEqualTo("Required query parameter 'memberId' is missing");
    }

    @Test
    void pagedResponseFactoryMapsFields() {
        PagedResponse<String> response = PagedResponse.of(List.of("a", "b"), 0, 20, 2, 1);

        assertThat(response.content()).containsExactly("a", "b");
        assertThat(response.page()).isZero();
        assertThat(response.size()).isEqualTo(20);
        assertThat(response.totalElements()).isEqualTo(2);
        assertThat(response.totalPages()).isEqualTo(1);
    }
}
