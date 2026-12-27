package org.example.inventoryservice.service;

import org.example.inventoryservice.dto.BookAvailabilityResponse;
import org.example.inventoryservice.dto.BookCopyResponse;
import org.example.inventoryservice.dto.CreateCopyRequest;

import java.util.UUID;

public interface InventoryService {

    BookCopyResponse addCopy(CreateCopyRequest request);

    BookAvailabilityResponse getBookAvailability(UUID bookId);
}
