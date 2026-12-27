package org.example.circulationservice.controller;

import org.example.circulationservice.client.InventoryClient;
import org.example.circulationservice.client.MemberClient;
import org.example.circulationservice.client.dto.MemberEligibilityClientResponse;
import org.example.circulationservice.client.dto.ReserveCopyClientRequest;
import org.example.circulationservice.client.dto.ReservedCopyClientResponse;
import org.example.circulationservice.repository.IdempotencyKeyRepository;
import org.example.circulationservice.repository.LoanRepository;
import org.example.observability.CorrelationIdConstants;
import org.example.observability.exception.LibraryErrorCode;
import org.example.observability.exception.LibraryException;
import org.example.observability.servlet.CorrelationIdServletFilter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
class LoanControllerTests {

    private static final UUID ACTIVE_MEMBER = UUID.fromString("20000000-0000-0000-0000-000000000001");
    private static final UUID SUSPENDED_MEMBER = UUID.fromString("20000000-0000-0000-0000-000000000002");
    private static final UUID BOOK_ID = UUID.fromString("10000000-0000-0000-0000-000000000001");
    private static final UUID COPY_ID = UUID.fromString("40000000-0000-0000-0000-000000000001");

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private CorrelationIdServletFilter correlationIdServletFilter;

    @Autowired
    private LoanRepository loanRepository;

    @Autowired
    private IdempotencyKeyRepository idempotencyKeyRepository;

    @MockitoBean
    private MemberClient memberClient;

    @MockitoBean
    private InventoryClient inventoryClient;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(correlationIdServletFilter)
                .build();
        loanRepository.deleteAll();
        idempotencyKeyRepository.deleteAll();
    }

    @Test
    void handlesFullLoanFlowIdempotencySuspendedAndOutOfStock() throws Exception {
        when(memberClient.getEligibility(ACTIVE_MEMBER))
                .thenReturn(new MemberEligibilityClientResponse(ACTIVE_MEMBER, true, "ACTIVE", 5));
        when(memberClient.getEligibility(SUSPENDED_MEMBER))
                .thenReturn(new MemberEligibilityClientResponse(SUSPENDED_MEMBER, false, "SUSPENDED", 5));
        when(inventoryClient.reserveCopy(any(ReserveCopyClientRequest.class)))
                .thenReturn(new ReservedCopyClientResponse(COPY_ID, BOOK_ID, "CA-001", "BORROWED"));

        String body = """
                {
                  "memberId": "20000000-0000-0000-0000-000000000001",
                  "bookId": "10000000-0000-0000-0000-000000000001",
                  "loanDays": 7
                }
                """;

        // 1. Missing Idempotency-Key -> 400
        mockMvc.perform(post("/api/v1/loans")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("https://library.local/errors/bad-request"));

        // 2. Suspended card -> 422
        mockMvc.perform(post("/api/v1/loans")
                        .header("Idempotency-Key", "loan-susp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "memberId": "20000000-0000-0000-0000-000000000002",
                                  "bookId": "10000000-0000-0000-0000-000000000001",
                                  "loanDays": 7
                                }
                                """))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.type").value("https://library.local/errors/business-rule-violation"));

        // 3. Create loan -> 201
        mockMvc.perform(post("/api/v1/loans")
                        .header("Idempotency-Key", "loan-001")
                        .header(CorrelationIdConstants.CORRELATION_ID_HEADER, "loan-corr-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(header().string(CorrelationIdConstants.CORRELATION_ID_HEADER, "loan-corr-1"))
                .andExpect(jsonPath("$.loanId").isNotEmpty())
                .andExpect(jsonPath("$.copyId").value(COPY_ID.toString()))
                .andExpect(jsonPath("$.status").value("ACTIVE"));

        // 4. Replay same key + same body -> 201 cached
        mockMvc.perform(post("/api/v1/loans")
                        .header("Idempotency-Key", "loan-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.copyId").value(COPY_ID.toString()));

        // 5. Same key + different body -> 409 idempotency-conflict
        mockMvc.perform(post("/api/v1/loans")
                        .header("Idempotency-Key", "loan-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "memberId": "20000000-0000-0000-0000-000000000001",
                                  "bookId": "10000000-0000-0000-0000-000000000001",
                                  "loanDays": 14
                                }
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("https://library.local/errors/idempotency-conflict"));

        // 6. Out of stock with new key -> 409 out-of-stock
        when(inventoryClient.reserveCopy(any(ReserveCopyClientRequest.class)))
                .thenThrow(new LibraryException(LibraryErrorCode.OUT_OF_STOCK, "0 copies left"));
        mockMvc.perform(post("/api/v1/loans")
                        .header("Idempotency-Key", "loan-002")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("https://library.local/errors/out-of-stock"));

        // 7. GET loans history -> 1 active loan
        mockMvc.perform(get("/api/v1/loans").param("memberId", ACTIVE_MEMBER.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].status").value("ACTIVE"))
                .andExpect(jsonPath("$.length()").value(1));
    }
}
