package org.example.circulationservice.service;

import lombok.RequiredArgsConstructor;
import org.example.circulationservice.entity.IdempotencyKey;
import org.example.circulationservice.entity.Loan;
import org.example.circulationservice.entity.LoanStatus;
import org.example.circulationservice.repository.IdempotencyKeyRepository;
import org.example.circulationservice.repository.LoanRepository;
import org.example.observability.exception.LibraryErrorCode;
import org.example.observability.exception.LibraryException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class LoanTxManager {

    private final LoanRepository loanRepository;
    private final IdempotencyKeyRepository idempotencyKeyRepository;

    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
    public Optional<IdempotencyKey> findIdempotencyKey(String key) {
        return idempotencyKeyRepository.findById(key);
    }

    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
    public long countActiveLoans(UUID memberId) {
        return loanRepository.countByMemberIdAndStatus(memberId, LoanStatus.ACTIVE);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Loan saveLoanAndIdempotency(Loan loan, IdempotencyKey idempotencyKey) {
        Loan saved = loanRepository.saveAndFlush(loan);
        idempotencyKeyRepository.saveAndFlush(idempotencyKey);
        return saved;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void saveIdempotencyIfAbsent(IdempotencyKey idempotencyKey) {
        if (!idempotencyKeyRepository.existsById(idempotencyKey.getIdempotencyKey())) {
            idempotencyKeyRepository.saveAndFlush(idempotencyKey);
        }
    }

    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
    public Optional<Loan> findLoanById(UUID loanId) {
        return loanRepository.findById(loanId);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Loan markLoanReturned(UUID loanId, Instant returnedAt) {
        Loan loan = loanRepository.findByIdForUpdate(loanId)
                .orElseThrow(() -> new LibraryException(
                        LibraryErrorCode.RESOURCE_NOT_FOUND,
                        "Loan " + loanId + " was not found."
                ));
        if (loan.getStatus() != LoanStatus.ACTIVE) {
            throw new LibraryException(
                    LibraryErrorCode.STATE_CONFLICT,
                    "Loan " + loanId + " has already been returned."
            );
        }
        loan.setStatus(LoanStatus.RETURNED);
        loan.setReturnedAt(returnedAt);
        return loanRepository.saveAndFlush(loan);
    }

    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
    public List<Loan> findActiveLoansDueBy(Instant dueDateCutoff) {
        return loanRepository.findByStatusAndDueDateLessThanEqualOrderByDueDateAsc(LoanStatus.ACTIVE, dueDateCutoff);
    }
}
