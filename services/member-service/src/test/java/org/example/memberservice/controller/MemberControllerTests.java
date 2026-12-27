package org.example.memberservice.controller;

import org.example.memberservice.entity.CardStatus;
import org.example.memberservice.entity.Member;
import org.example.memberservice.repository.MemberRepository;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
class MemberControllerTests {

    private static final UUID ACTIVE_ID = UUID.fromString("20000000-0000-0000-0000-000000000001");
    private static final UUID SUSPENDED_ID = UUID.fromString("20000000-0000-0000-0000-000000000002");

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private CorrelationIdServletFilter correlationIdServletFilter;

    @Autowired
    private MemberRepository memberRepository;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(correlationIdServletFilter)
                .build();
        memberRepository.deleteAll();
        memberRepository.save(Member.builder()
                .id(ACTIVE_ID)
                .memberCode("MEM-001")
                .fullName("Nguyễn Văn A")
                .email("nguyenvana@library.local")
                .cardStatus(CardStatus.ACTIVE)
                .maxActiveLoans(5)
                .createdAt(Instant.parse("2026-12-27T08:00:00Z"))
                .build());
        memberRepository.save(Member.builder()
                .id(SUSPENDED_ID)
                .memberCode("MEM-002")
                .fullName("Trần Thị B")
                .email("tranthib@library.local")
                .cardStatus(CardStatus.SUSPENDED)
                .maxActiveLoans(5)
                .createdAt(Instant.parse("2026-12-27T08:00:00Z"))
                .build());
    }

    @Test
    void createsMemberAndRejectsDuplicateOrInvalid() throws Exception {
        String body = """
                {
                  "memberCode": "MEM-003",
                  "fullName": "Lê Văn C",
                  "email": "levanc@library.local"
                }
                """;
        mockMvc.perform(post("/api/v1/members")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.cardStatus").value("ACTIVE"))
                .andExpect(jsonPath("$.maxActiveLoans").value(5));

        mockMvc.perform(post("/api/v1/members")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("https://library.local/errors/duplicate-resource"));

        mockMvc.perform(post("/api/v1/members")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"memberCode\":\"\",\"fullName\":\"\",\"email\":\"bad-email\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.email").exists());
    }

    @Test
    void updatesStatusAndChecksEligibility() throws Exception {
        mockMvc.perform(get("/internal/members/{id}/eligibility", ACTIVE_ID)
                        .header(CorrelationIdConstants.CORRELATION_ID_HEADER, "mem-corr-1"))
                .andExpect(status().isOk())
                .andExpect(header().string(CorrelationIdConstants.CORRELATION_ID_HEADER, "mem-corr-1"))
                .andExpect(jsonPath("$.eligible").value(true))
                .andExpect(jsonPath("$.cardStatus").value("ACTIVE"));

        mockMvc.perform(get("/internal/members/{id}/eligibility", SUSPENDED_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.eligible").value(false))
                .andExpect(jsonPath("$.cardStatus").value("SUSPENDED"));

        mockMvc.perform(patch("/api/v1/members/{id}/status", ACTIVE_ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"cardStatus\":\"EXPIRED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cardStatus").value("EXPIRED"));

        mockMvc.perform(get("/internal/members/{id}/eligibility", UUID.randomUUID()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.type").value("https://library.local/errors/resource-not-found"));
    }
}
