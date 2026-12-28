package org.example.circulationservice.service.impl;

import feign.FeignException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.circulationservice.client.InventoryClient;
import org.example.circulationservice.client.MemberClient;
import org.example.circulationservice.client.dto.MemberEligibilityClientResponse;
import org.example.circulationservice.client.dto.ReserveCopyClientRequest;
import org.example.circulationservice.client.dto.ReservedCopyClientResponse;
import org.example.circulationservice.dto.CreateLoanRequest;
import org.example.circulationservice.dto.LoanCreationResult;
import org.example.circulationservice.dto.LoanResponse;
import org.example.circulationservice.dto.ReminderTriggerResponse;
import org.example.circulationservice.dto.ReturnLoanRequest;
import org.example.circulationservice.entity.IdempotencyKey;
import org.example.circulationservice.entity.Loan;
import org.example.circulationservice.entity.LoanStatus;
import org.example.circulationservice.metrics.CirculationMetrics;
import org.example.circulationservice.producer.LoanEventProducer;
import org.example.circulationservice.producer.LoanReminderEvent;
import org.example.circulationservice.producer.LoanReturnedEvent;
import org.example.circulationservice.repository.LoanRepository;
import org.example.circulationservice.service.LoanService;
import org.example.circulationservice.service.LoanTxManager;
import org.example.observability.CorrelationIdConstants;
import org.example.observability.exception.LibraryErrorCode;
import org.example.observability.exception.LibraryException;
import org.slf4j.MDC;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class LoanServiceImpl implements LoanService {

    private static final int DEFAULT_LOAN_DAYS = 14;
    private static final int RENEW_EXTENSION_DAYS = 7;
    private static final int MAX_RENEW_COUNT = 2;
    private static final int MAX_IDEMPOTENCY_KEY_LENGTH = 255;
    private static final int MAX_REMINDER_WITHIN_DAYS = 365;

    private final LoanTxManager loanTxManager;
    private final LoanRepository loanRepository;
    private final MemberClient memberClient;
    private final InventoryClient inventoryClient;
    private final CirculationMetrics circulationMetrics;
    private final LoanEventProducer loanEventProducer;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Override
    public LoanCreationResult createLoan(String idempotencyKey, CreateLoanRequest request) {
        String key = validateIdempotencyKey(idempotencyKey);
        int effectiveLoanDays = request.loanDays() != null ? request.loanDays() : DEFAULT_LOAN_DAYS;
        String requestHash = sha256(request.memberId() + "|" + request.bookId() + "|" + effectiveLoanDays);

        // 1. Check idempotency cache before invoking downstream services
        Optional<LoanCreationResult> cached = checkExistingIdempotency(key, requestHash);
        if (cached.isPresent()) {
            log.info("Replaying idempotent loan response key={} status={}", key, cached.get().statusCode());
            return cached.get();
        }

        // 2. Check member eligibility (outside DB transaction)
        MemberEligibilityClientResponse eligibility = fetchMemberEligibility(request.memberId());
        if (!eligibility.eligible()) {
            String detail = "Member " + request.memberId() + " card is not eligible (status=" + eligibility.cardStatus() + ").";
            return cacheAndReturnProblem(key, requestHash, LibraryErrorCode.BUSINESS_RULE_VIOLATION, detail);
        }

        long activeLoans = loanTxManager.countActiveLoans(request.memberId());
        if (activeLoans >= eligibility.maxActiveLoans()) {
            String detail = "Member " + request.memberId() + " has reached the maximum active loans limit ("
                    + eligibility.maxActiveLoans() + ").";
            return cacheAndReturnProblem(key, requestHash, LibraryErrorCode.BUSINESS_RULE_VIOLATION, detail);
        }

        // 3. Reserve book copy with pessimistic SKIP LOCKED in inventory-service (outside DB transaction)
        ReservedCopyClientResponse reserved = reserveBookCopy(key, requestHash, request.bookId());
        if (reserved == null) {
            return checkExistingIdempotency(key, requestHash)
                    .orElseThrow(() -> new LibraryException(
                            LibraryErrorCode.OUT_OF_STOCK,
                            "Book " + request.bookId() + " currently has 0 available copies."
                    ));
        }

        // 4. Persist loan and idempotency record inside short REQUIRES_NEW transaction
        Instant borrowedAt = Instant.now(clock);
        Instant dueDate = borrowedAt.plus(effectiveLoanDays, ChronoUnit.DAYS);
        Loan loan = Loan.builder()
                .id(UUID.randomUUID())
                .memberId(request.memberId())
                .bookId(request.bookId())
                .copyId(reserved.copyId())
                .borrowedAt(borrowedAt)
                .dueDate(dueDate)
                .returnedAt(null)
                .renewCount(0)
                .status(LoanStatus.ACTIVE)
                .build();

        String responseBody = writeJson(LoanResponse.from(loan));
        IdempotencyKey record = IdempotencyKey.builder()
                .idempotencyKey(key)
                .requestHash(requestHash)
                .responseStatus(201)
                .responseBody(responseBody)
                .createdAt(borrowedAt)
                .build();

        try {
            loanTxManager.saveLoanAndIdempotency(loan, record);
            circulationMetrics.incrementLoansCreated();
            log.info("Created loan id={} memberId={} bookId={} copyId={} dueDate={}",
                    loan.getId(), loan.getMemberId(), loan.getBookId(), loan.getCopyId(), loan.getDueDate());
            return new LoanCreationResult(201, responseBody, false);
        } catch (RuntimeException ex) {
            // Compensating action so copy does not remain stuck in BORROWED
            releaseCopySafely(reserved.copyId());

            Optional<LoanCreationResult> raced = checkExistingIdempotency(key, requestHash);
            if (raced.isPresent()) {
                return raced.get();
            }
            if (ex instanceof DataIntegrityViolationException) {
                throw new LibraryException(
                        LibraryErrorCode.STATE_CONFLICT,
                        "Loan creation conflicted with an existing active loan for copy " + reserved.copyId() + ".",
                        ex
                );
            }
            throw ex;
        }
    }

    @Override
    @Transactional
    public LoanResponse renewLoan(UUID loanId) {
        Loan loan = loanRepository.findByIdForUpdate(loanId)
                .orElseThrow(() -> new LibraryException(
                        LibraryErrorCode.RESOURCE_NOT_FOUND,
                        "Loan " + loanId + " was not found."
                ));

        if (loan.getStatus() != LoanStatus.ACTIVE) {
            throw new LibraryException(
                    LibraryErrorCode.BUSINESS_RULE_VIOLATION,
                    "Loan " + loanId + " cannot be renewed because status is " + loan.getStatus() + "."
            );
        }

        if (Instant.now(clock).isAfter(loan.getDueDate())) {
            throw new LibraryException(
                    LibraryErrorCode.BUSINESS_RULE_VIOLATION,
                    "Loan " + loanId + " is already overdue and cannot be renewed."
            );
        }

        if (loan.getRenewCount() >= MAX_RENEW_COUNT) {
            throw new LibraryException(
                    LibraryErrorCode.BUSINESS_RULE_VIOLATION,
                    "Loan " + loanId + " has already reached the maximum renewal limit (" + MAX_RENEW_COUNT + ")."
            );
        }

        loan.setDueDate(loan.getDueDate().plus(RENEW_EXTENSION_DAYS, ChronoUnit.DAYS));
        loan.setRenewCount(loan.getRenewCount() + 1);
        Loan saved = loanRepository.saveAndFlush(loan);
        log.info("Renewed loan id={} renewCount={} newDueDate={}",
                saved.getId(), saved.getRenewCount(), saved.getDueDate());
        return LoanResponse.from(saved);
    }

    @Override
    public LoanResponse returnLoan(UUID loanId, ReturnLoanRequest request) {
        Loan existing = loanTxManager.findLoanById(loanId)
                .orElseThrow(() -> new LibraryException(
                        LibraryErrorCode.RESOURCE_NOT_FOUND,
                        "Loan " + loanId + " was not found."
                ));

        if (existing.getStatus() != LoanStatus.ACTIVE) {
            throw new LibraryException(
                    LibraryErrorCode.STATE_CONFLICT,
                    "Loan " + loanId + " has already been returned."
            );
        }

        Instant returnedAt = (request != null && request.simulatedReturnedAt() != null)
                ? request.simulatedReturnedAt()
                : Instant.now(clock);

        // Release copy in inventory-service outside DB transaction
        try {
            inventoryClient.releaseCopy(existing.getCopyId());
        } catch (FeignException ex) {
            log.error("Failed to release copyId={} for loanId={}: status={}",
                    existing.getCopyId(), loanId, ex.status(), ex);
            throw new LibraryException(
                    LibraryErrorCode.UPSTREAM_UNAVAILABLE,
                    "Inventory service is currently unavailable. Please retry return.",
                    ex
            );
        }

        Loan saved = loanTxManager.markLoanReturned(loanId, returnedAt);
        circulationMetrics.incrementLoansReturned();
        log.info("Returned loan id={} memberId={} copyId={} dueDate={} returnedAt={}",
                saved.getId(), saved.getMemberId(), saved.getCopyId(), saved.getDueDate(), saved.getReturnedAt());

        LoanReturnedEvent event = new LoanReturnedEvent(
                UUID.randomUUID(),
                "LOAN_RETURNED",
                Instant.now(clock),
                saved.getId(),
                saved.getMemberId(),
                saved.getCopyId(),
                saved.getDueDate(),
                saved.getReturnedAt()
        );
        try {
            loanEventProducer.publishLoanReturned(event);
        } catch (RuntimeException ex) {
            log.error("Loan returned in DB but failed to publish LOAN_RETURNED eventId={} loanId={}",
                    event.eventId(), saved.getId(), ex);
        }

        return LoanResponse.from(saved);
    }

    @Override
    public ReminderTriggerResponse triggerDueReminders(int withinDays) {
        if (withinDays < 0 || withinDays > MAX_REMINDER_WITHIN_DAYS) {
            throw new LibraryException(
                    LibraryErrorCode.BAD_REQUEST,
                    "Query parameter 'withinDays' must be between 0 and 365."
            );
        }

        Instant now = Instant.now(clock);
        Instant cutoff = now.plus(withinDays, ChronoUnit.DAYS);
        List<Loan> candidates = loanTxManager.findActiveLoansDueBy(cutoff);

        int dueSoonPublished = 0;
        int overduePublished = 0;
        for (Loan loan : candidates) {
            if (loan.getDueDate().isBefore(now)) {
                LoanReminderEvent event = new LoanReminderEvent(
                        UUID.randomUUID(),
                        "LOAN_OVERDUE",
                        now,
                        loan.getId(),
                        loan.getMemberId(),
                        loan.getDueDate()
                );
                try {
                    loanEventProducer.publishLoanOverdue(event);
                    overduePublished++;
                } catch (RuntimeException ex) {
                    log.error("Failed to publish LOAN_OVERDUE eventId={} loanId={}", event.eventId(), loan.getId(), ex);
                }
            } else {
                LoanReminderEvent event = new LoanReminderEvent(
                        UUID.randomUUID(),
                        "LOAN_DUE_SOON",
                        now,
                        loan.getId(),
                        loan.getMemberId(),
                        loan.getDueDate()
                );
                try {
                    loanEventProducer.publishLoanDueSoon(event);
                    dueSoonPublished++;
                } catch (RuntimeException ex) {
                    log.error("Failed to publish LOAN_DUE_SOON eventId={} loanId={}", event.eventId(), loan.getId(), ex);
                }
            }
        }

        log.info("Triggered due reminders withinDays={} candidates={} dueSoonPublished={} overduePublished={}",
                withinDays, candidates.size(), dueSoonPublished, overduePublished);
        return new ReminderTriggerResponse(withinDays, dueSoonPublished, overduePublished, now);
    }

    @Override
    @Transactional(readOnly = true)
    public List<LoanResponse> getLoansByMember(UUID memberId) {
        return loanRepository.findByMemberIdOrderByBorrowedAtDesc(memberId).stream()
                .map(LoanResponse::from)
                .toList();
    }

    private String validateIdempotencyKey(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.trim().length() > MAX_IDEMPOTENCY_KEY_LENGTH) {
            throw new LibraryException(
                    LibraryErrorCode.BAD_REQUEST,
                    "Header 'Idempotency-Key' must be non-blank and at most 255 characters."
            );
        }
        return idempotencyKey.trim();
    }

    private Optional<LoanCreationResult> checkExistingIdempotency(String key, String requestHash) {
        Optional<IdempotencyKey> existingOpt = loanTxManager.findIdempotencyKey(key);
        if (existingOpt.isEmpty()) {
            return Optional.empty();
        }
        IdempotencyKey existing = existingOpt.get();
        if (!existing.getRequestHash().equals(requestHash)) {
            throw new LibraryException(
                    LibraryErrorCode.IDEMPOTENCY_CONFLICT,
                    "Idempotency-Key '" + key + "' was already used with a different request payload."
            );
        }
        return Optional.of(new LoanCreationResult(
                existing.getResponseStatus(),
                existing.getResponseBody(),
                existing.getResponseStatus() >= 400
        ));
    }

    private MemberEligibilityClientResponse fetchMemberEligibility(UUID memberId) {
        try {
            return memberClient.getEligibility(memberId);
        } catch (FeignException ex) {
            log.error("Failed to call member-service eligibility for memberId={}: status={}", memberId, ex.status(), ex);
            throw new LibraryException(
                    LibraryErrorCode.UPSTREAM_UNAVAILABLE,
                    "Member service is currently unavailable. Please retry.",
                    ex
            );
        }
    }

    private ReservedCopyClientResponse reserveBookCopy(String key, String requestHash, UUID bookId) {
        try {
            return inventoryClient.reserveCopy(new ReserveCopyClientRequest(bookId));
        } catch (LibraryException ex) {
            if (ex.getErrorCode() == LibraryErrorCode.OUT_OF_STOCK) {
                saveProblemSafely(key, requestHash, LibraryErrorCode.OUT_OF_STOCK, ex.getMessage());
                return null;
            }
            throw ex;
        } catch (FeignException ex) {
            log.error("Failed to call inventory-service reserve for bookId={}: status={}", bookId, ex.status(), ex);
            throw new LibraryException(
                    LibraryErrorCode.UPSTREAM_UNAVAILABLE,
                    "Inventory service is currently unavailable. Please retry.",
                    ex
            );
        }
    }

    private LoanCreationResult cacheAndReturnProblem(
            String key,
            String requestHash,
            LibraryErrorCode errorCode,
            String detail
    ) {
        String problemJson = saveProblemSafely(key, requestHash, errorCode, detail);
        return new LoanCreationResult(errorCode.getStatusCode(), problemJson, true);
    }

    private String saveProblemSafely(String key, String requestHash, LibraryErrorCode errorCode, String detail) {
        Instant now = Instant.now(clock);
        Map<String, Object> problem = new LinkedHashMap<>();
        problem.put("type", errorCode.typeUri().toString());
        problem.put("title", errorCode.getTitle());
        problem.put("status", errorCode.getStatusCode());
        problem.put("detail", detail);
        String correlationId = MDC.get(CorrelationIdConstants.CORRELATION_ID_MDC_KEY);
        if (correlationId != null && !correlationId.isBlank()) {
            problem.put(CorrelationIdConstants.CORRELATION_ID_MDC_KEY, correlationId);
        }
        problem.put("timestamp", now.toString());

        String json = writeJson(problem);
        IdempotencyKey record = IdempotencyKey.builder()
                .idempotencyKey(key)
                .requestHash(requestHash)
                .responseStatus(errorCode.getStatusCode())
                .responseBody(json)
                .createdAt(now)
                .build();
        try {
            loanTxManager.saveIdempotencyIfAbsent(record);
        } catch (RuntimeException ex) {
            log.warn("Could not cache deterministic error response for idempotencyKey={}", key, ex);
        }
        return json;
    }

    private void releaseCopySafely(UUID copyId) {
        try {
            inventoryClient.releaseCopy(copyId);
            log.info("Compensating action released copyId={}", copyId);
        } catch (RuntimeException ex) {
            log.error("Compensating action failed to release copyId={}", copyId, ex);
        }
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to serialize JSON payload", ex);
        }
    }

    private String sha256(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm not available", ex);
        }
    }
}
