package org.example.circulationservice.repository;

import org.example.circulationservice.entity.Loan;
import org.example.circulationservice.entity.LoanStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface LoanRepository extends JpaRepository<Loan, UUID> {

    long countByMemberIdAndStatus(UUID memberId, LoanStatus status);

    List<Loan> findByMemberIdOrderByBorrowedAtDesc(UUID memberId);
}
