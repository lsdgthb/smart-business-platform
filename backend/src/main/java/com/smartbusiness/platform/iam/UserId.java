package com.smartbusiness.platform.iam;

import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;

/** A server-issued IAM identity with UUID and database binary-comparison semantics. */
public record UserId(UUID value) implements Serializable {

    public UserId {
        Objects.requireNonNull(value, "value must not be null");
    }

    public static UserId parse(String value) {
        return new UserId(UUID.fromString(value));
    }

    @Override
    public String toString() {
        return value.toString();
    }
}
