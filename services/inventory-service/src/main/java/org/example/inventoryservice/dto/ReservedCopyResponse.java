package org.example.inventoryservice.dto;

import org.example.inventoryservice.entity.BookCopy;
import org.example.inventoryservice.entity.CopyStatus;

import java.util.UUID;

public record ReservedCopyResponse(
        UUID copyId,
        UUID bookId,
        String copyCode,
        CopyStatus status
) {

    public static ReservedCopyResponse from(BookCopy copy) {
        return new ReservedCopyResponse(
                copy.getId(),
                copy.getBookId(),
                copy.getCopyCode(),
                copy.getStatus()
        );
    }
}
