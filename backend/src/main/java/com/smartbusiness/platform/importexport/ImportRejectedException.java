package com.smartbusiness.platform.importexport;

/** Safe, stable rejection emitted before any staging or business persistence. */
public final class ImportRejectedException extends RuntimeException {
    private final String code;

    public ImportRejectedException(String code) {
        super(code);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
