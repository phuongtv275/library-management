package org.example.circulationservice.config;

import feign.Request;
import feign.RequestInterceptor;
import feign.RequestTemplate;
import feign.Response;
import feign.RetryableException;
import org.example.observability.CorrelationIdConstants;
import org.example.observability.exception.LibraryErrorCode;
import org.example.observability.exception.LibraryException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;

class FeignConfigTests {

    private final FeignConfig feignConfig = new FeignConfig();
    private final ObjectMapper objectMapper = new ObjectMapper();

    @AfterEach
    void cleanMdc() {
        MDC.remove(CorrelationIdConstants.CORRELATION_ID_MDC_KEY);
    }

    @Test
    void requestInterceptorPropagatesCorrelationIdFromMdc() {
        MDC.put(CorrelationIdConstants.CORRELATION_ID_MDC_KEY, "feign-corr-99");
        RequestInterceptor interceptor = feignConfig.correlationIdFeignRequestInterceptor();
        RequestTemplate template = new RequestTemplate();

        interceptor.apply(template);

        assertThat(template.headers().get(CorrelationIdConstants.CORRELATION_ID_HEADER))
                .containsExactly("feign-corr-99");
    }

    @Test
    void errorDecoderRetriesOnly5xxAndMaps4xxToLibraryException() {
        Response serverError = buildResponse(503, "http://member-service:8082/internal/members/1/eligibility",
                "{\"detail\":\"Unavailable\"}");
        Exception ex503 = feignConfig.decodeError("MemberClient#getEligibility", serverError, objectMapper);
        assertThat(ex503).isInstanceOf(RetryableException.class);

        Response notFound = buildResponse(404, "http://member-service:8082/internal/members/1/eligibility",
                "{\"detail\":\"Member not found\"}");
        Exception ex404 = feignConfig.decodeError("MemberClient#getEligibility", notFound, objectMapper);
        assertThat(ex404).isInstanceOf(LibraryException.class);
        assertThat(((LibraryException) ex404).getErrorCode()).isEqualTo(LibraryErrorCode.RESOURCE_NOT_FOUND);
        assertThat(ex404.getMessage()).isEqualTo("Member not found");

        Response outOfStock = buildResponse(409, "http://inventory-service:8084/internal/copies/reserve",
                "{\"type\":\"https://library.local/errors/out-of-stock\",\"detail\":\"0 copies\"}");
        Exception ex409 = feignConfig.decodeError("InventoryClient#reserveCopy", outOfStock, objectMapper);
        assertThat(ex409).isInstanceOf(LibraryException.class);
        assertThat(((LibraryException) ex409).getErrorCode()).isEqualTo(LibraryErrorCode.OUT_OF_STOCK);
    }

    private Response buildResponse(int status, String url, String body) {
        Request request = Request.create(Request.HttpMethod.POST, url, Collections.emptyMap(), null,
                StandardCharsets.UTF_8, null);
        return Response.builder()
                .status(status)
                .request(request)
                .headers(Collections.emptyMap())
                .body(body, StandardCharsets.UTF_8)
                .build();
    }
}
