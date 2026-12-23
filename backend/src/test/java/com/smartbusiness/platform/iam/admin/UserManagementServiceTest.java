package com.smartbusiness.platform.iam.admin;

import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import com.smartbusiness.platform.common.idempotency.IdempotencyKey;
import com.smartbusiness.platform.common.idempotency.IdempotencyService;
import com.smartbusiness.platform.common.idempotency.RequestHash;
import com.smartbusiness.platform.iam.Password;
import com.smartbusiness.platform.iam.UserId;
import com.smartbusiness.platform.iam.audit.SecurityAuditService;
import com.smartbusiness.platform.iam.auth.IamPrincipal;
import com.smartbusiness.platform.iam.authorization.AuthorizationGuard;
import com.smartbusiness.platform.iam.authorization.DataScopeContext;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UserManagementServiceTest {

    @Test
    void ordinaryUserCannotListManagedAccountsEvenIfALegacyRoleStillContainsIamAdmin() {
        UserManagementRepository repository = mock(UserManagementRepository.class);
        AuthorizationGuard guard = mock(AuthorizationGuard.class);
        IamPrincipal ordinaryUser = new IamPrincipal(
                UserId.parse("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb"),
                "legacy.user",
                "历史普通用户",
                "bcrypt-hash",
                Set.of("PLATFORM_USER"),
                Set.of("IAM_ADMIN"),
                DataScopeContext.all(),
                true);
        when(guard.requireAuthenticated()).thenReturn(ordinaryUser);
        UserManagementService service = new UserManagementService(
                repository,
                guard,
                mock(PasswordEncoder.class),
                mock(IdempotencyService.class),
                mock(SecurityAuditService.class),
                mock(UserSessionRevoker.class));

        assertThrows(org.springframework.security.access.AccessDeniedException.class,
                () -> service.list("", 1, 20));
    }

    @Test
    void createsAnAllScopeOrdinaryUserWithOnlyTheRequestedReportPermissions() {
        UserManagementRepository repository = mock(UserManagementRepository.class);
        AuthorizationGuard guard = mock(AuthorizationGuard.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        IdempotencyService idempotency = mock(IdempotencyService.class);
        SecurityAuditService audit = mock(SecurityAuditService.class);
        UserSessionRevoker sessions = mock(UserSessionRevoker.class);
        IamPrincipal administrator = administrator();
        when(guard.requirePlatformAdministrationWrite("IAM_ADMIN")).thenReturn(administrator);
        when(encoder.encode("unique-password")).thenReturn("bcrypt-hash");
        when(idempotency.execute(any(), any(), any(), any(), eq(ManagedUser.class), any()))
                .thenAnswer(invocation -> ((Supplier<?>) invocation.getArgument(5)).get());
        ManagedUser created = new ManagedUser(
                UUID.randomUUID(), "new.user", "新用户", "普通用户",
                Set.of("BUDGET_VIEW"), true, "0");
        when(repository.createOrdinaryUser(
                any(UUID.class), eq("new.user"), eq("新用户"), eq("bcrypt-hash"), eq(Set.of("BUDGET_VIEW"))))
                .thenReturn(created);

        UserManagementService service = new UserManagementService(
                repository, guard, encoder, idempotency, audit, sessions);
        ManagedUser result;
        try (Password password = new Password("unique-password");
             Password confirmation = new Password("unique-password")) {
            result = service.create(
                    new CreateManagedUser("new.user", "新用户", Set.of("BUDGET_VIEW")),
                    password,
                    confirmation,
                    new IdempotencyKey("create-user-1"),
                    new RequestHash("1".repeat(64)));
        }

        assertEquals(created, result);
        verify(repository).createOrdinaryUser(
                any(UUID.class), eq("new.user"), eq("新用户"), eq("bcrypt-hash"), eq(Set.of("BUDGET_VIEW")));
        verify(audit).record(anyString(), eq(administrator.userId().toString()), eq(created.id().toString()),
                eq("USER_CREATED"), eq("SUCCESS"));
    }

    private IamPrincipal administrator() {
        return new IamPrincipal(
                UserId.parse("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"),
                "platform.admin",
                "平台管理员",
                "bcrypt-hash",
                Set.of("PLATFORM_ADMIN"),
                Set.of("IAM_ADMIN"),
                DataScopeContext.all(),
                true);
    }
}
