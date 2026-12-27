package org.example.inventoryservice.service.impl;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.inventoryservice.dto.BookAvailabilityResponse;
import org.example.inventoryservice.dto.BookCopyResponse;
import org.example.inventoryservice.dto.CreateCopyRequest;
import org.example.inventoryservice.dto.ReservedCopyResponse;
import org.example.inventoryservice.entity.BookCopy;
import org.example.inventoryservice.entity.CopyStatus;
import org.example.inventoryservice.metrics.InventoryMetrics;
import org.example.inventoryservice.repository.BookCopyRepository;
import org.example.inventoryservice.service.InventoryService;
import org.example.observability.exception.LibraryErrorCode;
import org.example.observability.exception.LibraryException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class InventoryServiceImpl implements InventoryService {

    private final BookCopyRepository bookCopyRepository;
    private final InventoryMetrics inventoryMetrics;
    private final Clock clock;

    @Override
    @Transactional
    public BookCopyResponse addCopy(CreateCopyRequest request) {
        String copyCode = request.copyCode().trim();
        if (bookCopyRepository.existsByCopyCodeIgnoreCase(copyCode)) {
            throw new LibraryException(
                    LibraryErrorCode.DUPLICATE_RESOURCE,
                    "Book copy with code " + copyCode + " already exists."
            );
        }

        BookCopy copy = BookCopy.builder()
                .id(UUID.randomUUID())
                .bookId(request.bookId())
                .copyCode(copyCode)
                .status(CopyStatus.AVAILABLE)
                .version(null)
                .updatedAt(Instant.now(clock))
                .build();

        try {
            BookCopy saved = bookCopyRepository.saveAndFlush(copy);
            log.info("Added book copy id={} bookId={} copyCode={}", saved.getId(), saved.getBookId(), saved.getCopyCode());
            return BookCopyResponse.from(saved);
        } catch (DataIntegrityViolationException ex) {
            throw new LibraryException(
                    LibraryErrorCode.DUPLICATE_RESOURCE,
                    "Book copy with code " + copyCode + " already exists.",
                    ex
            );
        }
    }

    @Override
    @Transactional(readOnly = true)
    public BookAvailabilityResponse getBookAvailability(UUID bookId) {
        long total = bookCopyRepository.countByBookId(bookId);
        long available = bookCopyRepository.countByBookIdAndStatus(bookId, CopyStatus.AVAILABLE);
        return new BookAvailabilityResponse(bookId, total, available);
    }

    @Override
    @Transactional
    public ReservedCopyResponse reserveAvailableCopy(UUID bookId) {
        BookCopy copy = bookCopyRepository.findFirstAvailableForUpdateSkipLocked(bookId)
                .orElseThrow(() -> {
                    inventoryMetrics.incrementReserveConflicts();
                    log.warn("No available copy to reserve for bookId={}", bookId);
                    return new LibraryException(
                            LibraryErrorCode.OUT_OF_STOCK,
                            "Book " + bookId + " currently has 0 available copies."
                    );
                });

        copy.setStatus(CopyStatus.BORROWED);
        copy.setUpdatedAt(Instant.now(clock));
        BookCopy saved = bookCopyRepository.saveAndFlush(copy);
        log.info("Reserved book copy id={} copyCode={} bookId={}", saved.getId(), saved.getCopyCode(), saved.getBookId());
        return ReservedCopyResponse.from(saved);
    }

    @Override
    @Transactional
    public BookCopyResponse releaseCopy(UUID copyId) {
        BookCopy copy = bookCopyRepository.findById(copyId)
                .orElseThrow(() -> new LibraryException(
                        LibraryErrorCode.RESOURCE_NOT_FOUND,
                        "Book copy " + copyId + " was not found."
                ));

        if (copy.getStatus() != CopyStatus.BORROWED) {
            throw new LibraryException(
                    LibraryErrorCode.STATE_CONFLICT,
                    "Book copy " + copyId + " is not currently borrowed (status=" + copy.getStatus() + ")."
            );
        }

        copy.setStatus(CopyStatus.AVAILABLE);
        copy.setUpdatedAt(Instant.now(clock));
        BookCopy saved = bookCopyRepository.saveAndFlush(copy);
        log.info("Released book copy id={} copyCode={} bookId={}", saved.getId(), saved.getCopyCode(), saved.getBookId());
        return BookCopyResponse.from(saved);
    }
}
