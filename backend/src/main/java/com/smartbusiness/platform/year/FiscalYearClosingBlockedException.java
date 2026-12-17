package com.smartbusiness.platform.year;

import java.util.List;

/** Expected close failure carrying safe, structured issues for an administrator to resolve. */
public final class FiscalYearClosingBlockedException extends RuntimeException {

    private final List<FiscalYearClosingIssue> issues;

    public FiscalYearClosingBlockedException(List<FiscalYearClosingIssue> issues) {
        super("FISCAL_YEAR_CLOSE_BLOCKED");
        this.issues = List.copyOf(issues);
    }

    public List<FiscalYearClosingIssue> issues() {
        return issues;
    }
}
