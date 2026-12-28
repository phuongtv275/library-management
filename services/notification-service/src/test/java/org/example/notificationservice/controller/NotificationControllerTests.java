package org.example.notificationservice.controller;

import org.example.notificationservice.entity.Notification;
import org.example.notificationservice.entity.NotificationStatus;
import org.example.notificationservice.entity.NotificationType;
import org.example.notificationservice.repository.NotificationRepository;
import org.example.observability.CorrelationIdConstants;
import org.example.observability.servlet.CorrelationIdServletFilter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.time.Instant;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
class NotificationControllerTests {

    private static final UUID MEMBER_ID = UUID.fromString("20000000-0000-0000-0000-000000000001");

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private CorrelationIdServletFilter correlationIdServletFilter;

    @Autowired
    private NotificationRepository notificationRepository;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(correlationIdServletFilter)
                .build();
        notificationRepository.deleteAll();
    }

    @Test
    void listsNotificationsByMemberSortedDescAndHandlesValidationErrors() throws Exception {
        Instant t1 = Instant.parse("2027-01-06T08:00:00Z");
        Instant t2 = Instant.parse("2027-01-06T09:00:00Z");
        Notification older = notificationRepository.saveAndFlush(Notification.builder()
                .id(UUID.randomUUID())
                .memberId(MEMBER_ID)
                .type(NotificationType.LOAN_DUE_SOON)
                .referenceId(UUID.randomUUID())
                .message("Due soon")
                .status(NotificationStatus.SENT)
                .correlationId("corr-1")
                .createdAt(t1)
                .build());
        Notification newer = notificationRepository.saveAndFlush(Notification.builder()
                .id(UUID.randomUUID())
                .memberId(MEMBER_ID)
                .type(NotificationType.LOAN_OVERDUE)
                .referenceId(UUID.randomUUID())
                .message("Overdue")
                .status(NotificationStatus.SENT)
                .correlationId("corr-2")
                .createdAt(t2)
                .build());

        mockMvc.perform(get("/api/v1/notifications")
                        .param("memberId", MEMBER_ID.toString())
                        .header(CorrelationIdConstants.CORRELATION_ID_HEADER, "notif-corr-1"))
                .andExpect(status().isOk())
                .andExpect(header().string(CorrelationIdConstants.CORRELATION_ID_HEADER, "notif-corr-1"))
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].id").value(newer.getId().toString()))
                .andExpect(jsonPath("$[0].type").value("LOAN_OVERDUE"))
                .andExpect(jsonPath("$[1].id").value(older.getId().toString()));

        mockMvc.perform(get("/api/v1/notifications")
                        .param("memberId", UUID.randomUUID().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        mockMvc.perform(get("/api/v1/notifications"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("https://library.local/errors/bad-request"));

        mockMvc.perform(get("/api/v1/notifications")
                        .param("memberId", "not-a-uuid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("https://library.local/errors/bad-request"));
    }
}
