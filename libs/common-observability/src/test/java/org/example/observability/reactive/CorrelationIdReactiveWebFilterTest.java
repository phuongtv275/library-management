package org.example.observability.reactive;

import org.example.observability.CorrelationIdConstants;
import org.junit.jupiter.api.Test;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class CorrelationIdReactiveWebFilterTest {

    private final CorrelationIdReactiveWebFilter filter = new CorrelationIdReactiveWebFilter();

    @Test
    void forwardsAndWritesCorrelationIdInReactorContext() {
        MockServerHttpRequest request = MockServerHttpRequest.get("/api/v1/books").build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);
        AtomicReference<String> forwardedHeader = new AtomicReference<>();
        AtomicReference<String> contextCorrelationId = new AtomicReference<>();

        Mono<Void> result = filter.filter(exchange, ex -> {
            forwardedHeader.set(ex.getRequest().getHeaders()
                    .getFirst(CorrelationIdConstants.CORRELATION_ID_HEADER));
            return Mono.deferContextual(ctx -> {
                contextCorrelationId.set(ctx.get(CorrelationIdConstants.CORRELATION_ID_MDC_KEY));
                return ex.getResponse().setComplete();
            });
        });

        StepVerifier.create(result).verifyComplete();

        assertThat(forwardedHeader.get()).isNotBlank();
        assertThat(contextCorrelationId.get()).isEqualTo(forwardedHeader.get());
        assertThat(exchange.getResponse().getHeaders()
                .getFirst(CorrelationIdConstants.CORRELATION_ID_HEADER)).isEqualTo(forwardedHeader.get());
    }
}
