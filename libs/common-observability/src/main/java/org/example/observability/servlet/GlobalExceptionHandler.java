package org.example.observability.servlet;

import org.example.observability.CorrelationIdConstants;
import org.example.observability.exception.LibraryErrorCode;
import org.example.observability.exception.LibraryException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger LOG = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(LibraryException.class)
    public ProblemDetail handleLibraryException(LibraryException ex) {
        LibraryErrorCode code = ex.getErrorCode();
        String detail = ex.getMessage() != null && !ex.getMessage().isBlank() ? ex.getMessage() : code.getTitle();
        return createProblemDetail(code.getStatusCode(), code.typeUri(), code.getTitle(), detail);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ProblemDetail handleIllegalArgument(IllegalArgumentException ex) {
        return createProblemDetail(
                LibraryErrorCode.BAD_REQUEST.getStatusCode(),
                LibraryErrorCode.BAD_REQUEST.typeUri(),
                LibraryErrorCode.BAD_REQUEST.getTitle(),
                ex.getMessage()
        );
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ProblemDetail handleTypeMismatch(MethodArgumentTypeMismatchException ex) {
        String detail = "Invalid value '" + ex.getValue() + "' for parameter '" + ex.getName() + "'";
        return createProblemDetail(
                LibraryErrorCode.BAD_REQUEST.getStatusCode(),
                LibraryErrorCode.BAD_REQUEST.typeUri(),
                LibraryErrorCode.BAD_REQUEST.getTitle(),
                detail
        );
    }

    @ExceptionHandler(MissingRequestHeaderException.class)
    public ProblemDetail handleMissingHeader(MissingRequestHeaderException ex) {
        return createProblemDetail(
                LibraryErrorCode.BAD_REQUEST.getStatusCode(),
                LibraryErrorCode.BAD_REQUEST.typeUri(),
                LibraryErrorCode.BAD_REQUEST.getTitle(),
                "Required header '" + ex.getHeaderName() + "' is missing"
        );
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ProblemDetail handleMissingParam(MissingServletRequestParameterException ex) {
        return createProblemDetail(
                LibraryErrorCode.BAD_REQUEST.getStatusCode(),
                LibraryErrorCode.BAD_REQUEST.typeUri(),
                LibraryErrorCode.BAD_REQUEST.getTitle(),
                "Required query parameter '" + ex.getParameterName() + "' is missing"
        );
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ProblemDetail handleNotReadable(HttpMessageNotReadableException ex) {
        return createProblemDetail(
                LibraryErrorCode.BAD_REQUEST.getStatusCode(),
                LibraryErrorCode.BAD_REQUEST.typeUri(),
                LibraryErrorCode.BAD_REQUEST.getTitle(),
                "Malformed JSON request body"
        );
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ProblemDetail handleValidation(MethodArgumentNotValidException ex) {
        Map<String, String> fieldErrors = new LinkedHashMap<>();
        for (FieldError error : ex.getBindingResult().getFieldErrors()) {
            fieldErrors.put(error.getField(), error.getDefaultMessage());
        }
        ProblemDetail problem = createProblemDetail(
                LibraryErrorCode.VALIDATION_ERROR.getStatusCode(),
                LibraryErrorCode.VALIDATION_ERROR.typeUri(),
                LibraryErrorCode.VALIDATION_ERROR.getTitle(),
                "Request validation failed"
        );
        problem.setProperty("errors", fieldErrors);
        return problem;
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ProblemDetail handleResponseStatus(ResponseStatusException ex) {
        HttpStatus status = HttpStatus.resolve(ex.getStatusCode().value());
        String title = status != null ? status.getReasonPhrase() : "Error";
        String detail = ex.getReason() != null ? ex.getReason() : title;
        return createProblemDetail(ex.getStatusCode().value(), null, title, detail);
    }

    @ExceptionHandler(Exception.class)
    public ProblemDetail handleUnexpected(Exception ex) {
        LOG.error("Unhandled exception occurred", ex);
        return createProblemDetail(
                LibraryErrorCode.INTERNAL_ERROR.getStatusCode(),
                LibraryErrorCode.INTERNAL_ERROR.typeUri(),
                LibraryErrorCode.INTERNAL_ERROR.getTitle(),
                "An unexpected error occurred"
        );
    }

    private ProblemDetail createProblemDetail(int statusCode, URI type, String title, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatusCode.valueOf(statusCode),
                detail
        );
        if (type != null) {
            problem.setType(type);
        }
        problem.setTitle(title);
        String correlationId = MDC.get(CorrelationIdConstants.CORRELATION_ID_MDC_KEY);
        if (correlationId != null && !correlationId.isBlank()) {
            problem.setProperty(CorrelationIdConstants.CORRELATION_ID_MDC_KEY, correlationId);
        }
        problem.setProperty("timestamp", Instant.now().toString());
        return problem;
    }
}
