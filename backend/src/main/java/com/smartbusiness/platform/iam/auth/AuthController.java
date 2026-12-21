package com.smartbusiness.platform.iam.auth;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.smartbusiness.platform.common.api.RequestIdFilter;
import com.smartbusiness.platform.iam.Password;
import com.smartbusiness.platform.iam.UserId;
import com.smartbusiness.platform.iam.audit.SecurityAuditService;
import com.smartbusiness.platform.iam.session.EditGrant;
import com.smartbusiness.platform.iam.session.EditGrantService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Versioned JSON endpoints for cookie-session local authentication. */
@RestController
@RequestMapping("/api/v1/auth")
public final class AuthController {

    private final LocalAuthenticationService localAuthenticationService;
    private final EditGrantService editGrantService;
    private final SecurityAuditService auditService;
    private final SessionAuthenticationStrategy sessionAuthenticationStrategy;
    private final SecurityContextRepository securityContextRepository;
    private final CookieCsrfTokenRepository csrfTokenRepository;

    public AuthController(
            LocalAuthenticationService localAuthenticationService,
            EditGrantService editGrantService,
            SecurityAuditService auditService,
            SessionAuthenticationStrategy sessionAuthenticationStrategy,
            SecurityContextRepository securityContextRepository,
            CookieCsrfTokenRepository csrfTokenRepository) {
        this.localAuthenticationService = localAuthenticationService;
        this.editGrantService = editGrantService;
        this.auditService = auditService;
        this.sessionAuthenticationStrategy = sessionAuthenticationStrategy;
        this.securityContextRepository = securityContextRepository;
        this.csrfTokenRepository = csrfTokenRepository;
    }

    @GetMapping("/csrf")
    public CsrfResponse csrf(CsrfToken token) {
        return new CsrfResponse(token.getToken(), token.getHeaderName());
    }

    @PostMapping("/login")
    public SessionInfo login(
            @Valid @RequestBody LoginRequest request,
            HttpServletRequest servletRequest,
            HttpServletResponse servletResponse) {
        String username = request.username();
        try (Password password = new Password(request.password())) {
            IamPrincipal principal = localAuthenticationService.authenticate(
                    username, password, rateLimitKey(servletRequest), requestId(servletRequest));
            UsernamePasswordAuthenticationToken authentication = UsernamePasswordAuthenticationToken.authenticated(
                    principal, null, principal.getAuthorities());
            sessionAuthenticationStrategy.onAuthentication(authentication, servletRequest, servletResponse);
            SecurityContext context = SecurityContextHolder.createEmptyContext();
            context.setAuthentication(authentication);
            SecurityContextHolder.setContext(context);
            securityContextRepository.saveContext(context, servletRequest, servletResponse);
            return SessionInfo.from(principal, editGrantService.validUntil(), editGrantService.editGrantMode(principal.userId().value()));
        }
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest request, HttpServletResponse response) {
        IamPrincipal principal = currentPrincipal();
        editGrantService.revoke();
        auditService.record(requestId(request), principal.userId().toString(), principal.userId().toString(), "LOGOUT", "SUCCESS");
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.invalidate();
        }
        csrfTokenRepository.saveToken(null, request, response);
        SecurityContextHolder.clearContext();
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/me")
    public SessionInfo me() {
        IamPrincipal principal = currentPrincipal();
        return SessionInfo.from(principal, editGrantService.validUntil(), editGrantService.editGrantMode(principal.userId().value()));
    }

    @PostMapping("/edit-grant")
    public EditGrantInfo editGrant(@Valid @RequestBody EditGrantRequest request) {
        IamPrincipal principal = currentPrincipal();
        try (Password password = new Password(request.password())) {
            EditGrant grant = editGrantService.grant(principal.userId(), password);
            return new EditGrantInfo(grant.expiresAt());
        }
    }

    private IamPrincipal currentPrincipal() {
        Object principal = SecurityContextHolder.getContext().getAuthentication().getPrincipal();
        if (principal instanceof IamPrincipal iamPrincipal) {
            return iamPrincipal;
        }
        throw new org.springframework.security.authentication.InsufficientAuthenticationException("Authentication required");
    }

    private String requestId(HttpServletRequest request) {
        Object value = request.getAttribute(RequestIdFilter.REQUEST_ID_ATTRIBUTE);
        return value instanceof String id ? id : "security";
    }

    private String rateLimitKey(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        return session == null ? "no-session" : session.getId();
    }

    public record LoginRequest(
            @NotBlank @Size(max = 128) String username,
            @NotBlank @Size(max = 1024) String password) {
    }

    public record EditGrantRequest(@NotBlank @Size(max = 1024) String password) {
    }

    public record CsrfResponse(String token, String headerName) {
    }

    public record EditGrantInfo(Instant expiresAt) {
    }

    public record SessionInfo(
            UUID userId,
            String displayName,
            List<String> roles,
            List<String> permissions,
            DataScopeSummary dataScope,
            Instant editGrantExpiresAt,
            String editGrantMode) {
        static SessionInfo from(IamPrincipal principal, Instant grantExpiry, String editGrantMode) {
            return new SessionInfo(
                    principal.userId().value(),
                    principal.displayName(),
                    principal.roles().stream().sorted().toList(),
                    principal.permissions().stream().sorted().toList(),
                    DataScopeSummary.from(principal),
                    grantExpiry,
                    editGrantMode);
        }
    }

    public record DataScopeSummary(
            String kind,
            List<UUID> departmentIds,
            List<UUID> businessGroupIds,
            List<UUID> ownerIds) {
        static DataScopeSummary from(IamPrincipal principal) {
            var scope = principal.dataScope();
            return new DataScopeSummary(
                    scope.summaryKind().name(),
                    scope.departmentIds().stream().sorted().toList(),
                    scope.businessGroupIds().stream().sorted().toList(),
                    scope.ownerIds().stream().sorted().toList());
        }
    }
}
