package org.example.inventoryservice.dto;

import java.util.UUID;

public record BookAvailabilityResponse(
        UUID bookId,
        long totalCopies,
        long availableCopies
) {
}
