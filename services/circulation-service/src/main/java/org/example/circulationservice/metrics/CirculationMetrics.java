package org.example.circulationservice.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

@Component
public class CirculationMetrics {

    private final Counter loansCreatedCounter;

    public CirculationMetrics(MeterRegistry meterRegistry) {
        this.loansCreatedCounter = Counter.builder("library.loans.created")
                .description("Total number of loans created")
                .register(meterRegistry);
    }

    public void incrementLoansCreated() {
        loansCreatedCounter.increment();
    }
}
