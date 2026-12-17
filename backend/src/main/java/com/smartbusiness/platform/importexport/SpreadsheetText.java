package com.smartbusiness.platform.importexport;

/** Prevents spreadsheet applications from treating exported data as executable formulas. */
public final class SpreadsheetText {
    private SpreadsheetText() { }

    public static String safe(String value) {
        if (value == null) return "";
        if (!value.isEmpty() && "=+-@".indexOf(value.charAt(0)) >= 0) return "'" + value;
        return value;
    }

    /** Restores the exact text escaped by this protocol so exported templates remain re-importable. */
    public static String restore(String value) {
        if (value != null && value.length() > 1 && value.charAt(0) == '\'' && "=+-@".indexOf(value.charAt(1)) >= 0) {
            return value.substring(1);
        }
        return value;
    }
}
