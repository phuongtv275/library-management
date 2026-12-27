package org.example.observability.exception;

public class LibraryException extends RuntimeException {

    private final LibraryErrorCode errorCode;

    public LibraryException(LibraryErrorCode errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public LibraryException(LibraryErrorCode errorCode, String message, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode;
    }

    public LibraryErrorCode getErrorCode() {
        return errorCode;
    }
}
