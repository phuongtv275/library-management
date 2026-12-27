package org.example.circulationservice.client.dto;

import java.util.UUID;

public record MemberEligibilityClientResponse(
        UUID memberId,
        boolean eligible,
        String cardStatus,
        int maxActiveLoans
) {
}
