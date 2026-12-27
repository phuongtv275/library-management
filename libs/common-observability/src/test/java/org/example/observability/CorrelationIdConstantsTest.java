package org.example.observability;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CorrelationIdConstantsTest {

    @Test
    void resolveOrGenerateReturnsTrimmedIncomingValue() {
        String resolved = CorrelationIdConstants.resolveOrGenerate("  abc-123  ");
        assertThat(resolved).isEqualTo("abc-123");
    }

    @Test
    void resolveOrGenerateCreatesUuidWhenBlankOrNull() {
        assertThat(CorrelationIdConstants.resolveOrGenerate(null)).isNotBlank();
        assertThat(CorrelationIdConstants.resolveOrGenerate("   ")).isNotBlank();
    }
}
