package org.example.fineservice.repository;

import org.example.fineservice.entity.Fine;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface FineRepository extends JpaRepository<Fine, UUID> {

    boolean existsByLoanId(UUID loanId);
}
