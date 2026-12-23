package com.smartbusiness.platform.iam;

import com.smartbusiness.platform.iam.audit.SecurityAuditService;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class IamAdminInitializerTest {

    @Test
    void bootstrapAdministratorReceivesIndependentOverviewPermission() {
        IamUserRepository users = mock(IamUserRepository.class);
        PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
        SecurityAuditService audit = mock(SecurityAuditService.class);
        when(users.anyUserExists()).thenReturn(false);
        when(passwordEncoder.encode("initial-password")).thenReturn("bcrypt-hash");

        new IamAdminInitializer.InitializerCommand(users, passwordEncoder, audit)
                .initialize("platform.admin", "initial-password", "平台管理员");

        verify(users).ensurePermission(anyString(), eq("OVERVIEW_VIEW"), eq("OVERVIEW_VIEW"));
        verify(users).grantRolePermission("PLATFORM_ADMIN", "OVERVIEW_VIEW");
    }
}
