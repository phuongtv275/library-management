package org.example.fineservice.service;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.example.fineservice.consumer.LoanReturnedEventPayload;
import org.example.fineservice.dto.FineResponse;
import org.example.fineservice.entity.Fine;
import org.example.fineservice.entity.FineStatus;
import org.example.fineservice.metrics.FineMetrics;
import org.example.fineservice.producer.FineCreatedEvent;
import org.example.fineservice.producer.FineEventProducer;
import org.example.fineservice.repository.FineRepository;
import org.example.fineservice.repository.ProcessedEventRepository;
import org.example.fineservice.service.impl.FineServiceImpl;
import org.example.observability.exception.LibraryErrorCode;
import org.example.observability.exception.LibraryException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FineServiceTests {

    private static final Instant FIXED_NOW = Instant.parse("2027-01-06T09:00:00Z");

    @Mock
    private FineRepository fineRepository;

    @Mock
    private ProcessedEventRepository processedEventRepository;

    @Mock
    private FineEventProducer fineEventProducer;

    private SimpleMeterRegistry meterRegistry;
    private FineService fineService;

    @BeforeEach
    void setUp() {
        meterRegistry = new SimpleMeterRegistry();
        FineMetrics metrics = new FineMetrics(meterRegistry);
        fineService = new FineServiceImpl(
                fineRepository,
                processedEventRepository,
                fineEventProducer,
                metrics,
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC)
        );
    }

    @Test
    void calculatesFineForThreeDaysOverdueAndPublishesEvent() {
        LoanReturnedEventPayload payload = new LoanReturnedEventPayload(
                UUID.randomUUID(),
                "LOAN_RETURNED",
                FIXED_NOW,
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                Instant.parse("2027-01-03T08:00:00Z"),
                Instant.parse("2027-01-06T09:00:00Z")
        );
        when(processedEventRepository.existsById(payload.eventId())).thenReturn(false);
        when(fineRepository.existsByLoanId(payload.loanId())).thenReturn(false);
        when(fineRepository.saveAndFlush(any(Fine.class))).thenAnswer(inv -> inv.getArgument(0));

        Optional<Fine> result = fineService.processLoanReturned(payload);

        assertThat(result).isPresent();
        assertThat(result.get().getOverdueDays()).isEqualTo(3);
        assertThat(result.get().getAmount()).isEqualByComparingTo(new BigDecimal("15000.00"));
        assertThat(result.get().getStatus()).isEqualTo(FineStatus.UNPAID);
        assertThat(meterRegistry.counter("library.fines.calculated").count()).isEqualTo(1.0);

        ArgumentCaptor<FineCreatedEvent> captor = ArgumentCaptor.forClass(FineCreatedEvent.class);
        verify(fineEventProducer).publishFineCreated(captor.capture());
        assertThat(captor.getValue().currency()).isEqualTo("VND");
        assertThat(captor.getValue().amount()).isEqualByComparingTo(new BigDecimal("15000.00"));
    }

    @Test
    void chargesMinimumOneDayForSameDayLateAndCapsAtMaxFine() {
        LoanReturnedEventPayload sameDayLate = new LoanReturnedEventPayload(
                UUID.randomUUID(), "LOAN_RETURNED", FIXED_NOW, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                Instant.parse("2027-01-03T08:00:00Z"), Instant.parse("2027-01-03T10:00:00Z")
        );
        LoanReturnedEventPayload thirtyDaysLate = new LoanReturnedEventPayload(
                UUID.randomUUID(), "LOAN_RETURNED", FIXED_NOW, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                Instant.parse("2027-01-03T08:00:00Z"), Instant.parse("2027-02-02T08:00:00Z")
        );
        when(processedEventRepository.existsById(any())).thenReturn(false);
        when(fineRepository.existsByLoanId(any())).thenReturn(false);
        when(fineRepository.saveAndFlush(any(Fine.class))).thenAnswer(inv -> inv.getArgument(0));

        Fine minFine = fineService.processLoanReturned(sameDayLate).orElseThrow();
        assertThat(minFine.getOverdueDays()).isEqualTo(1);
        assertThat(minFine.getAmount()).isEqualByComparingTo(new BigDecimal("5000.00"));

        Fine cappedFine = fineService.processLoanReturned(thirtyDaysLate).orElseThrow();
        assertThat(cappedFine.getOverdueDays()).isEqualTo(30);
        assertThat(cappedFine.getAmount()).isEqualByComparingTo(new BigDecimal("100000.00"));
    }

    @Test
    void skipsOnTimeDuplicateEventAndDuplicateLoan() {
        LoanReturnedEventPayload onTime = new LoanReturnedEventPayload(
                UUID.randomUUID(), "LOAN_RETURNED", FIXED_NOW, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                Instant.parse("2027-01-03T08:00:00Z"), Instant.parse("2027-01-03T08:00:00Z")
        );
        when(processedEventRepository.existsById(onTime.eventId())).thenReturn(false);
        assertThat(fineService.processLoanReturned(onTime)).isEmpty();
        verifyNoInteractions(fineRepository, fineEventProducer);

        UUID dupEventId = UUID.randomUUID();
        LoanReturnedEventPayload dupEvent = new LoanReturnedEventPayload(
                dupEventId, "LOAN_RETURNED", FIXED_NOW, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                Instant.parse("2027-01-03T08:00:00Z"), Instant.parse("2027-01-06T09:00:00Z")
        );
        when(processedEventRepository.existsById(dupEventId)).thenReturn(true);
        assertThat(fineService.processLoanReturned(dupEvent)).isEmpty();

        UUID dupLoanEventId = UUID.randomUUID();
        UUID existingLoanId = UUID.randomUUID();
        LoanReturnedEventPayload dupLoan = new LoanReturnedEventPayload(
                dupLoanEventId, "LOAN_RETURNED", FIXED_NOW, existingLoanId, UUID.randomUUID(), UUID.randomUUID(),
                Instant.parse("2027-01-03T08:00:00Z"), Instant.parse("2027-01-06T09:00:00Z")
        );
        when(processedEventRepository.existsById(dupLoanEventId)).thenReturn(false);
        when(fineRepository.existsByLoanId(existingLoanId)).thenReturn(true);
        assertThat(fineService.processLoanReturned(dupLoan)).isEmpty();
        verifyNoInteractions(fineEventProducer);
    }

    @Test
    void returnsFinesByMemberOrderedByCreatedAtDesc() {
        UUID memberId = UUID.randomUUID();
        Fine fine = Fine.builder()
                .id(UUID.randomUUID())
                .loanId(UUID.randomUUID())
                .memberId(memberId)
                .overdueDays(3)
                .amount(new BigDecimal("15000.00"))
                .status(FineStatus.UNPAID)
                .createdAt(FIXED_NOW)
                .build();
        when(fineRepository.findByMemberIdOrderByCreatedAtDesc(memberId)).thenReturn(List.of(fine));

        List<FineResponse> responses = fineService.getFinesByMember(memberId);

        assertThat(responses).hasSize(1);
        assertThat(responses.get(0).id()).isEqualTo(fine.getId());
        assertThat(responses.get(0).amount()).isEqualByComparingTo(new BigDecimal("15000.00"));
        assertThat(responses.get(0).status()).isEqualTo(FineStatus.UNPAID);
    }

    @Test
    void paysUnpaidFineAndRejectsPaidOrMissingFine() {
        UUID fineId = UUID.randomUUID();
        Fine unpaid = Fine.builder()
                .id(fineId)
                .loanId(UUID.randomUUID())
                .memberId(UUID.randomUUID())
                .overdueDays(2)
                .amount(new BigDecimal("10000.00"))
                .status(FineStatus.UNPAID)
                .createdAt(FIXED_NOW.minusSeconds(60))
                .build();
        when(fineRepository.findByIdForUpdate(fineId)).thenReturn(Optional.of(unpaid));
        when(fineRepository.saveAndFlush(any(Fine.class))).thenAnswer(inv -> inv.getArgument(0));

        FineResponse paid = fineService.payFine(fineId);
        assertThat(paid.status()).isEqualTo(FineStatus.PAID);
        assertThat(paid.paidAt()).isEqualTo(FIXED_NOW);

        assertThatThrownBy(() -> fineService.payFine(fineId))
                .isInstanceOf(LibraryException.class)
                .extracting(ex -> ((LibraryException) ex).getErrorCode())
                .isEqualTo(LibraryErrorCode.STATE_CONFLICT);

        UUID missingId = UUID.randomUUID();
        when(fineRepository.findByIdForUpdate(missingId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> fineService.payFine(missingId))
                .isInstanceOf(LibraryException.class)
                .extracting(ex -> ((LibraryException) ex).getErrorCode())
                .isEqualTo(LibraryErrorCode.RESOURCE_NOT_FOUND);
    }
}
