package com.smartbusiness.platform.iam.admin;

import java.util.Set;

import com.smartbusiness.platform.common.api.BusinessException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ReportPermissionPolicyTest {

    @Test
    void editPermissionRequiresItsMatchingViewPermission() {
        BusinessException exception = assertThrows(BusinessException.class,
                () -> ReportPermissionPolicy.validate(Set.of("CONTRACT_EDIT")));

        assertEquals("REPORT_PERMISSION_INVALID", exception.code());
    }

    @Test
    void atLeastOneViewPermissionIsRequired() {
        BusinessException exception = assertThrows(BusinessException.class,
                () -> ReportPermissionPolicy.validate(Set.of()));

        assertEquals("REPORT_VIEW_REQUIRED", exception.code());
    }

    @Test
    void overviewIsAnIndependentViewOnlyPermission() {
        assertEquals(Set.of("OVERVIEW_VIEW"), ReportPermissionPolicy.validate(Set.of("OVERVIEW_VIEW")));
        assertThrows(BusinessException.class,
                () -> ReportPermissionPolicy.validate(Set.of("OVERVIEW_EDIT", "OVERVIEW_VIEW")));
    }
}
