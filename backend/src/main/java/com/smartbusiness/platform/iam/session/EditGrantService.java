package com.smartbusiness.platform.iam.session;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

import com.smartbusiness.platform.common.api.BusinessException;
import com.smartbusiness.platform.common.api.RequestIdFilter;
import com.smartbusiness.platform.iam.IamProperties;
import com.smartbusiness.platform.iam.IamUserRepository;
import com.smartbusiness.platform.iam.Password;
import com.smartbusiness.platform.iam.UserId;
import com.smartbusiness.platform.iam.audit.SecurityAuditService;
import com.smartbusiness.platform.iam.auth.IamPrincipal;
import com.smartbusiness.platform.iam.auth.InMemoryFailureRateLimiter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Implements password reauthentication and stores only an expiry proof in the server session. */
@Service
public final class EditGrantService {

    public static final String SESSION_ATTRIBUTE = EditGrantService.class.getName() + ".grant";

    private final IamUserRepository userRepository;
    private final EditGrantPolicyRepository policyRepository;
    private final PasswordEncoder passwordEncoder;
    private final IamProperties properties;
    private final Clock clock;
    private final InMemoryFailureRateLimiter rateLimiter;
    private final SecurityAuditService auditService;

    public EditGrantService(
            IamUserRepository userRepository,
            EditGrantPolicyRepository policyRepository,
            PasswordEncoder passwordEncoder,
            IamProperties properties,
            Clock clock,
            InMemoryFailureRateLimiter rateLimiter,
            SecurityAuditService auditService) {
        this.userRepository = userRepository;
        this.policyRepository = policyRepository;
        this.passwordEncoder = passwordEncoder;
        this.properties = properties;
        this.clock = clock;
        this.rateLimiter = rateLimiter;
        this.auditService = auditService;
    }

    public EditGrant grant(UserId userId, Password password) {
        IamPrincipal principal = currentPrincipal();
        HttpServletRequest request = request();
        String requestId = requestId(request);
        if (!principal.userId().equals(userId)) {
            auditService.record(requestId, principal.userId().toString(), principal.userId().toString(), "EDIT_GRANT", "DENIED");
            throw new AccessDeniedException("Edit grant subject mismatch");
        }
        String key = "edit-grant:" + principal.userId() + ":" + sessionKey(request);
        // 管理员已生成验证码式编辑密码的用户，改验独立密码；否则保持登录密码二次校验。
        EditGrantPolicy policy = policyRepository.findByUserId(userId.value()).orElse(null);
        boolean usesDedicatedCode = policy != null && policy.usesDedicatedCode();
        InMemoryFailureRateLimiter.VerificationResult verification = rateLimiter.verify(
                key,
                properties.getLoginRateLimit().getMaximumAttempts(),
                properties.getLoginRateLimit().getWindow(),
                () -> usesDedicatedCode
                        ? passwordEncoder.matches(password.revealForVerification(), policy.codeHash())
                        : userRepository.findActivePasswordHash(userId)
                                .map(passwordHash -> passwordEncoder.matches(password.revealForVerification(), passwordHash))
                                .orElse(false));
        if (verification == InMemoryFailureRateLimiter.VerificationResult.RATE_LIMITED) {
            if (rateLimiter.markRateLimitRejectionAudited(key)) {
                auditService.record(requestId, principal.userId().toString(), principal.userId().toString(), "EDIT_GRANT", "RATE_LIMITED");
            }
            throw new BusinessException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED");
        }
        if (verification != InMemoryFailureRateLimiter.VerificationResult.MATCHED) {
            auditService.record(requestId, principal.userId().toString(), principal.userId().toString(), "EDIT_GRANT", "FAILURE");
            throw new AccessDeniedException("Edit grant denied");
        }
        // 授权有效期：管理员设置了截止时间则以截止时间为准，否则用系统默认时长。
        Instant expiresAt = policy != null && policy.grantExpiresAt() != null
                ? policy.grantExpiresAt()
                : clock.instant().plus(properties.getEditGrant().getDuration());
        if (!clock.instant().isBefore(expiresAt)) {
            auditService.record(requestId, principal.userId().toString(), principal.userId().toString(), "EDIT_GRANT", "DEADLINE_PASSED");
            throw new BusinessException(HttpStatus.UNPROCESSABLE_ENTITY, "EDIT_GRANT_DEADLINE_PASSED");
        }
        EditGrant grant = new EditGrant(userId, expiresAt);
        request.getSession(true).setAttribute(SESSION_ATTRIBUTE, grant);
        auditService.record(requestId, principal.userId().toString(), principal.userId().toString(), "EDIT_GRANT", "SUCCESS");
        return grant;
    }

    /** 编辑解锁密码来源：CODE = 验证码式独立密码；LOGIN = 登录密码。 */
    public String editGrantMode(UUID userId) {
        return policyRepository.findByUserId(userId)
                .map(policy -> policy.usesDedicatedCode() ? "CODE" : "LOGIN")
                .orElse("LOGIN");
    }

    public void requireValidGrant(UserId userId) {
        EditGrant grant = currentGrant();
        if (grant == null || !grant.userId().equals(userId) || !clock.instant().isBefore(grant.expiresAt())) {
            IamPrincipal principal = currentPrincipal();
            auditService.record(requestId(request()), principal.userId().toString(), principal.userId().toString(), "EDIT_GRANT_REQUIRED", "DENIED");
            throw new BusinessException(HttpStatus.FORBIDDEN, "EDIT_GRANT_REQUIRED");
        }
    }

    public Instant validUntil() {
        EditGrant grant = currentGrant();
        return grant != null && clock.instant().isBefore(grant.expiresAt()) ? grant.expiresAt() : null;
    }

    public void revoke() {
        HttpServletRequest request = request();
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.removeAttribute(SESSION_ATTRIBUTE);
        }
        IamPrincipal principal = currentPrincipal();
        auditService.record(requestId(request), principal.userId().toString(), principal.userId().toString(), "EDIT_GRANT", "REVOKED");
    }

    private EditGrant currentGrant() {
        HttpSession session = request().getSession(false);
        Object value = session == null ? null : session.getAttribute(SESSION_ATTRIBUTE);
        return value instanceof EditGrant grant ? grant : null;
    }

    private IamPrincipal currentPrincipal() {
        Object principal = SecurityContextHolder.getContext().getAuthentication().getPrincipal();
        if (principal instanceof IamPrincipal iamPrincipal) {
            return iamPrincipal;
        }
        throw new AccessDeniedException("Authentication required");
    }

    private HttpServletRequest request() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            return attributes.getRequest();
        }
        throw new IllegalStateException("Edit grants require an HTTP request");
    }

    private String requestId(HttpServletRequest request) {
        Object value = request.getAttribute(RequestIdFilter.REQUEST_ID_ATTRIBUTE);
        return value instanceof String id ? id : "security";
    }

    private String sessionKey(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        return session == null ? "no-session" : session.getId();
    }
}
