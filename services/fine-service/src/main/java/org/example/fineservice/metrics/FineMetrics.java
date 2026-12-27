package org.example.fineservice.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

@Component
public class FineMetrics {

    private final Counter finesCalculatedCounter;

    public FineMetrics(MeterRegistry meterRegistry) {
        this.finesCalculatedCounter = Counter.builder("library.fines.calculated")
                .description("Total number of overdue fines calculated")
                .register(meterRegistry);
    }

    public void incrementFinesCalculated() {
        finesCalculatedCounter.increment();
    }
}
