package com.smartbusiness.platform.common.idempotency;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * The stable authenticated principal that owns an idempotency key.
 */
public record Actor(String id) {

    private static final Pattern SAFE_ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:@-]{0,127}");

    public Actor {
        Objects.requireNonNull(id, "id must not be null");
        if (!SAFE_ID.matcher(id).matches()) {
            throw new IllegalArgumentException("actor id has an invalid format");
        }
    }
}
