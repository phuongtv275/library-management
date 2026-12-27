package org.example.inventoryservice.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public record CreateCopyRequest(
        @NotNull(message = "bookId is required")
        UUID bookId,

        @NotBlank(message = "copyCode is required")
        @Size(max = 64, message = "copyCode must not exceed 64 characters")
        String copyCode
) {
}
