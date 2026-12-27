package org.example.inventoryservice.service.impl;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.inventoryservice.dto.BookAvailabilityResponse;
import org.example.inventoryservice.dto.BookCopyResponse;
import org.example.inventoryservice.dto.CreateCopyRequest;
import org.example.inventoryservice.entity.BookCopy;
import org.example.inventoryservice.entity.CopyStatus;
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
}
