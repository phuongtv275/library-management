package org.example.catalogservice.repository;

import org.example.catalogservice.entity.Book;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
class BookRepositoryTests {

    @Autowired
    private BookRepository bookRepository;

    @BeforeEach
    void seedBooks() {
        bookRepository.deleteAll();
        bookRepository.save(Book.builder()
                .id(UUID.fromString("10000000-0000-0000-0000-000000000001"))
                .isbn("978-0134494166")
                .title("Clean Architecture")
                .author("Robert C. Martin")
                .category("Software Engineering")
                .publishedYear(2017)
                .createdAt(Instant.parse("2026-12-27T08:00:00Z"))
                .build());
        bookRepository.save(Book.builder()
                .id(UUID.fromString("10000000-0000-0000-0000-000000000002"))
                .isbn("978-0134685991")
                .title("Effective Java")
                .author("Joshua Bloch")
                .category("Java Programming")
                .publishedYear(2018)
                .createdAt(Instant.parse("2026-12-27T08:00:00Z"))
                .build());
    }

    @Test
    void searchByKeywordMatchesTitleAuthorAndIsbnCaseInsensitively() {
        Page<Book> byTitle = bookRepository.searchByKeyword("clean", PageRequest.of(0, 10));
        assertThat(byTitle.getContent()).extracting(Book::getTitle).containsExactly("Clean Architecture");

        Page<Book> byAuthor = bookRepository.searchByKeyword("bloch", PageRequest.of(0, 10));
        assertThat(byAuthor.getContent()).extracting(Book::getTitle).containsExactly("Effective Java");

        Page<Book> byIsbn = bookRepository.searchByKeyword("0134494166", PageRequest.of(0, 10));
        assertThat(byIsbn.getContent()).extracting(Book::getTitle).containsExactly("Clean Architecture");
    }

    @Test
    void existsByIsbnIgnoreCaseDetectsDuplicate() {
        assertThat(bookRepository.existsByIsbnIgnoreCase("978-0134494166")).isTrue();
        assertThat(bookRepository.existsByIsbnIgnoreCase("978-9999999999")).isFalse();
    }
}
