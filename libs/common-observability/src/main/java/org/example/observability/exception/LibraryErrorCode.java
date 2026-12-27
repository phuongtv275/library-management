package org.example.observability.exception;

import java.net.URI;

public enum LibraryErrorCode {

    BAD_REQUEST(400, "bad-request", "Bad Request"),
    VALIDATION_ERROR(400, "validation-error", "Validation Failed"),
    RESOURCE_NOT_FOUND(404, "resource-not-found", "Resource Not Found"),
    DUPLICATE_RESOURCE(409, "duplicate-resource", "Resource Already Exists"),
    OUT_OF_STOCK(409, "out-of-stock", "No Available Book Copy"),
    STATE_CONFLICT(409, "state-conflict", "Resource State Conflict"),
    IDEMPOTENCY_CONFLICT(409, "idempotency-conflict", "Idempotency Key Conflict"),
    BUSINESS_RULE_VIOLATION(422, "business-rule-violation", "Business Rule Violation"),
    UPSTREAM_UNAVAILABLE(503, "upstream-unavailable", "Dependent Service Unavailable"),
    INTERNAL_ERROR(500, "internal-error", "Internal Server Error");

    private static final String ERROR_TYPE_BASE_URI = "https://library.local/errors/";

    private final int statusCode;
    private final String slug;
    private final String title;

    LibraryErrorCode(int statusCode, String slug, String title) {
        this.statusCode = statusCode;
        this.slug = slug;
        this.title = title;
    }

    public int getStatusCode() {
        return statusCode;
    }

    public String getSlug() {
        return slug;
    }

    public String getTitle() {
        return title;
    }

    public URI typeUri() {
        return URI.create(ERROR_TYPE_BASE_URI + slug);
    }
}
