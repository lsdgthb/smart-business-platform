package com.smartbusiness.platform.iam.admin;

import java.util.UUID;

import com.smartbusiness.platform.common.api.BusinessException;
import com.smartbusiness.platform.common.api.RequestIdFilter;
import com.smartbusiness.platform.common.idempotency.Actor;
import com.smartbusiness.platform.common.idempotency.IdempotencyKey;
import com.smartbusiness.platform.common.idempotency.IdempotencyService;
import com.smartbusiness.platform.common.idempotency.RequestHash;
import com.smartbusiness.platform.common.idempotency.Route;
import com.smartbusiness.platform.iam.Password;
import com.smartbusiness.platform.iam.audit.SecurityAuditService;
import com.smartbusiness.platform.iam.auth.IamPrincipal;
import com.smartbusiness.platform.iam.authorization.AuthorizationGuard;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Transactional account administration with permission, scope, edit-grant and audit enforcement. */
@Service
public class UserManagementService {

    private static final String IAM_ADMIN = "IAM_ADMIN";
    private static final Route CREATE_ROUTE = new Route("/api/v1/admin/users");
    private static final Route UPDATE_ROUTE = new Route("/api/v1/admin/users/{userId}");
    private static final Route RESET_ROUTE = new Route("/api/v1/admin/users/{userId}/reset-password");
    private static final Route DELETE_ROUTE = new Route("/api/v1/admin/users/{userId}");

    private final UserManagementRepository repository;
    private final AuthorizationGuard authorizationGuard;
    private final PasswordEncoder passwordEncoder;
    private final IdempotencyService idempotencyService;
    private final SecurityAuditService auditService;
    private final UserSessionRevoker sessionRevoker;

    public UserManagementService(
            UserManagementRepository repository,
            AuthorizationGuard authorizationGuard,
            PasswordEncoder passwordEncoder,
            IdempotencyService idempotencyService,
            SecurityAuditService auditService,
            UserSessionRevoker sessionRevoker) {
        this.repository = repository;
        this.authorizationGuard = authorizationGuard;
        this.passwordEncoder = passwordEncoder;
        this.idempotencyService = idempotencyService;
        this.auditService = auditService;
        this.sessionRevoker = sessionRevoker;
    }

    public ManagedUserPage list(String keyword, int page, int pageSize) {
        authorizationGuard.requirePermission(IAM_ADMIN);
        requirePlatformAdministrator(authorizationGuard.requireAuthenticated());
        if (page < 1 || pageSize < 1 || pageSize > 100) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "USER_PAGE_INVALID");
        }
        return repository.findPage(keyword, page, pageSize);
    }

    @Transactional
    public ManagedUser create(
            CreateManagedUser command,
            Password password,
            Password confirmation,
            IdempotencyKey idempotencyKey,
            RequestHash requestHash) {
        IamPrincipal administrator = authorizationGuard.requirePlatformAdministrationWrite(IAM_ADMIN);
        requirePlatformAdministrator(administrator);
        Actor actor = new Actor(administrator.userId().toString());
        return idempotencyService.execute(actor, CREATE_ROUTE, idempotencyKey, requestHash, ManagedUser.class, () -> {
            validatePasswordMatch(password, confirmation);
            var permissions = ReportPermissionPolicy.validate(command.permissions());
            try {
                ManagedUser created = repository.createOrdinaryUser(
                        UUID.randomUUID(), command.username().trim(), command.displayName().trim(),
                        passwordEncoder.encode(password.revealForVerification()), permissions);
                auditService.record(requestId(), actor.id(), created.id().toString(), "USER_CREATED", "SUCCESS");
                return created;
            } catch (DuplicateKeyException exception) {
                throw new BusinessException(HttpStatus.CONFLICT, "USERNAME_EXISTS");
            }
        });
    }

    @Transactional
    public ManagedUser update(
            UUID userId,
            UpdateManagedUser command,
            IdempotencyKey idempotencyKey,
            RequestHash requestHash) {
        IamPrincipal administrator = authorizationGuard.requirePlatformAdministrationWrite(IAM_ADMIN);
        requirePlatformAdministrator(administrator);
        Actor actor = new Actor(administrator.userId().toString());
        return idempotencyService.execute(actor, UPDATE_ROUTE, idempotencyKey, requestHash, ManagedUser.class, () -> {
            ManagedUser updated = repository.updateOrdinaryUser(
                    userId, command.displayName().trim(), ReportPermissionPolicy.validate(command.permissions()),
                    parseVersion(command.version()));
            auditService.record(requestId(), actor.id(), userId.toString(), "USER_UPDATED", "SUCCESS");
            return updated;
        });
    }

    @Transactional
    public ManagedUser resetPassword(
            UUID userId,
            String version,
            Password password,
            Password confirmation,
            IdempotencyKey idempotencyKey,
            RequestHash requestHash) {
        IamPrincipal administrator = authorizationGuard.requirePlatformAdministrationWrite(IAM_ADMIN);
        requirePlatformAdministrator(administrator);
        Actor actor = new Actor(administrator.userId().toString());
        return idempotencyService.execute(actor, RESET_ROUTE, idempotencyKey, requestHash, ManagedUser.class, () -> {
            validatePasswordMatch(password, confirmation);
            ManagedUser updated = repository.resetPassword(
                    userId, passwordEncoder.encode(password.revealForVerification()), parseVersion(version));
            sessionRevoker.revokeAll(updated.username());
            auditService.record(requestId(), actor.id(), userId.toString(), "USER_PASSWORD_RESET", "SUCCESS");
            return updated;
        });
    }

    @Transactional
    public UserManagementRepository.DisabledUser delete(
            UUID userId,
            String version,
            IdempotencyKey idempotencyKey,
            RequestHash requestHash) {
        IamPrincipal administrator = authorizationGuard.requirePlatformAdministrationWrite(IAM_ADMIN);
        requirePlatformAdministrator(administrator);
        Actor actor = new Actor(administrator.userId().toString());
        return idempotencyService.execute(
                actor,
                DELETE_ROUTE,
                idempotencyKey,
                requestHash,
                UserManagementRepository.DisabledUser.class,
                () -> {
                    UserManagementRepository.DisabledUser disabled = repository.disable(userId, parseVersion(version));
                    sessionRevoker.revokeAll(disabled.username());
                    auditService.record(requestId(), actor.id(), userId.toString(), "USER_DELETED", "SUCCESS");
                    return disabled;
                });
    }

    private void validatePasswordMatch(Password password, Password confirmation) {
        String first = password.revealForVerification();
        String second = confirmation.revealForVerification();
        if (!first.equals(second)) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "PASSWORD_CONFIRMATION_MISMATCH");
        }
    }

    private void requirePlatformAdministrator(IamPrincipal principal) {
        if (!principal.roles().contains("PLATFORM_ADMIN")) {
            throw new AccessDeniedException("Platform administrator role required");
        }
    }

    private long parseVersion(String value) {
        try {
            long version = Long.parseLong(value);
            if (version < 0) {
                throw new NumberFormatException("negative version");
            }
            return version;
        } catch (NumberFormatException exception) {
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "USER_VERSION_INVALID");
        }
    }

    private String requestId() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            HttpServletRequest request = attributes.getRequest();
            Object value = request.getAttribute(RequestIdFilter.REQUEST_ID_ATTRIBUTE);
            if (value instanceof String id) {
                return id;
            }
        }
        return "user-admin";
    }
}
