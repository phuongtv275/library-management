package org.example.inventoryservice.service;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.example.inventoryservice.dto.BookAvailabilityResponse;
import org.example.inventoryservice.dto.BookCopyResponse;
import org.example.inventoryservice.dto.CreateCopyRequest;
import org.example.inventoryservice.dto.ReservedCopyResponse;
import org.example.inventoryservice.entity.BookCopy;
import org.example.inventoryservice.entity.CopyStatus;
import org.example.inventoryservice.metrics.InventoryMetrics;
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
import java.util.Optional;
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

    private SimpleMeterRegistry meterRegistry;
    private InventoryService inventoryService;

    @BeforeEach
    void setUp() {
        meterRegistry = new SimpleMeterRegistry();
        InventoryMetrics metrics = new InventoryMetrics(meterRegistry);
        Clock fixedClock = Clock.fixed(FIXED_NOW, ZoneOffset.UTC);
        inventoryService = new InventoryServiceImpl(bookCopyRepository, metrics, fixedClock);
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

    @Test
    void reserveMarksCopyBorrowedOrIncrementsConflictMetric() {
        UUID bookId = UUID.randomUUID();
        UUID copyId = UUID.randomUUID();
        BookCopy available = BookCopy.builder()
                .id(copyId)
                .bookId(bookId)
                .copyCode("CA-001")
                .status(CopyStatus.AVAILABLE)
                .version(0L)
                .updatedAt(FIXED_NOW)
                .build();
        when(bookCopyRepository.findFirstAvailableForUpdateSkipLocked(bookId)).thenReturn(Optional.of(available));
        when(bookCopyRepository.saveAndFlush(any(BookCopy.class))).thenAnswer(inv -> inv.getArgument(0));

        ReservedCopyResponse reserved = inventoryService.reserveAvailableCopy(bookId);
        assertThat(reserved.copyId()).isEqualTo(copyId);
        assertThat(reserved.status()).isEqualTo(CopyStatus.BORROWED);

        when(bookCopyRepository.findFirstAvailableForUpdateSkipLocked(bookId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> inventoryService.reserveAvailableCopy(bookId))
                .isInstanceOf(LibraryException.class)
                .extracting(ex -> ((LibraryException) ex).getErrorCode())
                .isEqualTo(LibraryErrorCode.OUT_OF_STOCK);
        assertThat(meterRegistry.counter("library.inventory.reserve.conflicts").count()).isEqualTo(1.0);
    }

    @Test
    void releaseTransitionsBorrowedToAvailableAndGuardsInvalidStates() {
        UUID copyId = UUID.randomUUID();
        BookCopy borrowed = BookCopy.builder()
                .id(copyId)
                .bookId(UUID.randomUUID())
                .copyCode("CA-001")
                .status(CopyStatus.BORROWED)
                .version(1L)
                .updatedAt(FIXED_NOW)
                .build();
        when(bookCopyRepository.findById(copyId)).thenReturn(Optional.of(borrowed));
        when(bookCopyRepository.saveAndFlush(any(BookCopy.class))).thenAnswer(inv -> inv.getArgument(0));

        BookCopyResponse released = inventoryService.releaseCopy(copyId);
        assertThat(released.status()).isEqualTo(CopyStatus.AVAILABLE);

        when(bookCopyRepository.findById(copyId)).thenReturn(Optional.of(borrowed));
        assertThatThrownBy(() -> inventoryService.releaseCopy(copyId))
                .isInstanceOf(LibraryException.class)
                .extracting(ex -> ((LibraryException) ex).getErrorCode())
                .isEqualTo(LibraryErrorCode.STATE_CONFLICT);

        UUID missingId = UUID.randomUUID();
        when(bookCopyRepository.findById(missingId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> inventoryService.releaseCopy(missingId))
                .isInstanceOf(LibraryException.class)
                .extracting(ex -> ((LibraryException) ex).getErrorCode())
                .isEqualTo(LibraryErrorCode.RESOURCE_NOT_FOUND);
    }
}
