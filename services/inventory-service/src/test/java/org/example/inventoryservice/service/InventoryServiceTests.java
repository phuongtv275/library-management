package org.example.inventoryservice.service;

import org.example.inventoryservice.dto.BookAvailabilityResponse;
import org.example.inventoryservice.dto.BookCopyResponse;
import org.example.inventoryservice.dto.CreateCopyRequest;
import org.example.inventoryservice.entity.BookCopy;
import org.example.inventoryservice.entity.CopyStatus;
import org.example.inventoryservice.repository.BookCopyRepository;
import org.example.inventoryservice.service.impl.InventoryServiceImpl;
import org.example.observability.exception.LibraryErrorCode;
import org.example.observability.exception.LibraryException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InventoryServiceTests {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-27T08:00:00Z");

    @Mock
    private BookCopyRepository bookCopyRepository;

    private InventoryService inventoryService;

    @BeforeEach
    void setUp() {
        Clock fixedClock = Clock.fixed(FIXED_NOW, ZoneOffset.UTC);
        inventoryService = new InventoryServiceImpl(bookCopyRepository, fixedClock);
    }

    @Test
    void addCopyCreatesAvailableCopyWithNullInitialVersion() {
        UUID bookId = UUID.randomUUID();
        CreateCopyRequest request = new CreateCopyRequest(bookId, " CA-002 ");
        when(bookCopyRepository.existsByCopyCodeIgnoreCase("CA-002")).thenReturn(false);
        when(bookCopyRepository.saveAndFlush(any(BookCopy.class))).thenAnswer(inv -> {
            BookCopy copy = inv.getArgument(0);
            assertThat(copy.getVersion()).isNull();
            return copy;
        });

        BookCopyResponse response = inventoryService.addCopy(request);

        assertThat(response.id()).isNotNull();
        assertThat(response.bookId()).isEqualTo(bookId);
        assertThat(response.copyCode()).isEqualTo("CA-002");
        assertThat(response.status()).isEqualTo(CopyStatus.AVAILABLE);
        assertThat(response.updatedAt()).isEqualTo(FIXED_NOW);
    }

    @Test
    void addCopyThrowsDuplicateWhenCopyCodeExists() {
        UUID bookId = UUID.randomUUID();
        CreateCopyRequest request = new CreateCopyRequest(bookId, "CA-001");
        when(bookCopyRepository.existsByCopyCodeIgnoreCase("CA-001")).thenReturn(true);

        assertThatThrownBy(() -> inventoryService.addCopy(request))
                .isInstanceOf(LibraryException.class)
                .extracting(ex -> ((LibraryException) ex).getErrorCode())
                .isEqualTo(LibraryErrorCode.DUPLICATE_RESOURCE);
    }

    @Test
    void addCopyTranslatesUniqueConstraintViolationToDuplicate() {
        UUID bookId = UUID.randomUUID();
        CreateCopyRequest request = new CreateCopyRequest(bookId, "CA-001");
        when(bookCopyRepository.existsByCopyCodeIgnoreCase("CA-001")).thenReturn(false);
        when(bookCopyRepository.saveAndFlush(any(BookCopy.class)))
                .thenThrow(new DataIntegrityViolationException("unique copy_code"));

        assertThatThrownBy(() -> inventoryService.addCopy(request))
                .isInstanceOf(LibraryException.class)
                .extracting(ex -> ((LibraryException) ex).getErrorCode())
                .isEqualTo(LibraryErrorCode.DUPLICATE_RESOURCE);
    }

    @Test
    void getBookAvailabilityReturnsCountsAndHandlesUnknownBook() {
        UUID bookId = UUID.randomUUID();
        when(bookCopyRepository.countByBookId(bookId)).thenReturn(3L);
        when(bookCopyRepository.countByBookIdAndStatus(bookId, CopyStatus.AVAILABLE)).thenReturn(2L);

        BookAvailabilityResponse availability = inventoryService.getBookAvailability(bookId);
        assertThat(availability.bookId()).isEqualTo(bookId);
        assertThat(availability.totalCopies()).isEqualTo(3L);
        assertThat(availability.availableCopies()).isEqualTo(2L);

        UUID unknownBookId = UUID.randomUUID();
        when(bookCopyRepository.countByBookId(unknownBookId)).thenReturn(0L);
        when(bookCopyRepository.countByBookIdAndStatus(unknownBookId, CopyStatus.AVAILABLE)).thenReturn(0L);

        BookAvailabilityResponse empty = inventoryService.getBookAvailability(unknownBookId);
        assertThat(empty.totalCopies()).isZero();
        assertThat(empty.availableCopies()).isZero();
    }
}
