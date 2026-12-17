package com.smartbusiness.platform.contract.domain;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Objects;

/** Retains the entered number while deriving the global comparison key in one trusted place. */
public record ContractNumber(String raw, String normalized) {

    public ContractNumber {
        Objects.requireNonNull(raw, "contract number is required");
        if (raw.isBlank() || raw.length() > 255) {
            throw new IllegalArgumentException("Contract number is required and must not exceed 255 characters");
        }
        String expected = normalize(raw);
        if (!expected.equals(normalized)) {
            throw new IllegalArgumentException("Contract number normalization does not match raw value");
        }
    }

    public static ContractNumber of(String raw) {
        return new ContractNumber(raw, normalize(raw));
    }

    public static String normalize(String raw) {
        Objects.requireNonNull(raw, "contract number is required");
        String normalized = Normalizer.normalize(raw, Normalizer.Form.NFKC)
                .trim()
                .replaceAll("\\s+", " ")
                .toUpperCase(Locale.ROOT);
        if (normalized.isBlank() || normalized.length() > 255) {
            throw new IllegalArgumentException("Contract number is required and must not exceed 255 characters");
        }
        return normalized;
    }
}
