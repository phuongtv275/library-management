package org.example.inventoryservice.controller;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.example.inventoryservice.dto.BookCopyResponse;
import org.example.inventoryservice.dto.ReserveCopyRequest;
import org.example.inventoryservice.dto.ReservedCopyResponse;
import org.example.inventoryservice.service.InventoryService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/internal/copies")
@RequiredArgsConstructor
public class InternalInventoryController {

    private final InventoryService inventoryService;

    @PostMapping("/reserve")
    public ResponseEntity<ReservedCopyResponse> reserveCopy(@Valid @RequestBody ReserveCopyRequest request) {
        return ResponseEntity.ok(inventoryService.reserveAvailableCopy(request.bookId()));
    }

    @PostMapping("/{copyId}/release")
    public ResponseEntity<BookCopyResponse> releaseCopy(@PathVariable UUID copyId) {
        return ResponseEntity.ok(inventoryService.releaseCopy(copyId));
    }
}
