package org.example.observability.logging;

import org.junit.jupiter.api.Test;
import tools.jackson.core.TokenStreamContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SensitiveDataMaskerTest {

    private final SensitiveDataMasker masker = new SensitiveDataMasker();

    @Test
    void masksSensitiveFieldNames() {
        TokenStreamContext context = mock(TokenStreamContext.class);
        when(context.currentName()).thenReturn("password");

        Object result = masker.mask(context, "s3cr3t!");
        assertThat(result).isEqualTo(SensitiveDataMasker.MASK);
    }

    @Test
    void masksInlineSensitiveValuesInMessages() {
        Object result = masker.mask(null, "login password=myPass token: abc123 {\"secret\":\"top\"}");
        assertThat(result.toString())
                .doesNotContain("myPass")
                .doesNotContain("abc123")
                .doesNotContain("top")
                .contains(SensitiveDataMasker.MASK);
    }

    @Test
    void leavesNonSensitiveValuesUntouched() {
        TokenStreamContext context = mock(TokenStreamContext.class);
        when(context.currentName()).thenReturn("message");

        Object result = masker.mask(context, "Loan created successfully");
        assertThat(result).isEqualTo("Loan created successfully");
    }
}
