package org.example.circulationservice.client;

import org.example.circulationservice.client.dto.ReserveCopyClientRequest;
import org.example.circulationservice.client.dto.ReservedCopyClientResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

import java.util.UUID;

@FeignClient(
        name = "inventory-service",
        url = "${clients.inventory-service.base-url:http://inventory-service:8084}"
)
public interface InventoryClient {

    @PostMapping("/internal/copies/reserve")
    ReservedCopyClientResponse reserveCopy(@RequestBody ReserveCopyClientRequest request);

    @PostMapping("/internal/copies/{copyId}/release")
    void releaseCopy(@PathVariable("copyId") UUID copyId);
}
