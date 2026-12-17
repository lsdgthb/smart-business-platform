package com.smartbusiness.platform.year;

import java.util.Objects;
import java.util.regex.Pattern;

/** A safe, displayable reason that prevents a fiscal year from closing. */
public record FiscalYearClosingIssue(String code, String message, String reference) {

    private static final Pattern CODE = Pattern.compile("[A-Z][A-Z0-9_]{0,63}");

    public FiscalYearClosingIssue {
        Objects.requireNonNull(code, "code must not be null");
        Objects.requireNonNull(message, "message must not be null");
        Objects.requireNonNull(reference, "reference must not be null");
        if (!CODE.matcher(code).matches() || message.isBlank() || message.length() > 500
                || reference.isBlank() || reference.length() > 128) {
            throw new IllegalArgumentException("closing issue is invalid");
        }
    }
}
