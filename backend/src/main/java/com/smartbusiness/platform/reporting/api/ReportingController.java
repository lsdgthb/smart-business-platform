package com.smartbusiness.platform.reporting.api;

import com.smartbusiness.platform.common.time.BusinessClock;
import com.smartbusiness.platform.iam.authorization.AuthorizationGuard;
import com.smartbusiness.platform.iam.auth.IamPrincipal;
import com.smartbusiness.platform.reporting.application.MetricDetailResponse;
import com.smartbusiness.platform.reporting.application.MetricQueryResponse;
import com.smartbusiness.platform.reporting.application.MetricQueryService;
import com.smartbusiness.platform.reporting.application.ReportingOverview;
import com.smartbusiness.platform.reporting.domain.MetricDefinition;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Read-only reporting adapter. Scope is taken exclusively from the authenticated principal; the
 * request DTO intentionally has no department, owner, user, table, field expression, or SQL slot.
 */
@RestController
@RequestMapping(path = "/api/v1/reporting", produces = MediaType.APPLICATION_JSON_VALUE)
public final class ReportingController {

    private final MetricQueryService metricQueryService;
    private final AuthorizationGuard authorizationGuard;

    public ReportingController(MetricQueryService metricQueryService, AuthorizationGuard authorizationGuard) {
        this.metricQueryService = metricQueryService;
        this.authorizationGuard = authorizationGuard;
    }

    @GetMapping("/overview")
    public ReportingOverview overview(@RequestParam(required = false) Integer year) {
        authorizationGuard.requirePermission("OVERVIEW_VIEW");
        IamPrincipal principal = authorizationGuard.requireAuthenticated();
        int effectiveYear = year == null ? BusinessClock.system().businessYear() : year;
        return metricQueryService.overview(effectiveYear, principal.dataScope(), principal.permissions());
    }

    @PostMapping(path = "/query", consumes = MediaType.APPLICATION_JSON_VALUE)
    public MetricQueryResponse query(@RequestBody ReportingQueryRequest request) {
        IamPrincipal principal = authorizationGuard.requireAuthenticated();
        authorizeMetric(request);
        return metricQueryService.query(request.toQuery(), principal.dataScope());
    }

    @PostMapping(path = "/details/query", consumes = MediaType.APPLICATION_JSON_VALUE)
    public MetricDetailResponse details(@RequestBody ReportingQueryRequest request) {
        IamPrincipal principal = authorizationGuard.requireAuthenticated();
        authorizeMetric(request);
        return metricQueryService.details(request.toQuery(), principal);
    }

    private void authorizeMetric(ReportingQueryRequest request) {
        MetricDefinition definition = metricQueryService.requireDefinition(request == null ? null : request.metricId());
        authorizationGuard.requirePermission(definition.requiredPermission());
    }
}
