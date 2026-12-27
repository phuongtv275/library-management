package org.example.inventoryservice.controller;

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

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
class InventoryControllerTests {

    private static final UUID BOOK_1_ID = UUID.fromString("10000000-0000-0000-0000-000000000001");

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private CorrelationIdServletFilter correlationIdServletFilter;

    @Autowired
    private BookCopyRepository bookCopyRepository;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(correlationIdServletFilter)
                .build();
        bookCopyRepository.deleteAll();
        bookCopyRepository.save(BookCopy.builder()
                .id(UUID.fromString("40000000-0000-0000-0000-000000000001"))
                .bookId(BOOK_1_ID)
                .copyCode("CA-001")
                .status(CopyStatus.AVAILABLE)
                .version(null)
                .updatedAt(Instant.parse("2026-12-27T08:00:00Z"))
                .build());
    }

    @Test
    void returnsAvailabilityAndEchoesCorrelationId() throws Exception {
        mockMvc.perform(get("/api/v1/inventory/books/{bookId}/availability", BOOK_1_ID)
                        .header(CorrelationIdConstants.CORRELATION_ID_HEADER, "inv-corr-1"))
                .andExpect(status().isOk())
                .andExpect(header().string(CorrelationIdConstants.CORRELATION_ID_HEADER, "inv-corr-1"))
                .andExpect(jsonPath("$.bookId").value(BOOK_1_ID.toString()))
                .andExpect(jsonPath("$.totalCopies").value(1))
                .andExpect(jsonPath("$.availableCopies").value(1));

        mockMvc.perform(get("/api/v1/inventory/books/invalid-uuid/availability"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("https://library.local/errors/bad-request"));
    }

    @Test
    void addsCopyAndRejectsDuplicateAndInvalidPayload() throws Exception {
        String validBody = """
                {
                  "bookId": "10000000-0000-0000-0000-000000000001",
                  "copyCode": "CA-002"
                }
                """;
        mockMvc.perform(post("/api/v1/inventory/copies")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.copyCode").value("CA-002"))
                .andExpect(jsonPath("$.status").value("AVAILABLE"));

        mockMvc.perform(post("/api/v1/inventory/copies")
                        .header(CorrelationIdConstants.CORRELATION_ID_HEADER, "inv-dup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("https://library.local/errors/duplicate-resource"))
                .andExpect(jsonPath("$.correlationId").value("inv-dup"));

        String invalidBody = """
                {
                  "copyCode": ""
                }
                """;
        mockMvc.perform(post("/api/v1/inventory/copies")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalidBody))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("https://library.local/errors/validation-error"))
                .andExpect(jsonPath("$.errors.bookId").exists())
                .andExpect(jsonPath("$.errors.copyCode").exists());
    }
}
