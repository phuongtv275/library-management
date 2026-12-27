package org.example.memberservice.dto;

import org.example.memberservice.entity.CardStatus;

import java.util.UUID;

public record MemberEligibilityResponse(
        UUID memberId,
        boolean eligible,
        CardStatus cardStatus,
        int maxActiveLoans
) {
}
