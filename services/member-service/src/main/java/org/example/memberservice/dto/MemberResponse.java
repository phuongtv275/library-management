package org.example.memberservice.dto;

import org.example.memberservice.entity.CardStatus;
import org.example.memberservice.entity.Member;

import java.time.Instant;
import java.util.UUID;

public record MemberResponse(
        UUID id,
        String memberCode,
        String fullName,
        String email,
        CardStatus cardStatus,
        int maxActiveLoans,
        Instant createdAt
) {

    public static MemberResponse from(Member member) {
        return new MemberResponse(
                member.getId(),
                member.getMemberCode(),
                member.getFullName(),
                member.getEmail(),
                member.getCardStatus(),
                member.getMaxActiveLoans(),
                member.getCreatedAt()
        );
    }
}
