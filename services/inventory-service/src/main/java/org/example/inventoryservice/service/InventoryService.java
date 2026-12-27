package org.example.inventoryservice.service;

import org.example.inventoryservice.dto.BookAvailabilityResponse;
import org.example.inventoryservice.dto.BookCopyResponse;
import org.example.inventoryservice.dto.CreateCopyRequest;
import org.example.inventoryservice.dto.ReservedCopyResponse;

import java.util.UUID;

public interface InventoryService {

    BookCopyResponse addCopy(CreateCopyRequest request);

    BookAvailabilityResponse getBookAvailability(UUID bookId);

    ReservedCopyResponse reserveAvailableCopy(UUID bookId);

    BookCopyResponse releaseCopy(UUID copyId);
}
