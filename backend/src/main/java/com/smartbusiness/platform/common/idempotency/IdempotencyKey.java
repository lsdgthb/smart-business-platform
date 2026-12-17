package com.smartbusiness.platform.common.idempotency;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * A caller-provided key that identifies one retriable write operation.
 */
public record IdempotencyKey(String value) {

    private static final Pattern SAFE_KEY = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,127}");

    public IdempotencyKey {
        Objects.requireNonNull(value, "value must not be null");
        if (!SAFE_KEY.matcher(value).matches()) {
            throw new IllegalArgumentException("idempotency key has an invalid format");
        }
    }
}
