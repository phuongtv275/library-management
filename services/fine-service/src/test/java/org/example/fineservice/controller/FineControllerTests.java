package org.example.fineservice.controller;

import org.example.fineservice.entity.Fine;
import org.example.fineservice.entity.FineStatus;
import org.example.fineservice.producer.FineEventProducer;
import org.example.fineservice.repository.FineRepository;
import org.example.observability.CorrelationIdConstants;
import org.example.observability.servlet.CorrelationIdServletFilter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
class FineControllerTests {

    private static final UUID MEMBER_ID = UUID.fromString("20000000-0000-0000-0000-000000000001");

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private CorrelationIdServletFilter correlationIdServletFilter;

    @Autowired
    private FineRepository fineRepository;

    @MockitoBean
    private FineEventProducer fineEventProducer;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(correlationIdServletFilter)
                .build();
        fineRepository.deleteAll();
    }

    @Test
    void listsFinesByMemberAndPaysUnpaidFineWithErrorHandling() throws Exception {
        Instant t1 = Instant.parse("2027-01-06T08:00:00Z");
        Instant t2 = Instant.parse("2027-01-06T09:00:00Z");
        Fine older = fineRepository.saveAndFlush(Fine.builder()
                .id(UUID.randomUUID())
                .loanId(UUID.randomUUID())
                .memberId(MEMBER_ID)
                .overdueDays(1)
                .amount(new BigDecimal("5000.00"))
                .status(FineStatus.UNPAID)
                .createdAt(t1)
                .build());
        Fine newer = fineRepository.saveAndFlush(Fine.builder()
                .id(UUID.randomUUID())
                .loanId(UUID.randomUUID())
                .memberId(MEMBER_ID)
                .overdueDays(3)
                .amount(new BigDecimal("15000.00"))
                .status(FineStatus.UNPAID)
                .createdAt(t2)
                .build());

        // GET sorted desc by createdAt
        mockMvc.perform(get("/api/v1/fines")
                        .param("memberId", MEMBER_ID.toString())
                        .header(CorrelationIdConstants.CORRELATION_ID_HEADER, "fine-corr-1"))
                .andExpect(status().isOk())
                .andExpect(header().string(CorrelationIdConstants.CORRELATION_ID_HEADER, "fine-corr-1"))
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].id").value(newer.getId().toString()))
                .andExpect(jsonPath("$[0].amount").value(15000.00))
                .andExpect(jsonPath("$[1].id").value(older.getId().toString()));

        // Missing memberId -> 400
        mockMvc.perform(get("/api/v1/fines"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("https://library.local/errors/bad-request"));

        // Pay fine -> 200 PAID with paidAt
        mockMvc.perform(post("/api/v1/fines/{fineId}/pay", newer.getId())
                        .header(CorrelationIdConstants.CORRELATION_ID_HEADER, "fine-pay-1"))
                .andExpect(status().isOk())
                .andExpect(header().string(CorrelationIdConstants.CORRELATION_ID_HEADER, "fine-pay-1"))
                .andExpect(jsonPath("$.status").value("PAID"))
                .andExpect(jsonPath("$.paidAt").isNotEmpty());

        // Second pay -> 409 state-conflict
        mockMvc.perform(post("/api/v1/fines/{fineId}/pay", newer.getId()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("https://library.local/errors/state-conflict"));

        // Unknown fine -> 404 resource-not-found
        mockMvc.perform(post("/api/v1/fines/{fineId}/pay", UUID.randomUUID()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.type").value("https://library.local/errors/resource-not-found"));

        // Invalid UUID -> 400 bad-request
        mockMvc.perform(post("/api/v1/fines/not-a-uuid/pay"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("https://library.local/errors/bad-request"));
    }
}
