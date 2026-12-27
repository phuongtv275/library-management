package org.example.catalogservice.service;

import org.example.catalogservice.dto.BookResponse;
import org.example.catalogservice.dto.CreateBookRequest;
import org.example.catalogservice.entity.Book;
import org.example.catalogservice.repository.BookRepository;
import org.example.catalogservice.service.impl.BookServiceImpl;
import org.example.observability.exception.LibraryErrorCode;
import org.example.observability.exception.LibraryException;
import org.example.observability.web.PagedResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BookServiceTests {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-27T08:00:00Z");

    @Mock
    private BookRepository bookRepository;

    private BookService bookService;

    @BeforeEach
    void setUp() {
        Clock fixedClock = Clock.fixed(FIXED_NOW, ZoneOffset.UTC);
        bookService = new BookServiceImpl(bookRepository, fixedClock);
    }

    @Test
    void createBookTrimsFieldsAndPersistsWithClockTimestamp() {
        CreateBookRequest request = new CreateBookRequest(
                " 978-0134494166 ",
                " Clean Architecture ",
                " Robert C. Martin ",
                " Software Engineering ",
                2017
        );
        when(bookRepository.existsByIsbnIgnoreCase("978-0134494166")).thenReturn(false);
        when(bookRepository.saveAndFlush(any(Book.class))).thenAnswer(inv -> inv.getArgument(0));

        BookResponse response = bookService.createBook(request);

        assertThat(response.id()).isNotNull();
        assertThat(response.isbn()).isEqualTo("978-0134494166");
        assertThat(response.title()).isEqualTo("Clean Architecture");
        assertThat(response.author()).isEqualTo("Robert C. Martin");
        assertThat(response.category()).isEqualTo("Software Engineering");
        assertThat(response.publishedYear()).isEqualTo(2017);
        assertThat(response.createdAt()).isEqualTo(FIXED_NOW);
    }

    @Test
    void createBookThrowsDuplicateWhenIsbnExists() {
        CreateBookRequest request = new CreateBookRequest(
                "978-0134494166", "Clean Architecture", "Robert C. Martin", "Software Engineering", 2017
        );
        when(bookRepository.existsByIsbnIgnoreCase("978-0134494166")).thenReturn(true);

        assertThatThrownBy(() -> bookService.createBook(request))
                .isInstanceOf(LibraryException.class)
                .extracting(ex -> ((LibraryException) ex).getErrorCode())
                .isEqualTo(LibraryErrorCode.DUPLICATE_RESOURCE);
    }

    @Test
    void createBookTranslatesUniqueConstraintViolationToDuplicate() {
        CreateBookRequest request = new CreateBookRequest(
                "978-0134494166", "Clean Architecture", "Robert C. Martin", "Software Engineering", 2017
        );
        when(bookRepository.existsByIsbnIgnoreCase("978-0134494166")).thenReturn(false);
        when(bookRepository.saveAndFlush(any(Book.class)))
                .thenThrow(new DataIntegrityViolationException("unique isbn"));

        assertThatThrownBy(() -> bookService.createBook(request))
                .isInstanceOf(LibraryException.class)
                .extracting(ex -> ((LibraryException) ex).getErrorCode())
                .isEqualTo(LibraryErrorCode.DUPLICATE_RESOURCE);
    }

    @Test
    void searchBooksUsesFindAllWhenKeywordIsBlank() {
        Pageable pageable = PageRequest.of(0, 20);
        Book book = sampleBook(UUID.randomUUID(), "978-0134494166", "Clean Architecture");
        Page<Book> page = new PageImpl<>(List.of(book), pageable, 1);
        when(bookRepository.findAll(pageable)).thenReturn(page);

        PagedResponse<BookResponse> response = bookService.searchBooks("   ", pageable);

        verify(bookRepository).findAll(pageable);
        assertThat(response.content()).hasSize(1);
        assertThat(response.totalElements()).isEqualTo(1);
        assertThat(response.page()).isZero();
        assertThat(response.size()).isEqualTo(20);
        assertThat(response.totalPages()).isEqualTo(1);
    }

    @Test
    void searchBooksUsesKeywordQueryWhenPresent() {
        Pageable pageable = PageRequest.of(0, 10);
        Book book = sampleBook(UUID.randomUUID(), "978-0134685991", "Effective Java");
        when(bookRepository.searchByKeyword("Effective", pageable))
                .thenReturn(new PageImpl<>(List.of(book), pageable, 1));

        PagedResponse<BookResponse> response = bookService.searchBooks("  Effective  ", pageable);

        verify(bookRepository).searchByKeyword("Effective", pageable);
        assertThat(response.content()).extracting(BookResponse::title).containsExactly("Effective Java");
    }

    @Test
    void getBookByIdReturnsBookOrThrowsNotFound() {
        UUID id = UUID.randomUUID();
        Book book = sampleBook(id, "978-0134494166", "Clean Architecture");
        when(bookRepository.findById(id)).thenReturn(Optional.of(book));

        BookResponse found = bookService.getBookById(id);
        assertThat(found.id()).isEqualTo(id);

        UUID missingId = UUID.randomUUID();
        when(bookRepository.findById(missingId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> bookService.getBookById(missingId))
                .isInstanceOf(LibraryException.class)
                .extracting(ex -> ((LibraryException) ex).getErrorCode())
                .isEqualTo(LibraryErrorCode.RESOURCE_NOT_FOUND);
    }

    private Book sampleBook(UUID id, String isbn, String title) {
        return Book.builder()
                .id(id)
                .isbn(isbn)
                .title(title)
                .author("Author")
                .category("Category")
                .publishedYear(2020)
                .createdAt(FIXED_NOW)
                .build();
    }
}
