package com.smartbusiness.platform.iam.admin;

import java.util.Set;

import com.smartbusiness.platform.common.api.BusinessException;
import org.springframework.http.HttpStatus;

/** Validates the fixed Goal 13 report permission matrix at the service boundary. */
public final class ReportPermissionPolicy {

    public static final Set<String> ALLOWED = Set.of(
            "BUDGET_VIEW", "BUDGET_EDIT",
            "CONTRACT_VIEW", "CONTRACT_EDIT",
            "INCIDENT_VIEW", "INCIDENT_EDIT",
            "OVERVIEW_VIEW");

    private static final Set<String> VIEW_PERMISSIONS = Set.of(
            "BUDGET_VIEW", "CONTRACT_VIEW", "INCIDENT_VIEW", "OVERVIEW_VIEW");

    private ReportPermissionPolicy() {
    }

    public static Set<String> validate(Set<String> requested) {
        Set<String> permissions = requested == null ? Set.of() : Set.copyOf(requested);
        if (!ALLOWED.containsAll(permissions)
                || hasEditWithoutView(permissions, "BUDGET")
                || hasEditWithoutView(permissions, "CONTRACT")
                || hasEditWithoutView(permissions, "INCIDENT")) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "REPORT_PERMISSION_INVALID");
        }
        if (permissions.stream().noneMatch(VIEW_PERMISSIONS::contains)) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "REPORT_VIEW_REQUIRED");
        }
        return permissions;
    }

    private static boolean hasEditWithoutView(Set<String> permissions, String report) {
        return permissions.contains(report + "_EDIT") && !permissions.contains(report + "_VIEW");
    }
}
