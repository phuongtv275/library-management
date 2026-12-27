package org.example.inventoryservice.controller;

import io.micrometer.core.instrument.MeterRegistry;
import org.example.inventoryservice.entity.BookCopy;
import org.example.inventoryservice.entity.CopyStatus;
import org.example.inventoryservice.repository.BookCopyRepository;
import org.example.observability.CorrelationIdConstants;
import org.example.observability.servlet.CorrelationIdServletFilter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
class InternalInventoryControllerTests {

    private static final UUID BOOK_1_ID = UUID.fromString("10000000-0000-0000-0000-000000000001");
    private static final UUID COPY_1_ID = UUID.fromString("40000000-0000-0000-0000-000000000001");

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private CorrelationIdServletFilter correlationIdServletFilter;

    @Autowired
    private BookCopyRepository bookCopyRepository;

    @Autowired
    private MeterRegistry meterRegistry;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(correlationIdServletFilter)
                .build();
        bookCopyRepository.deleteAll();
        bookCopyRepository.save(BookCopy.builder()
                .id(COPY_1_ID)
                .bookId(BOOK_1_ID)
                .copyCode("CA-001")
                .status(CopyStatus.AVAILABLE)
                .version(null)
                .updatedAt(Instant.parse("2026-12-27T08:00:00Z"))
                .build());
    }

    @Test
    void reservesCopyThenRejectsOutOfStockAndReleasesProperly() throws Exception {
        double beforeConflicts = meterRegistry.counter("library.inventory.reserve.conflicts").count();
        String reserveBody = "{\"bookId\":\"" + BOOK_1_ID + "\"}";

        mockMvc.perform(post("/internal/copies/reserve")
                        .header(CorrelationIdConstants.CORRELATION_ID_HEADER, "res-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(reserveBody))
                .andExpect(status().isOk())
                .andExpect(header().string(CorrelationIdConstants.CORRELATION_ID_HEADER, "res-1"))
                .andExpect(jsonPath("$.copyId").value(COPY_1_ID.toString()))
                .andExpect(jsonPath("$.status").value("BORROWED"));

        mockMvc.perform(post("/internal/copies/reserve")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(reserveBody))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("https://library.local/errors/out-of-stock"));

        assertThat(meterRegistry.counter("library.inventory.reserve.conflicts").count())
                .isEqualTo(beforeConflicts + 1.0);

        mockMvc.perform(post("/internal/copies/{copyId}/release", COPY_1_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("AVAILABLE"));

        mockMvc.perform(post("/internal/copies/{copyId}/release", COPY_1_ID))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("https://library.local/errors/state-conflict"));

        mockMvc.perform(post("/internal/copies/{copyId}/release", UUID.randomUUID()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.type").value("https://library.local/errors/resource-not-found"));
    }
}
