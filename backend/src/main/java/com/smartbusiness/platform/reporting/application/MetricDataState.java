package com.smartbusiness.platform.reporting.application;

/** Business meaning of an aggregate result; zero and absence are intentionally distinct. */
public enum MetricDataState {
    READY,
    ZERO,
    NOT_ESTIMATED,
    NO_RECORDS_IN_SCOPE,
    EMPTY_DATABASE,
    REQUEST_FAILED
}
