package org.example.circulationservice.config;

import feign.RequestInterceptor;
import feign.Response;
import feign.RetryableException;
import feign.Retryer;
import feign.Util;
import feign.codec.ErrorDecoder;
import org.example.observability.CorrelationIdConstants;
import org.example.observability.exception.LibraryErrorCode;
import org.example.observability.exception.LibraryException;
import org.slf4j.MDC;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

@Configuration
public class FeignConfig {

    @Bean
    public RequestInterceptor correlationIdFeignRequestInterceptor() {
        return template -> {
            String correlationId = MDC.get(CorrelationIdConstants.CORRELATION_ID_MDC_KEY);
            if (correlationId != null && !correlationId.isBlank()
                    && !template.headers().containsKey(CorrelationIdConstants.CORRELATION_ID_HEADER)) {
                template.header(CorrelationIdConstants.CORRELATION_ID_HEADER, correlationId);
            }
        };
    }

    @Bean
    public Retryer feignRetryer() {
        return new Retryer.Default(100L, 500L, 3);
    }

    @Bean
    public ErrorDecoder feignErrorDecoder(ObjectMapper objectMapper) {
        return (methodKey, response) -> decodeError(methodKey, response, objectMapper);
    }

    Exception decodeError(String methodKey, Response response, ObjectMapper objectMapper) {
        int status = response.status();
        String body = readBody(response);
        String detail = extractDetail(body, objectMapper, methodKey, status);
        String url = response.request() != null ? response.request().url() : "";

        if (status >= 500) {
            return new RetryableException(
                    status,
                    detail,
                    response.request().httpMethod(),
                    (Long) null,
                    response.request()
            );
        }

        if (status == 404) {
            return new LibraryException(LibraryErrorCode.RESOURCE_NOT_FOUND, detail);
        }
        if (status == 409) {
            if (body.contains("out-of-stock") || url.contains("/internal/copies/reserve")) {
                return new LibraryException(LibraryErrorCode.OUT_OF_STOCK, detail);
            }
            return new LibraryException(LibraryErrorCode.STATE_CONFLICT, detail);
        }
        if (status == 422) {
            return new LibraryException(LibraryErrorCode.BUSINESS_RULE_VIOLATION, detail);
        }
        if (status == 400) {
            return new LibraryException(LibraryErrorCode.BAD_REQUEST, detail);
        }
        return new LibraryException(LibraryErrorCode.UPSTREAM_UNAVAILABLE, detail);
    }

    private String readBody(Response response) {
        if (response.body() == null) {
            return "";
        }
        try {
            return Util.toString(response.body().asReader(StandardCharsets.UTF_8));
        } catch (IOException ex) {
            return "";
        }
    }

    private String extractDetail(String body, ObjectMapper objectMapper, String methodKey, int status) {
        if (body != null && !body.isBlank()) {
            try {
                JsonNode node = objectMapper.readTree(body);
                if (node != null && node.hasNonNull("detail")) {
                    return node.get("detail").asString();
                }
            } catch (Exception ignored) {
                // Fall back to concise upstream message
            }
        }
        return "Upstream call " + methodKey + " failed with status " + status;
    }
}
