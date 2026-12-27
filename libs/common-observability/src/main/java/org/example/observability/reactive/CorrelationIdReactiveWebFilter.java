package org.example.observability.reactive;

import org.example.observability.CorrelationIdConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

@Order(Ordered.HIGHEST_PRECEDENCE)
public class CorrelationIdReactiveWebFilter implements WebFilter {

    private static final Logger LOG = LoggerFactory.getLogger(CorrelationIdReactiveWebFilter.class);

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String incoming = exchange.getRequest().getHeaders()
                .getFirst(CorrelationIdConstants.CORRELATION_ID_HEADER);
        String correlationId = CorrelationIdConstants.resolveOrGenerate(incoming);

        ServerHttpRequest mutatedRequest = exchange.getRequest().mutate()
                .header(CorrelationIdConstants.CORRELATION_ID_HEADER, correlationId)
                .build();
        ServerWebExchange mutatedExchange = exchange.mutate()
                .request(mutatedRequest)
                .build();

        mutatedExchange.getResponse().beforeCommit(() -> {
            mutatedExchange.getResponse().getHeaders()
                    .set(CorrelationIdConstants.CORRELATION_ID_HEADER, correlationId);
            return Mono.empty();
        });

        long startNanos = System.nanoTime();
        String method = mutatedRequest.getMethod().name();
        String path = mutatedRequest.getURI().getRawPath();

        return chain.filter(mutatedExchange)
                .doOnEach(signal -> {
                    if (signal.isOnComplete() || signal.isOnError()) {
                        long durationMs = (System.nanoTime() - startNanos) / 1_000_000L;
                        Integer statusCode = mutatedExchange.getResponse().getStatusCode() != null
                                ? mutatedExchange.getResponse().getStatusCode().value()
                                : null;
                        try (MDC.MDCCloseable ignored = MDC.putCloseable(
                                CorrelationIdConstants.CORRELATION_ID_MDC_KEY, correlationId)) {
                            if (signal.isOnError()) {
                                LOG.error("Gateway request failed: {} {} status={} durationMs={}",
                                        method, path, statusCode, durationMs, signal.getThrowable());
                            } else {
                                LOG.info("Gateway request completed: {} {} status={} durationMs={}",
                                        method, path, statusCode, durationMs);
                            }
                        }
                    }
                })
                .contextWrite(ctx -> ctx.put(CorrelationIdConstants.CORRELATION_ID_MDC_KEY, correlationId));
    }
}
