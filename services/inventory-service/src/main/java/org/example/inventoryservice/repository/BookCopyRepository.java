package org.example.inventoryservice.repository;

import org.example.inventoryservice.entity.BookCopy;
import org.example.inventoryservice.entity.CopyStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface BookCopyRepository extends JpaRepository<BookCopy, UUID> {

    boolean existsByCopyCodeIgnoreCase(String copyCode);

    long countByBookId(UUID bookId);

    long countByBookIdAndStatus(UUID bookId, CopyStatus status);
}
