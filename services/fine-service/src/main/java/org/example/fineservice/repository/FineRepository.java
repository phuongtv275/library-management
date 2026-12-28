package org.example.fineservice.repository;

import jakarta.persistence.LockModeType;
import org.example.fineservice.entity.Fine;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface FineRepository extends JpaRepository<Fine, UUID> {

    boolean existsByLoanId(UUID loanId);

    List<Fine> findByMemberIdOrderByCreatedAtDesc(UUID memberId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT f FROM Fine f WHERE f.id = :fineId")
    Optional<Fine> findByIdForUpdate(@Param("fineId") UUID fineId);
}
