package org.example.catalogservice.api;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/books")
public class BookStubController {

    private static final Logger LOG = LoggerFactory.getLogger(BookStubController.class);

    @GetMapping
    public ResponseEntity<List<Map<String, Object>>> listBooks() {
        LOG.info("Listing books (stub endpoint)");
        return ResponseEntity.ok(List.of());
    }
}
