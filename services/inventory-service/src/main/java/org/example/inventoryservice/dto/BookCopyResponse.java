package org.example.inventoryservice.dto;

import org.example.inventoryservice.entity.BookCopy;
import org.example.inventoryservice.entity.CopyStatus;

import java.time.Instant;
import java.util.UUID;

public record BookCopyResponse(
        UUID id,
        UUID bookId,
        String copyCode,
        CopyStatus status,
        Instant updatedAt
) {

    public static BookCopyResponse from(BookCopy copy) {
        return new BookCopyResponse(
                copy.getId(),
                copy.getBookId(),
                copy.getCopyCode(),
                copy.getStatus(),
                copy.getUpdatedAt()
        );
    }
}
