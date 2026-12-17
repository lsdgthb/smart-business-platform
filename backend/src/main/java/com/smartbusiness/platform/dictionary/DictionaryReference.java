package com.smartbusiness.platform.dictionary;

import java.util.Objects;
import java.util.regex.Pattern;

/** Safe, case-sensitive dictionary identity used at every application boundary. */
public record DictionaryReference(String typeCode, String code, int year) {

    private static final Pattern MACHINE_CODE = Pattern.compile("[A-Z][A-Z0-9_]{0,63}");

    public DictionaryReference {
        requireCode(typeCode, "typeCode");
        requireCode(code, "code");
        requireYear(year);
    }

    public static void requireCode(String value, String field) {
        Objects.requireNonNull(value, field + " must not be null");
        if (!MACHINE_CODE.matcher(value).matches()) {
            throw new IllegalArgumentException(field + " must be an uppercase machine code");
        }
    }

    public static void requireYear(int year) {
        if (year < 1000 || year > 9999) {
            throw new IllegalArgumentException("year must be a four-digit fiscal year");
        }
    }
}
