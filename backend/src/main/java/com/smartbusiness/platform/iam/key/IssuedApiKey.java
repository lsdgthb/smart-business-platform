package com.smartbusiness.platform.iam.key;

import java.time.Instant;
import java.util.UUID;

/** Raw API key delivery object. It is transient and must only be shown once to an authorized caller. */
public record IssuedApiKey(UUID id, String prefix, String value, Instant expiresAt) {
}
