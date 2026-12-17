package com.smartbusiness.platform.year;

import java.util.List;

/**
 * Spring-discoverable extension point for modules that must block a fiscal-year close.
 * Implementations return safe display messages rather than throwing for expected blockers.
 */
@FunctionalInterface
public interface FiscalYearClosingCheck {

    List<FiscalYearClosingIssue> check(int year);
}
