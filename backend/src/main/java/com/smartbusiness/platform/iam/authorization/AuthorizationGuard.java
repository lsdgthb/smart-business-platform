package com.smartbusiness.platform.iam.authorization;

import com.smartbusiness.platform.common.api.RequestIdFilter;
import com.smartbusiness.platform.iam.audit.SecurityAuditService;
import com.smartbusiness.platform.iam.auth.IamPrincipal;
import com.smartbusiness.platform.iam.session.EditGrantService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Reusable service-layer authorization for authenticated identity, permission, scope, and edit proof. */
@Component
public final class AuthorizationGuard {

    private final EditGrantService editGrantService;
    private final SecurityAuditService auditService;

    public AuthorizationGuard(EditGrantService editGrantService, SecurityAuditService auditService) {
        this.editGrantService = editGrantService;
        this.auditService = auditService;
    }

    public IamPrincipal requireAuthenticated() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof IamPrincipal principal)) {
            auditService.record(requestId(), "anonymous", "anonymous", "AUTH_REQUIRED", "DENIED");
            throw new InsufficientAuthenticationException("Authentication required");
        }
        return principal;
    }

    public void requirePermission(String permission) {
        IamPrincipal principal = requireAuthenticated();
        if (!principal.hasPermission(permission)) {
            auditService.record(requestId(), principal.userId().toString(), principal.userId().toString(), "PERMISSION_DENIED", "DENIED");
            throw new AccessDeniedException("Permission denied");
        }
    }

    public void requireScope(DataScopeResource resource) {
        IamPrincipal principal = requireAuthenticated();
        if (!principal.dataScope().allows(resource)) {
            auditService.record(requestId(), principal.userId().toString(), principal.userId().toString(), "DATA_SCOPE_DENIED", "DENIED");
            throw new AccessDeniedException("Data scope denied");
        }
    }

    public void requireWrite(String permission, DataScopeResource resource) {
        requirePermission(permission);
        requireScope(resource);
        IamPrincipal principal = requireAuthenticated();
        editGrantService.requireValidGrant(principal.userId());
    }

    /**
     * Guards global administration that has no individual domain record to scope. It deliberately
     * requires an ALL data scope in addition to the explicit permission and edit grant.
     */
    public IamPrincipal requirePlatformAdministrationWrite(String permission) {
        requirePermission(permission);
        IamPrincipal principal = requireAuthenticated();
        if (!principal.dataScope().isAll()) {
            auditService.record(requestId(), principal.userId().toString(), principal.userId().toString(), "DATA_SCOPE_DENIED", "DENIED");
            throw new AccessDeniedException("Data scope denied");
        }
        editGrantService.requireValidGrant(principal.userId());
        return principal;
    }

    private String requestId() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            Object value = attributes.getRequest().getAttribute(RequestIdFilter.REQUEST_ID_ATTRIBUTE);
            if (value instanceof String id) {
                return id;
            }
        }
        return "security";
    }
}
