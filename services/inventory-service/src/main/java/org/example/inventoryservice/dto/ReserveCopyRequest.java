package org.example.inventoryservice.dto;

import jakarta.validation.constraints.NotNull;

import java.util.UUID;

public record ReserveCopyRequest(
        @NotNull(message = "bookId is required")
        UUID bookId
) {
}
