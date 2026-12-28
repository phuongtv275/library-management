package org.example.circulationservice.service;

import feign.FeignException;
import feign.Request;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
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
import org.example.circulationservice.service.impl.LoanServiceImpl;
import org.example.observability.exception.LibraryErrorCode;
import org.example.observability.exception.LibraryException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LoanServiceTests {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-27T08:00:00Z");
    private static final UUID MEMBER_ID = UUID.fromString("20000000-0000-0000-0000-000000000001");
    private static final UUID BOOK_ID = UUID.fromString("10000000-0000-0000-0000-000000000001");
    private static final UUID COPY_ID = UUID.fromString("40000000-0000-0000-0000-000000000001");

    @Mock
    private LoanTxManager loanTxManager;

    @Mock
    private LoanRepository loanRepository;

    @Mock
    private MemberClient memberClient;

    @Mock
    private InventoryClient inventoryClient;

    @Mock
    private LoanEventProducer loanEventProducer;

    private SimpleMeterRegistry meterRegistry;
    private LoanService loanService;

    @BeforeEach
    void setUp() {
        meterRegistry = new SimpleMeterRegistry();
        CirculationMetrics metrics = new CirculationMetrics(meterRegistry);
        ObjectMapper objectMapper = new ObjectMapper();
        loanService = new LoanServiceImpl(
                loanTxManager,
                loanRepository,
                memberClient,
                inventoryClient,
                metrics,
                loanEventProducer,
                objectMapper,
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC)
        );
    }

    @Test
    void createLoanSucceedsAndIncrementsMetric() {
        CreateLoanRequest request = new CreateLoanRequest(MEMBER_ID, BOOK_ID, 7);
        when(loanTxManager.findIdempotencyKey("key-1")).thenReturn(Optional.empty());
        when(memberClient.getEligibility(MEMBER_ID))
                .thenReturn(new MemberEligibilityClientResponse(MEMBER_ID, true, "ACTIVE", 5));
        when(loanTxManager.countActiveLoans(MEMBER_ID)).thenReturn(1L);
        when(inventoryClient.reserveCopy(new ReserveCopyClientRequest(BOOK_ID)))
                .thenReturn(new ReservedCopyClientResponse(COPY_ID, BOOK_ID, "CA-001", "BORROWED"));
        when(loanTxManager.saveLoanAndIdempotency(any(Loan.class), any(IdempotencyKey.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        LoanCreationResult result = loanService.createLoan("key-1", request);

        assertThat(result.statusCode()).isEqualTo(201);
        assertThat(result.problemResponse()).isFalse();
        assertThat(result.responseBody()).contains("\"dueDate\":\"2027-01-03T08:00:00Z\"");
        assertThat(meterRegistry.counter("library.loans.created").count()).isEqualTo(1.0);
    }

    @Test
    void replaysCachedResponseWhenKeyAndPayloadMatch() throws Exception {
        CreateLoanRequest request = new CreateLoanRequest(MEMBER_ID, BOOK_ID, 7);
        String hash = sha256(MEMBER_ID + "|" + BOOK_ID + "|7");
        IdempotencyKey cached = IdempotencyKey.builder()
                .idempotencyKey("key-replay")
                .requestHash(hash)
                .responseStatus(201)
                .responseBody("{\"loanId\":\"cached\"}")
                .createdAt(FIXED_NOW)
                .build();
        when(loanTxManager.findIdempotencyKey("key-replay")).thenReturn(Optional.of(cached));

        LoanCreationResult result = loanService.createLoan("key-replay", request);

        assertThat(result.statusCode()).isEqualTo(201);
        assertThat(result.responseBody()).isEqualTo("{\"loanId\":\"cached\"}");
        verifyNoInteractions(memberClient, inventoryClient);
    }

    @Test
    void throwsConflictWhenSameKeyHasDifferentPayload() throws Exception {
        CreateLoanRequest request = new CreateLoanRequest(MEMBER_ID, BOOK_ID, 14);
        IdempotencyKey cached = IdempotencyKey.builder()
                .idempotencyKey("key-dup")
                .requestHash(sha256(MEMBER_ID + "|" + BOOK_ID + "|7"))
                .responseStatus(201)
                .responseBody("{}")
                .createdAt(FIXED_NOW)
                .build();
        when(loanTxManager.findIdempotencyKey("key-dup")).thenReturn(Optional.of(cached));

        assertThatThrownBy(() -> loanService.createLoan("key-dup", request))
                .isInstanceOf(LibraryException.class)
                .extracting(ex -> ((LibraryException) ex).getErrorCode())
                .isEqualTo(LibraryErrorCode.IDEMPOTENCY_CONFLICT);
    }

    @Test
    void caches422WhenCardSuspendedAndDoesNotCallInventory() {
        CreateLoanRequest request = new CreateLoanRequest(MEMBER_ID, BOOK_ID, 7);
        when(loanTxManager.findIdempotencyKey("key-susp")).thenReturn(Optional.empty());
        when(memberClient.getEligibility(MEMBER_ID))
                .thenReturn(new MemberEligibilityClientResponse(MEMBER_ID, false, "SUSPENDED", 5));

        LoanCreationResult result = loanService.createLoan("key-susp", request);

        assertThat(result.statusCode()).isEqualTo(422);
        assertThat(result.problemResponse()).isTrue();
        verifyNoInteractions(inventoryClient);
        ArgumentCaptor<IdempotencyKey> captor = ArgumentCaptor.forClass(IdempotencyKey.class);
        verify(loanTxManager).saveIdempotencyIfAbsent(captor.capture());
        assertThat(captor.getValue().getResponseStatus()).isEqualTo(422);
    }

    @Test
    void caches422WhenActiveLoansLimitReached() {
        CreateLoanRequest request = new CreateLoanRequest(MEMBER_ID, BOOK_ID, 7);
        when(loanTxManager.findIdempotencyKey("key-limit")).thenReturn(Optional.empty());
        when(memberClient.getEligibility(MEMBER_ID))
                .thenReturn(new MemberEligibilityClientResponse(MEMBER_ID, true, "ACTIVE", 5));
        when(loanTxManager.countActiveLoans(MEMBER_ID)).thenReturn(5L);

        LoanCreationResult result = loanService.createLoan("key-limit", request);

        assertThat(result.statusCode()).isEqualTo(422);
        assertThat(result.problemResponse()).isTrue();
        verifyNoInteractions(inventoryClient);
    }

    @Test
    void caches409WhenOutOfStock() {
        CreateLoanRequest request = new CreateLoanRequest(MEMBER_ID, BOOK_ID, 7);
        when(loanTxManager.findIdempotencyKey("key-oos")).thenReturn(Optional.empty());
        when(memberClient.getEligibility(MEMBER_ID))
                .thenReturn(new MemberEligibilityClientResponse(MEMBER_ID, true, "ACTIVE", 5));
        when(loanTxManager.countActiveLoans(MEMBER_ID)).thenReturn(0L);
        when(inventoryClient.reserveCopy(any(ReserveCopyClientRequest.class)))
                .thenThrow(new LibraryException(LibraryErrorCode.OUT_OF_STOCK, "0 copies left"));

        assertThatThrownBy(() -> loanService.createLoan("key-oos", request))
                .isInstanceOf(LibraryException.class)
                .extracting(ex -> ((LibraryException) ex).getErrorCode())
                .isEqualTo(LibraryErrorCode.OUT_OF_STOCK);
        verify(loanTxManager).saveIdempotencyIfAbsent(any(IdempotencyKey.class));
    }

    @Test
    void doesNotCacheIdempotencyWhenUpstreamReturns503() {
        CreateLoanRequest request = new CreateLoanRequest(MEMBER_ID, BOOK_ID, 7);
        when(loanTxManager.findIdempotencyKey("key-503")).thenReturn(Optional.empty());
        Request feignReq = Request.create(Request.HttpMethod.GET, "http://member-service/internal", Collections.emptyMap(), null,
                StandardCharsets.UTF_8, null);
        when(memberClient.getEligibility(MEMBER_ID))
                .thenThrow(new FeignException.ServiceUnavailable("down", feignReq, null, Collections.emptyMap()));

        assertThatThrownBy(() -> loanService.createLoan("key-503", request))
                .isInstanceOf(LibraryException.class)
                .extracting(ex -> ((LibraryException) ex).getErrorCode())
                .isEqualTo(LibraryErrorCode.UPSTREAM_UNAVAILABLE);
        verify(loanTxManager, never()).saveIdempotencyIfAbsent(any());
    }

    @Test
    void triggersCompensatingReleaseWhenDbSaveFails() {
        CreateLoanRequest request = new CreateLoanRequest(MEMBER_ID, BOOK_ID, 7);
        when(loanTxManager.findIdempotencyKey("key-db-fail")).thenReturn(Optional.empty());
        when(memberClient.getEligibility(MEMBER_ID))
                .thenReturn(new MemberEligibilityClientResponse(MEMBER_ID, true, "ACTIVE", 5));
        when(loanTxManager.countActiveLoans(MEMBER_ID)).thenReturn(0L);
        when(inventoryClient.reserveCopy(any(ReserveCopyClientRequest.class)))
                .thenReturn(new ReservedCopyClientResponse(COPY_ID, BOOK_ID, "CA-001", "BORROWED"));
        when(loanTxManager.saveLoanAndIdempotency(any(Loan.class), any(IdempotencyKey.class)))
                .thenThrow(new IllegalStateException("DB write failed"));

        assertThatThrownBy(() -> loanService.createLoan("key-db-fail", request))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("DB write failed");
        verify(inventoryClient).releaseCopy(COPY_ID);
    }

    @Test
    void renewLoanExtendsDueDateBySevenDaysAndIncrementsRenewCount() {
        UUID loanId = UUID.randomUUID();
        Instant initialDue = FIXED_NOW.plus(7, ChronoUnit.DAYS);
        Loan loan = Loan.builder()
                .id(loanId)
                .memberId(MEMBER_ID)
                .bookId(BOOK_ID)
                .copyId(COPY_ID)
                .borrowedAt(FIXED_NOW)
                .dueDate(initialDue)
                .renewCount(0)
                .status(LoanStatus.ACTIVE)
                .build();
        when(loanRepository.findByIdForUpdate(loanId)).thenReturn(Optional.of(loan));
        when(loanRepository.saveAndFlush(any(Loan.class))).thenAnswer(inv -> inv.getArgument(0));

        LoanResponse first = loanService.renewLoan(loanId);
        assertThat(first.renewCount()).isEqualTo(1);
        assertThat(first.dueDate()).isEqualTo(initialDue.plus(7, ChronoUnit.DAYS));

        LoanResponse second = loanService.renewLoan(loanId);
        assertThat(second.renewCount()).isEqualTo(2);
        assertThat(second.dueDate()).isEqualTo(initialDue.plus(14, ChronoUnit.DAYS));
    }

    @Test
    void renewLoanThrowsNotFoundWhenMissing() {
        UUID missingId = UUID.randomUUID();
        when(loanRepository.findByIdForUpdate(missingId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> loanService.renewLoan(missingId))
                .isInstanceOf(LibraryException.class)
                .extracting(ex -> ((LibraryException) ex).getErrorCode())
                .isEqualTo(LibraryErrorCode.RESOURCE_NOT_FOUND);
    }

    @Test
    void renewLoanThrows422WhenNotActive() {
        UUID loanId = UUID.randomUUID();
        Loan returned = Loan.builder()
                .id(loanId)
                .memberId(MEMBER_ID)
                .bookId(BOOK_ID)
                .copyId(COPY_ID)
                .borrowedAt(FIXED_NOW.minus(10, ChronoUnit.DAYS))
                .dueDate(FIXED_NOW.plus(4, ChronoUnit.DAYS))
                .returnedAt(FIXED_NOW.minus(1, ChronoUnit.DAYS))
                .renewCount(0)
                .status(LoanStatus.RETURNED)
                .build();
        when(loanRepository.findByIdForUpdate(loanId)).thenReturn(Optional.of(returned));

        assertThatThrownBy(() -> loanService.renewLoan(loanId))
                .isInstanceOf(LibraryException.class)
                .extracting(ex -> ((LibraryException) ex).getErrorCode())
                .isEqualTo(LibraryErrorCode.BUSINESS_RULE_VIOLATION);
    }

    @Test
    void renewLoanThrows422WhenOverdue() {
        UUID loanId = UUID.randomUUID();
        Loan overdue = Loan.builder()
                .id(loanId)
                .memberId(MEMBER_ID)
                .bookId(BOOK_ID)
                .copyId(COPY_ID)
                .borrowedAt(FIXED_NOW.minus(15, ChronoUnit.DAYS))
                .dueDate(FIXED_NOW.minus(1, ChronoUnit.SECONDS))
                .renewCount(0)
                .status(LoanStatus.ACTIVE)
                .build();
        when(loanRepository.findByIdForUpdate(loanId)).thenReturn(Optional.of(overdue));

        assertThatThrownBy(() -> loanService.renewLoan(loanId))
                .isInstanceOf(LibraryException.class)
                .extracting(ex -> ((LibraryException) ex).getErrorCode())
                .isEqualTo(LibraryErrorCode.BUSINESS_RULE_VIOLATION);
    }

    @Test
    void renewLoanThrows422WhenMaxRenewalsReached() {
        UUID loanId = UUID.randomUUID();
        Loan maxed = Loan.builder()
                .id(loanId)
                .memberId(MEMBER_ID)
                .bookId(BOOK_ID)
                .copyId(COPY_ID)
                .borrowedAt(FIXED_NOW.minus(5, ChronoUnit.DAYS))
                .dueDate(FIXED_NOW.plus(10, ChronoUnit.DAYS))
                .renewCount(2)
                .status(LoanStatus.ACTIVE)
                .build();
        when(loanRepository.findByIdForUpdate(loanId)).thenReturn(Optional.of(maxed));

        assertThatThrownBy(() -> loanService.renewLoan(loanId))
                .isInstanceOf(LibraryException.class)
                .extracting(ex -> ((LibraryException) ex).getErrorCode())
                .isEqualTo(LibraryErrorCode.BUSINESS_RULE_VIOLATION);
    }

    @Test
    void returnLoanReleasesCopyMarksReturnedPublishesEventAndIncrementsMetric() {
        UUID loanId = UUID.randomUUID();
        Instant due = FIXED_NOW.plus(7, ChronoUnit.DAYS);
        Instant simulatedReturn = due.plus(3, ChronoUnit.DAYS);
        Loan active = Loan.builder()
                .id(loanId)
                .memberId(MEMBER_ID)
                .bookId(BOOK_ID)
                .copyId(COPY_ID)
                .borrowedAt(FIXED_NOW)
                .dueDate(due)
                .renewCount(0)
                .status(LoanStatus.ACTIVE)
                .build();
        Loan returned = Loan.builder()
                .id(loanId)
                .memberId(MEMBER_ID)
                .bookId(BOOK_ID)
                .copyId(COPY_ID)
                .borrowedAt(FIXED_NOW)
                .dueDate(due)
                .returnedAt(simulatedReturn)
                .renewCount(0)
                .status(LoanStatus.RETURNED)
                .build();
        when(loanTxManager.findLoanById(loanId)).thenReturn(Optional.of(active));
        when(loanTxManager.markLoanReturned(loanId, simulatedReturn)).thenReturn(returned);

        LoanResponse response = loanService.returnLoan(loanId, new ReturnLoanRequest(simulatedReturn));

        assertThat(response.status()).isEqualTo(LoanStatus.RETURNED);
        assertThat(response.returnedAt()).isEqualTo(simulatedReturn);
        verify(inventoryClient).releaseCopy(COPY_ID);
        assertThat(meterRegistry.counter("library.loans.returned").count()).isEqualTo(1.0);

        ArgumentCaptor<LoanReturnedEvent> eventCaptor = ArgumentCaptor.forClass(LoanReturnedEvent.class);
        verify(loanEventProducer).publishLoanReturned(eventCaptor.capture());
        assertThat(eventCaptor.getValue().eventType()).isEqualTo("LOAN_RETURNED");
        assertThat(eventCaptor.getValue().loanId()).isEqualTo(loanId);
        assertThat(eventCaptor.getValue().dueDate()).isEqualTo(due);
        assertThat(eventCaptor.getValue().returnedAt()).isEqualTo(simulatedReturn);
    }

    @Test
    void returnLoanHandlesNotFoundAlreadyReturnedAndInventoryOutage() {
        UUID missingId = UUID.randomUUID();
        when(loanTxManager.findLoanById(missingId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> loanService.returnLoan(missingId, null))
                .isInstanceOf(LibraryException.class)
                .extracting(ex -> ((LibraryException) ex).getErrorCode())
                .isEqualTo(LibraryErrorCode.RESOURCE_NOT_FOUND);

        UUID returnedId = UUID.randomUUID();
        Loan returned = Loan.builder()
                .id(returnedId)
                .memberId(MEMBER_ID)
                .bookId(BOOK_ID)
                .copyId(COPY_ID)
                .borrowedAt(FIXED_NOW)
                .dueDate(FIXED_NOW.plus(7, ChronoUnit.DAYS))
                .returnedAt(FIXED_NOW.plus(1, ChronoUnit.DAYS))
                .status(LoanStatus.RETURNED)
                .build();
        when(loanTxManager.findLoanById(returnedId)).thenReturn(Optional.of(returned));
        assertThatThrownBy(() -> loanService.returnLoan(returnedId, null))
                .isInstanceOf(LibraryException.class)
                .extracting(ex -> ((LibraryException) ex).getErrorCode())
                .isEqualTo(LibraryErrorCode.STATE_CONFLICT);

        UUID activeId = UUID.randomUUID();
        Loan active = Loan.builder()
                .id(activeId)
                .memberId(MEMBER_ID)
                .bookId(BOOK_ID)
                .copyId(COPY_ID)
                .borrowedAt(FIXED_NOW)
                .dueDate(FIXED_NOW.plus(7, ChronoUnit.DAYS))
                .status(LoanStatus.ACTIVE)
                .build();
        when(loanTxManager.findLoanById(activeId)).thenReturn(Optional.of(active));
        Request feignReq = Request.create(Request.HttpMethod.POST, "http://inventory-service/internal", Collections.emptyMap(), null,
                StandardCharsets.UTF_8, null);
        org.mockito.Mockito.doThrow(new FeignException.ServiceUnavailable("down", feignReq, null, Collections.emptyMap()))
                .when(inventoryClient).releaseCopy(COPY_ID);

        assertThatThrownBy(() -> loanService.returnLoan(activeId, null))
                .isInstanceOf(LibraryException.class)
                .extracting(ex -> ((LibraryException) ex).getErrorCode())
                .isEqualTo(LibraryErrorCode.UPSTREAM_UNAVAILABLE);
        verify(loanTxManager, never()).markLoanReturned(any(), any());
        verifyNoInteractions(loanEventProducer);
    }

    @Test
    void triggerDueRemindersSplitsOverdueAndDueSoonContinuesOnFailureAndValidatesRange() {
        Loan overdue = Loan.builder()
                .id(UUID.randomUUID())
                .memberId(MEMBER_ID)
                .bookId(BOOK_ID)
                .copyId(COPY_ID)
                .borrowedAt(FIXED_NOW.minus(10, ChronoUnit.DAYS))
                .dueDate(FIXED_NOW.minus(1, ChronoUnit.DAYS))
                .status(LoanStatus.ACTIVE)
                .build();
        Loan failingOverdue = Loan.builder()
                .id(UUID.randomUUID())
                .memberId(MEMBER_ID)
                .bookId(BOOK_ID)
                .copyId(UUID.randomUUID())
                .borrowedAt(FIXED_NOW.minus(12, ChronoUnit.DAYS))
                .dueDate(FIXED_NOW.minus(2, ChronoUnit.DAYS))
                .status(LoanStatus.ACTIVE)
                .build();
        Loan dueSoon = Loan.builder()
                .id(UUID.randomUUID())
                .memberId(MEMBER_ID)
                .bookId(BOOK_ID)
                .copyId(UUID.randomUUID())
                .borrowedAt(FIXED_NOW.minus(5, ChronoUnit.DAYS))
                .dueDate(FIXED_NOW.plus(1, ChronoUnit.DAYS))
                .status(LoanStatus.ACTIVE)
                .build();
        when(loanTxManager.findActiveLoansDueBy(FIXED_NOW.plus(2, ChronoUnit.DAYS)))
                .thenReturn(List.of(failingOverdue, overdue, dueSoon));
        doThrow(new IllegalStateException("kafka down"))
                .when(loanEventProducer).publishLoanOverdue(org.mockito.ArgumentMatchers.argThat(
                        ev -> ev.loanId().equals(failingOverdue.getId())));

        ReminderTriggerResponse response = loanService.triggerDueReminders(2);

        assertThat(response.withinDays()).isEqualTo(2);
        assertThat(response.overduePublished()).isEqualTo(1);
        assertThat(response.dueSoonPublished()).isEqualTo(1);
        assertThat(response.triggeredAt()).isEqualTo(FIXED_NOW);

        ArgumentCaptor<LoanReminderEvent> dueSoonCaptor = ArgumentCaptor.forClass(LoanReminderEvent.class);
        verify(loanEventProducer).publishLoanDueSoon(dueSoonCaptor.capture());
        assertThat(dueSoonCaptor.getValue().eventType()).isEqualTo("LOAN_DUE_SOON");
        assertThat(dueSoonCaptor.getValue().loanId()).isEqualTo(dueSoon.getId());

        assertThatThrownBy(() -> loanService.triggerDueReminders(-1))
                .isInstanceOf(LibraryException.class)
                .extracting(ex -> ((LibraryException) ex).getErrorCode())
                .isEqualTo(LibraryErrorCode.BAD_REQUEST);
    }

    private String sha256(String input) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        return HexFormat.of().formatHex(digest.digest(input.getBytes(StandardCharsets.UTF_8)));
    }
}
