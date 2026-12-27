package org.example.inventoryservice.repository;

import org.example.inventoryservice.entity.BookCopy;
import org.example.inventoryservice.entity.CopyStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
class BookCopyRepositoryTests {

    private static final UUID BOOK_2_ID = UUID.fromString("10000000-0000-0000-0000-000000000002");

    @Autowired
    private BookCopyRepository bookCopyRepository;

    @BeforeEach
    void seedCopies() {
        bookCopyRepository.deleteAll();
        bookCopyRepository.save(copy(UUID.randomUUID(), BOOK_2_ID, "EJ-001", CopyStatus.AVAILABLE));
        bookCopyRepository.save(copy(UUID.randomUUID(), BOOK_2_ID, "EJ-002", CopyStatus.BORROWED));
        bookCopyRepository.save(copy(UUID.randomUUID(), BOOK_2_ID, "EJ-003", CopyStatus.LOST));
    }

    @Test
    void countsTotalAndAvailableCopiesAccurately() {
        assertThat(bookCopyRepository.countByBookId(BOOK_2_ID)).isEqualTo(3L);
        assertThat(bookCopyRepository.countByBookIdAndStatus(BOOK_2_ID, CopyStatus.AVAILABLE)).isEqualTo(1L);
        assertThat(bookCopyRepository.countByBookId(UUID.randomUUID())).isZero();
    }

    @Test
    void existsByCopyCodeIgnoreCaseDetectsDuplicate() {
        assertThat(bookCopyRepository.existsByCopyCodeIgnoreCase("ej-001")).isTrue();
        assertThat(bookCopyRepository.existsByCopyCodeIgnoreCase("EJ-999")).isFalse();
    }

    @Test
    void findsFirstAvailableCopyForUpdateSkipLocked() {
        Optional<BookCopy> found = bookCopyRepository.findFirstAvailableForUpdateSkipLocked(BOOK_2_ID);
        assertThat(found).isPresent();
        assertThat(found.get().getCopyCode()).isEqualTo("EJ-001");

        assertThat(bookCopyRepository.findFirstAvailableForUpdateSkipLocked(UUID.randomUUID())).isEmpty();
    }

    private BookCopy copy(UUID id, UUID bookId, String code, CopyStatus status) {
        return BookCopy.builder()
                .id(id)
                .bookId(bookId)
                .copyCode(code)
                .status(status)
                .version(null)
                .updatedAt(Instant.parse("2026-12-27T08:00:00Z"))
                .build();
    }
}
