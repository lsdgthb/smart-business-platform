package com.smartbusiness.platform.year;

/** Versioned fiscal-year lifecycle snapshot. */
public record FiscalYear(int year, FiscalYearStatus status, long version) {
}
