package org.example.catalogservice.service;

import org.example.catalogservice.dto.BookResponse;
import org.example.catalogservice.dto.CreateBookRequest;
import org.example.observability.web.PagedResponse;
import org.springframework.data.domain.Pageable;

import java.util.UUID;

public interface BookService {

    BookResponse createBook(CreateBookRequest request);

    PagedResponse<BookResponse> searchBooks(String keyword, Pageable pageable);

    BookResponse getBookById(UUID bookId);
}
