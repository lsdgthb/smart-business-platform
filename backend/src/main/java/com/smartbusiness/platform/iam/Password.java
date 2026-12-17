package com.smartbusiness.platform.iam;

import java.util.Arrays;
import java.util.Objects;

/**
 * Short-lived password carrier. Its backing characters are cleared by callers after verification.
 * It is deliberately neither serializable nor suitable for logging.
 */
public final class Password implements AutoCloseable {

    private char[] characters;

    public Password(String value) {
        this.characters = Objects.requireNonNull(value, "value must not be null").toCharArray();
    }

    public String revealForVerification() {
        if (characters == null) {
            throw new IllegalStateException("password has already been cleared");
        }
        return new String(characters);
    }

    @Override
    public void close() {
        if (characters != null) {
            Arrays.fill(characters, '\0');
            characters = null;
        }
    }
}
