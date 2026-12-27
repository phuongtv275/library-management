package org.example.circulationservice.service;

import lombok.RequiredArgsConstructor;
import org.example.circulationservice.entity.IdempotencyKey;
import org.example.circulationservice.entity.Loan;
import org.example.circulationservice.entity.LoanStatus;
import org.example.circulationservice.repository.IdempotencyKeyRepository;
import org.example.circulationservice.repository.LoanRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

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
}
