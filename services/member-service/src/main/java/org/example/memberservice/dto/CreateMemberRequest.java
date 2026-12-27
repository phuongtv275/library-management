package org.example.memberservice.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreateMemberRequest(
        @NotBlank(message = "memberCode is required")
        @Size(max = 64, message = "memberCode must not exceed 64 characters")
        String memberCode,

        @NotBlank(message = "fullName is required")
        @Size(max = 255, message = "fullName must not exceed 255 characters")
        String fullName,

        @NotBlank(message = "email is required")
        @Email(message = "email must be a valid email address")
        @Size(max = 255, message = "email must not exceed 255 characters")
        String email,

        @Min(value = 1, message = "maxActiveLoans must be at least 1")
        @Max(value = 20, message = "maxActiveLoans must not exceed 20")
        Integer maxActiveLoans
) {
}
