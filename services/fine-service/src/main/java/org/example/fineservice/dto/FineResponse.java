package org.example.fineservice.dto;

import org.example.fineservice.entity.Fine;
import org.example.fineservice.entity.FineStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record FineResponse(
        UUID id,
        UUID loanId,
        UUID memberId,
        int overdueDays,
        BigDecimal amount,
        FineStatus status,
        Instant createdAt,
        Instant paidAt
) {

    public static FineResponse from(Fine fine) {
        return new FineResponse(
                fine.getId(),
                fine.getLoanId(),
                fine.getMemberId(),
                fine.getOverdueDays(),
                fine.getAmount(),
                fine.getStatus(),
                fine.getCreatedAt(),
                fine.getPaidAt()
        );
    }
}
