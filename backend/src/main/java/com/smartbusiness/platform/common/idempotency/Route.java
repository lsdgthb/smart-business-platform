package com.smartbusiness.platform.common.idempotency;

import java.util.Objects;

/**
 * The API route whose operation is made idempotent.
 */
public record Route(String value) {

    private static final int MAX_LENGTH = 255;

    public Route {
        Objects.requireNonNull(value, "value must not be null");
        if (value.isBlank() || value.length() > MAX_LENGTH || value.charAt(0) != '/' || hasControlCharacter(value)) {
            throw new IllegalArgumentException("route has an invalid format");
        }
    }

    private static boolean hasControlCharacter(String value) {
        return value.chars().anyMatch(Character::isISOControl);
    }
}
