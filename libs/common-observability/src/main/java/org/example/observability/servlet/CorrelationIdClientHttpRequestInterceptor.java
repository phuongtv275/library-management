package org.example.observability.servlet;

import org.example.observability.CorrelationIdConstants;
import org.slf4j.MDC;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;

import java.io.IOException;

public class CorrelationIdClientHttpRequestInterceptor implements ClientHttpRequestInterceptor {

    @Override
    public ClientHttpResponse intercept(
            HttpRequest request,
            byte[] body,
            ClientHttpRequestExecution execution
    ) throws IOException {
        String correlationId = MDC.get(CorrelationIdConstants.CORRELATION_ID_MDC_KEY);
        if (correlationId != null && !correlationId.isBlank()
                && !request.getHeaders().containsHeader(CorrelationIdConstants.CORRELATION_ID_HEADER)) {
            request.getHeaders().set(CorrelationIdConstants.CORRELATION_ID_HEADER, correlationId);
        }
        return execution.execute(request, body);
    }
}
