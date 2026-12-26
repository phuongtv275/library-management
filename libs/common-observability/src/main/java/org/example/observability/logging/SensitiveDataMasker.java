package org.example.observability.logging;

import net.logstash.logback.mask.ValueMasker;
import tools.jackson.core.TokenStreamContext;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

public class SensitiveDataMasker implements ValueMasker {

    public static final String MASK = "***REDACTED***";

    private static final Set<String> SENSITIVE_KEYS = Set.of(
            "password",
            "token",
            "authorization",
            "secret"
    );

    private static final Pattern INLINE_JSON_PATTERN = Pattern.compile(
            "(?i)(\"(?:[^\"]*(?:password|token|authorization|secret)[^\"]*)\"\\s*:\\s*\")([^\"]*)(\")"
    );

    private static final Pattern INLINE_KV_PATTERN = Pattern.compile(
            "(?i)\\b([a-z0-9_.-]*(?:password|token|authorization|secret)[a-z0-9_.-]*)\\s*([=:])\\s*([^\\s,;\"&}]+)"
    );

    @Override
    public Object mask(TokenStreamContext context, Object value) {
        if (value == null) {
            return null;
        }
        if (context != null && isSensitiveFieldName(context.currentName())) {
            return MASK;
        }
        if (value instanceof CharSequence text) {
            return maskInline(text.toString());
        }
        return value;
    }

    private boolean isSensitiveFieldName(String fieldName) {
        if (fieldName == null) {
            return false;
        }
        String normalized = fieldName.toLowerCase(Locale.ROOT);
        for (String key : SENSITIVE_KEYS) {
            if (normalized.contains(key)) {
                return true;
            }
        }
        return false;
    }

    private String maskInline(String input) {
        String maskedJson = INLINE_JSON_PATTERN.matcher(input).replaceAll("$1" + MASK + "$3");
        return INLINE_KV_PATTERN.matcher(maskedJson).replaceAll("$1$2" + MASK);
    }
}
