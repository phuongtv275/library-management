package org.example.catalogservice.service.impl;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.catalogservice.dto.BookResponse;
import org.example.catalogservice.dto.CreateBookRequest;
import org.example.catalogservice.entity.Book;
import org.example.catalogservice.repository.BookRepository;
import org.example.catalogservice.service.BookService;
import org.example.observability.exception.LibraryErrorCode;
import org.example.observability.exception.LibraryException;
import org.example.observability.web.PagedResponse;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class BookServiceImpl implements BookService {

    private final BookRepository bookRepository;
    private final Clock clock;

    @Override
    @Transactional
    public BookResponse createBook(CreateBookRequest request) {
        String isbn = request.isbn().trim();
        if (bookRepository.existsByIsbnIgnoreCase(isbn)) {
            throw new LibraryException(
                    LibraryErrorCode.DUPLICATE_RESOURCE,
                    "Book with ISBN " + isbn + " already exists."
            );
        }

        Book book = Book.builder()
                .id(UUID.randomUUID())
                .isbn(isbn)
                .title(request.title().trim())
                .author(request.author().trim())
                .category(request.category().trim())
                .publishedYear(request.publishedYear())
                .createdAt(Instant.now(clock))
                .build();

        try {
            Book saved = bookRepository.saveAndFlush(book);
            log.info("Created book id={} isbn={}", saved.getId(), saved.getIsbn());
            return BookResponse.from(saved);
        } catch (DataIntegrityViolationException ex) {
            throw new LibraryException(
                    LibraryErrorCode.DUPLICATE_RESOURCE,
                    "Book with ISBN " + isbn + " already exists.",
                    ex
            );
        }
    }

    @Override
    @Transactional(readOnly = true)
    public PagedResponse<BookResponse> searchBooks(String keyword, Pageable pageable) {
        Page<Book> page;
        if (keyword == null || keyword.isBlank()) {
            page = bookRepository.findAll(pageable);
        } else {
            page = bookRepository.searchByKeyword(keyword.trim(), pageable);
        }

        List<BookResponse> content = page.getContent().stream()
                .map(BookResponse::from)
                .toList();

        return PagedResponse.of(
                content,
                page.getNumber(),
                page.getSize(),
                page.getTotalElements(),
                page.getTotalPages()
        );
    }

    @Override
    @Transactional(readOnly = true)
    public BookResponse getBookById(UUID bookId) {
        Book book = bookRepository.findById(bookId)
                .orElseThrow(() -> new LibraryException(
                        LibraryErrorCode.RESOURCE_NOT_FOUND,
                        "Book " + bookId + " was not found."
                ));
        return BookResponse.from(book);
    }
}
