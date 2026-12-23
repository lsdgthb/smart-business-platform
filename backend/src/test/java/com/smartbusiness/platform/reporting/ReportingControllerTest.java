package com.smartbusiness.platform.reporting;

import java.util.Set;

import com.smartbusiness.platform.iam.UserId;
import com.smartbusiness.platform.iam.auth.IamPrincipal;
import com.smartbusiness.platform.iam.authorization.AuthorizationGuard;
import com.smartbusiness.platform.iam.authorization.DataScopeContext;
import com.smartbusiness.platform.reporting.api.ReportingController;
import com.smartbusiness.platform.reporting.application.MetricQueryService;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReportingControllerTest {

    @Test
    void overviewRequiresItsIndependentViewPermission() {
        MetricQueryService metrics = mock(MetricQueryService.class);
        AuthorizationGuard guard = mock(AuthorizationGuard.class);
        IamPrincipal principal = new IamPrincipal(
                UserId.parse("11111111-1111-1111-1111-111111111111"),
                "overview.user", "经营概览用户", "hash", Set.of(),
                Set.of("OVERVIEW_VIEW"), DataScopeContext.all(), true);
        when(guard.requireAuthenticated()).thenReturn(principal);

        new ReportingController(metrics, guard).overview(2026);

        verify(guard).requirePermission("OVERVIEW_VIEW");
    }
}
