package org.example.catalogservice.dto;

import org.example.catalogservice.entity.Book;

import java.time.Instant;
import java.util.UUID;

public record BookResponse(
        UUID id,
        String isbn,
        String title,
        String author,
        String category,
        Integer publishedYear,
        Instant createdAt
) {

    public static BookResponse from(Book book) {
        return new BookResponse(
                book.getId(),
                book.getIsbn(),
                book.getTitle(),
                book.getAuthor(),
                book.getCategory(),
                book.getPublishedYear(),
                book.getCreatedAt()
        );
    }
}
