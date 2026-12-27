package org.example.inventoryservice.repository;

import org.example.inventoryservice.entity.BookCopy;
import org.example.inventoryservice.entity.CopyStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface BookCopyRepository extends JpaRepository<BookCopy, UUID> {

    boolean existsByCopyCodeIgnoreCase(String copyCode);

    long countByBookId(UUID bookId);

    long countByBookIdAndStatus(UUID bookId, CopyStatus status);

    @Query(value = """
            SELECT * FROM book_copies
            WHERE book_id = :bookId AND status = 'AVAILABLE'
            ORDER BY id
            LIMIT 1
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    Optional<BookCopy> findFirstAvailableForUpdateSkipLocked(@Param("bookId") UUID bookId);
}
