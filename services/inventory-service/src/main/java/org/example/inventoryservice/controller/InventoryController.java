package org.example.inventoryservice.controller;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.example.inventoryservice.dto.BookAvailabilityResponse;
import org.example.inventoryservice.dto.BookCopyResponse;
import org.example.inventoryservice.dto.CreateCopyRequest;
import org.example.inventoryservice.service.InventoryService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/inventory")
@RequiredArgsConstructor
public class InventoryController {

    private final InventoryService inventoryService;

    @PostMapping("/copies")
    public ResponseEntity<BookCopyResponse> addCopy(@Valid @RequestBody CreateCopyRequest request) {
        BookCopyResponse created = inventoryService.addCopy(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @GetMapping("/books/{bookId}/availability")
    public ResponseEntity<BookAvailabilityResponse> getBookAvailability(@PathVariable UUID bookId) {
        return ResponseEntity.ok(inventoryService.getBookAvailability(bookId));
    }
}
