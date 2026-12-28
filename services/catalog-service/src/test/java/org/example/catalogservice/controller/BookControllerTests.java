package org.example.catalogservice.controller;

import org.example.catalogservice.entity.Book;
import org.example.catalogservice.repository.BookRepository;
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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
class BookControllerTests {

    private static final UUID BOOK_1_ID = UUID.fromString("10000000-0000-0000-0000-000000000001");

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private CorrelationIdServletFilter correlationIdServletFilter;

    @Autowired
    private BookRepository bookRepository;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(correlationIdServletFilter)
                .build();
        bookRepository.deleteAll();
        bookRepository.save(Book.builder()
                .id(BOOK_1_ID)
                .isbn("978-0134494166")
                .title("Clean Architecture")
                .author("Robert C. Martin")
                .category("Software Engineering")
                .publishedYear(2017)
                .createdAt(Instant.parse("2026-12-27T08:00:00Z"))
                .build());
    }

    @Test
    void listsBooksWithoutQueryAndEchoesCorrelationId() throws Exception {
        mockMvc.perform(get("/api/v1/books")
                        .header(CorrelationIdConstants.CORRELATION_ID_HEADER, "smoke-test-001"))
                .andExpect(status().isOk())
                .andExpect(header().string(CorrelationIdConstants.CORRELATION_ID_HEADER, "smoke-test-001"))
                .andExpect(jsonPath("$.content[0].id").value(BOOK_1_ID.toString()))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.totalPages").value(1));
    }

    @Test
    void searchesBooksByKeyword() throws Exception {
        mockMvc.perform(get("/api/v1/books").param("q", "Clean"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].title").value("Clean Architecture"))
                .andExpect(jsonPath("$.totalElements").value(1));
    }

    @Test
    void getsBookByIdAndHandlesNotFoundAndInvalidUuid() throws Exception {
        mockMvc.perform(get("/api/v1/books/{bookId}", BOOK_1_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isbn").value("978-0134494166"));

        mockMvc.perform(get("/api/v1/books/{bookId}", UUID.randomUUID())
                        .header(CorrelationIdConstants.CORRELATION_ID_HEADER, "corr-404"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.type").value("https://library.local/errors/resource-not-found"))
                .andExpect(jsonPath("$.correlationId").value("corr-404"));

        mockMvc.perform(get("/api/v1/books/invalid-uuid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("https://library.local/errors/bad-request"));
    }

    @Test
    void createsBookAndRejectsDuplicateAndInvalidPayload() throws Exception {
        String validBody = """
                {
                  "isbn": "978-0134685991",
                  "title": "Effective Java",
                  "author": "Joshua Bloch",
                  "category": "Java Programming",
                  "publishedYear": 2018
                }
                """;
        mockMvc.perform(post("/api/v1/books")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.title").value("Effective Java"));

        mockMvc.perform(post("/api/v1/books")
                        .header(CorrelationIdConstants.CORRELATION_ID_HEADER, "corr-dup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("https://library.local/errors/duplicate-resource"))
                .andExpect(jsonPath("$.correlationId").value("corr-dup"));

        String invalidBody = """
                {
                  "isbn": "",
                  "title": "",
                  "author": "",
                  "category": ""
                }
                """;
        mockMvc.perform(post("/api/v1/books")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalidBody))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("https://library.local/errors/validation-error"))
                .andExpect(jsonPath("$.errors.isbn").exists())
                .andExpect(jsonPath("$.errors.title").exists());
    }

    @Test
    void returnsHelloWorld() throws Exception {
        mockMvc.perform(get("/api/v1/books/hello"))
                .andExpect(status().isOk())
                .andExpect(content().string("Hello world!"));
    }
}
