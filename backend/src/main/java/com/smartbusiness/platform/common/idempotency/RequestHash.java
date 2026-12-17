package com.smartbusiness.platform.common.idempotency;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * The lowercase-or-uppercase SHA-256 digest of the canonical request payload.
 */
public record RequestHash(String value) {

    private static final Pattern SHA_256 = Pattern.compile("[A-Fa-f0-9]{64}");

    public RequestHash {
        Objects.requireNonNull(value, "value must not be null");
        if (!SHA_256.matcher(value).matches()) {
            throw new IllegalArgumentException("request hash must be a SHA-256 hexadecimal digest");
        }
    }
}
