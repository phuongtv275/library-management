package org.example.circulationservice.client.dto;

import java.util.UUID;

public record ReservedCopyClientResponse(
        UUID copyId,
        UUID bookId,
        String copyCode,
        String status
) {
}
