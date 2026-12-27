package org.example.catalogservice.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreateBookRequest(
        @NotBlank(message = "isbn is required")
        @Size(max = 32, message = "isbn must not exceed 32 characters")
        String isbn,

        @NotBlank(message = "title is required")
        @Size(max = 255, message = "title must not exceed 255 characters")
        String title,

        @NotBlank(message = "author is required")
        @Size(max = 255, message = "author must not exceed 255 characters")
        String author,

        @NotBlank(message = "category is required")
        @Size(max = 120, message = "category must not exceed 120 characters")
        String category,

        @Min(value = 1400, message = "publishedYear must be at least 1400")
        @Max(value = 2100, message = "publishedYear must not exceed 2100")
        Integer publishedYear
) {
}
