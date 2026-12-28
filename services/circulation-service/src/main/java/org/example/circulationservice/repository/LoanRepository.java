package org.example.circulationservice.repository;

import jakarta.persistence.LockModeType;
import org.example.circulationservice.entity.Loan;
import org.example.circulationservice.entity.LoanStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface LoanRepository extends JpaRepository<Loan, UUID> {

    long countByMemberIdAndStatus(UUID memberId, LoanStatus status);

    List<Loan> findByMemberIdOrderByBorrowedAtDesc(UUID memberId);

    List<Loan> findByStatusAndDueDateLessThanEqualOrderByDueDateAsc(LoanStatus status, Instant dueDateCutoff);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT l FROM Loan l WHERE l.id = :loanId")
    Optional<Loan> findByIdForUpdate(@Param("loanId") UUID loanId);
}
