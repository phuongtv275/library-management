package org.example.inventoryservice.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

@Component
public class InventoryMetrics {

    private final Counter reserveConflictsCounter;

    public InventoryMetrics(MeterRegistry meterRegistry) {
        this.reserveConflictsCounter = Counter.builder("library.inventory.reserve.conflicts")
                .description("Total inventory copy reservation conflicts")
                .register(meterRegistry);
    }

    public void incrementReserveConflicts() {
        reserveConflictsCounter.increment();
    }
}
