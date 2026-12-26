package org.example.observability.servlet;

import org.example.observability.CorrelationIdConstants;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class CorrelationIdServletFilterTest {

    private final CorrelationIdServletFilter filter = new CorrelationIdServletFilter();

    @Test
    void propagatesIncomingCorrelationIdAndClearsMdc() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/books");
        request.addHeader(CorrelationIdConstants.CORRELATION_ID_HEADER, "req-corr-001");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> mdcInside = new AtomicReference<>();

        filter.doFilter(request, response, (req, res) ->
                mdcInside.set(MDC.get(CorrelationIdConstants.CORRELATION_ID_MDC_KEY)));

        assertThat(mdcInside.get()).isEqualTo("req-corr-001");
        assertThat(response.getHeader(CorrelationIdConstants.CORRELATION_ID_HEADER)).isEqualTo("req-corr-001");
        assertThat(MDC.get(CorrelationIdConstants.CORRELATION_ID_MDC_KEY)).isNull();
    }

    @Test
    void generatesCorrelationIdWhenHeaderMissing() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/books");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, new MockFilterChain());

        assertThat(response.getHeader(CorrelationIdConstants.CORRELATION_ID_HEADER)).isNotBlank();
        assertThat(MDC.get(CorrelationIdConstants.CORRELATION_ID_MDC_KEY)).isNull();
    }
}
