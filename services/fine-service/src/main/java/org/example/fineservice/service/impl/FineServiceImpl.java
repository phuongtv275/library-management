package org.example.fineservice.service.impl;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.fineservice.consumer.LoanReturnedEventPayload;
import org.example.fineservice.dto.FineResponse;
import org.example.fineservice.entity.Fine;
import org.example.fineservice.entity.FineStatus;
import org.example.fineservice.entity.ProcessedEvent;
import org.example.fineservice.metrics.FineMetrics;
import org.example.fineservice.producer.FineCreatedEvent;
import org.example.fineservice.producer.FineEventProducer;
import org.example.fineservice.repository.FineRepository;
import org.example.fineservice.repository.ProcessedEventRepository;
import org.example.fineservice.service.FineService;
import org.example.observability.exception.LibraryErrorCode;
import org.example.observability.exception.LibraryException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class FineServiceImpl implements FineService {

    private static final BigDecimal DAILY_FINE_VND = new BigDecimal("5000.00");
    private static final BigDecimal MAX_FINE_VND = new BigDecimal("100000.00");
    private static final String CURRENCY_VND = "VND";

    private final FineRepository fineRepository;
    private final ProcessedEventRepository processedEventRepository;
    private final FineEventProducer fineEventProducer;
    private final FineMetrics fineMetrics;
    private final Clock clock;

    @Override
    @Transactional
    public Optional<Fine> processLoanReturned(LoanReturnedEventPayload event) {
        if (processedEventRepository.existsById(event.eventId())) {
            log.info("Skipping duplicate LOAN_RETURNED eventId={} loanId={}", event.eventId(), event.loanId());
            return Optional.empty();
        }

        Instant now = Instant.now(clock);
        processedEventRepository.saveAndFlush(ProcessedEvent.builder()
                .eventId(event.eventId())
                .processedAt(now)
                .build());

        if (!event.returnedAt().isAfter(event.dueDate())) {
            log.info("Loan returned on time; no fine created for loanId={} eventId={}",
                    event.loanId(), event.eventId());
            return Optional.empty();
        }

        if (fineRepository.existsByLoanId(event.loanId())) {
            log.info("Fine already exists for loanId={}; skipping duplicate eventId={}",
                    event.loanId(), event.eventId());
            return Optional.empty();
        }

        LocalDate dueDate = event.dueDate().atZone(ZoneOffset.UTC).toLocalDate();
        LocalDate returnedDate = event.returnedAt().atZone(ZoneOffset.UTC).toLocalDate();
        int overdueDays = (int) Math.max(1L, ChronoUnit.DAYS.between(dueDate, returnedDate));
        BigDecimal computedAmount = DAILY_FINE_VND.multiply(BigDecimal.valueOf(overdueDays))
                .min(MAX_FINE_VND)
                .setScale(2, RoundingMode.HALF_UP);

        Fine fine = Fine.builder()
                .id(UUID.randomUUID())
                .loanId(event.loanId())
                .memberId(event.memberId())
                .overdueDays(overdueDays)
                .amount(computedAmount)
                .status(FineStatus.UNPAID)
                .createdAt(now)
                .paidAt(null)
                .build();

        Fine saved = fineRepository.saveAndFlush(fine);
        fineMetrics.incrementFinesCalculated();
        log.info("Calculated fine id={} loanId={} memberId={} overdueDays={} amount={} {}",
                saved.getId(), saved.getLoanId(), saved.getMemberId(), saved.getOverdueDays(), saved.getAmount(), CURRENCY_VND);

        FineCreatedEvent createdEvent = new FineCreatedEvent(
                UUID.randomUUID(),
                "FINE_CREATED",
                now,
                saved.getId(),
                saved.getLoanId(),
                saved.getMemberId(),
                saved.getOverdueDays(),
                saved.getAmount(),
                CURRENCY_VND
        );
        fineEventProducer.publishFineCreated(createdEvent);
        return Optional.of(saved);
    }

    @Override
    @Transactional(readOnly = true)
    public List<FineResponse> getFinesByMember(UUID memberId) {
        return fineRepository.findByMemberIdOrderByCreatedAtDesc(memberId).stream()
                .map(FineResponse::from)
                .toList();
    }

    @Override
    @Transactional
    public FineResponse payFine(UUID fineId) {
        Fine fine = fineRepository.findByIdForUpdate(fineId)
                .orElseThrow(() -> new LibraryException(
                        LibraryErrorCode.RESOURCE_NOT_FOUND,
                        "Fine " + fineId + " was not found."
                ));
        if (fine.getStatus() != FineStatus.UNPAID) {
            throw new LibraryException(
                    LibraryErrorCode.STATE_CONFLICT,
                    "Fine " + fineId + " has already been paid."
            );
        }

        fine.setStatus(FineStatus.PAID);
        fine.setPaidAt(Instant.now(clock));
        Fine saved = fineRepository.saveAndFlush(fine);
        log.info("Paid fine id={} loanId={} memberId={} amount={} paidAt={}",
                saved.getId(), saved.getLoanId(), saved.getMemberId(), saved.getAmount(), saved.getPaidAt());
        return FineResponse.from(saved);
    }
}
