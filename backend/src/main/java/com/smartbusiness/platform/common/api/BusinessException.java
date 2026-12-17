package com.smartbusiness.platform.common.api;

import java.util.Objects;

import org.springframework.http.HttpStatusCode;

/**
 * Signals an expected business-rule failure using a stable public code.
 *
 * <p>The exception message is deliberately not part of the public API. The handler emits a
 * generic safe detail and clients should branch on {@link #code()}.</p>
 */
public final class BusinessException extends RuntimeException {

    private final HttpStatusCode status;
    private final String code;

    public BusinessException(HttpStatusCode status, String code) {
        super(Objects.requireNonNull(code, "code must not be null"));
        this.status = Objects.requireNonNull(status, "status must not be null");
        this.code = code;
    }

    public HttpStatusCode status() {
        return status;
    }

    public String code() {
        return code;
    }
}
