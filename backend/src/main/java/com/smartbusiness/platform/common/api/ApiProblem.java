package com.smartbusiness.platform.common.api;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import com.smartbusiness.platform.year.FiscalYearClosingIssue;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;

/**
 * RFC 9457 problem response with platform-wide, machine-readable extensions.
 */
public final class ApiProblem extends ProblemDetail {

    public static final String CODE_PROPERTY = "code";
    public static final String REQUEST_ID_PROPERTY = "requestId";
    public static final String FIELD_ERRORS_PROPERTY = "fieldErrors";
    public static final String CONFLICTS_PROPERTY = "conflicts";
    public static final String CLOSING_ISSUES_PROPERTY = "closingIssues";
    public static final String CURRENT_SNAPSHOT_PROPERTY = "currentSnapshot";
    public static final String IMPACT_SUMMARY_PROPERTY = "impactSummary";

    private ApiProblem(HttpStatusCode status, String code, String requestId, String detail) {
        super(status.value());
        String normalizedCode = requireCode(code);

        setType(URI.create("urn:smart-business:problem:" + normalizedCode.toLowerCase(Locale.ROOT)));
        setTitle(status.toString());
        setDetail(Objects.requireNonNull(detail, "detail must not be null"));
        setProperty(CODE_PROPERTY, normalizedCode);
        setProperty(REQUEST_ID_PROPERTY, Objects.requireNonNull(requestId, "requestId must not be null"));
        setProperty(FIELD_ERRORS_PROPERTY, List.of());
        setProperty(CONFLICTS_PROPERTY, List.of());
        setProperty(CLOSING_ISSUES_PROPERTY, List.of());
    }

    public static ApiProblem of(HttpStatusCode status, String code, String requestId, String detail) {
        return new ApiProblem(status, code, requestId, detail);
    }

    public ApiProblem withFieldErrors(List<FieldError> fieldErrors) {
        setProperty(FIELD_ERRORS_PROPERTY, List.copyOf(fieldErrors));
        return this;
    }

    public ApiProblem withConflicts(List<Conflict> conflicts) {
        setProperty(CONFLICTS_PROPERTY, List.copyOf(conflicts));
        return this;
    }

    public ApiProblem withClosingIssues(List<FiscalYearClosingIssue> closingIssues) {
        setProperty(CLOSING_ISSUES_PROPERTY, List.copyOf(closingIssues));
        return this;
    }

    public ApiProblem withCurrentSnapshot(Object currentSnapshot) {
        setProperty(CURRENT_SNAPSHOT_PROPERTY, Objects.requireNonNull(currentSnapshot, "currentSnapshot must not be null"));
        return this;
    }

    public ApiProblem withImpactSummary(Object impactSummary) {
        setProperty(IMPACT_SUMMARY_PROPERTY, Objects.requireNonNull(impactSummary, "impactSummary must not be null"));
        return this;
    }

    private static String requireCode(String code) {
        if (code == null || !code.matches("[A-Z][A-Z0-9_]{0,63}")) {
            throw new IllegalArgumentException("code must be an uppercase identifier");
        }
        return code;
    }

    public record FieldError(String field, String code, String message) {

        public FieldError {
            Objects.requireNonNull(field, "field must not be null");
            Objects.requireNonNull(code, "code must not be null");
            Objects.requireNonNull(message, "message must not be null");
        }
    }

    public record Conflict(String field, String code) {

        public Conflict {
            Objects.requireNonNull(field, "field must not be null");
            Objects.requireNonNull(code, "code must not be null");
        }
    }
}
