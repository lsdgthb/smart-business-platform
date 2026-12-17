package com.smartbusiness.platform.iam.session;

import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;

import com.smartbusiness.platform.iam.UserId;

/** Minimal session-only proof that a user recently reauthenticated for protected edits. */
public record EditGrant(UserId userId, Instant expiresAt) implements Serializable {
    public EditGrant {
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(expiresAt, "expiresAt must not be null");
    }
}
