package org.example.memberservice.dto;

import jakarta.validation.constraints.NotNull;
import org.example.memberservice.entity.CardStatus;

public record UpdateMemberStatusRequest(
        @NotNull(message = "cardStatus is required")
        CardStatus cardStatus
) {
}
