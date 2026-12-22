package com.smartbusiness.platform.iam.session;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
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
import com.smartbusiness.platform.iam.authorization.DataScopeContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EditGrantServiceTest {

    private static final UserId USER_ID = new UserId(UUID.fromString("11111111-1111-1111-1111-111111111111"));

    @AfterEach
    void clearRequestState() {
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void repeatedRateLimitedGrantDoesNotQueryPasswordHashOrRepeatAudit() {
        IamUserRepository userRepository = mock(IamUserRepository.class);
        PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
        SecurityAuditService auditService = mock(SecurityAuditService.class);
        HttpServletRequest request = mock(HttpServletRequest.class);
        HttpSession session = mock(HttpSession.class);
        when(request.getSession(false)).thenReturn(session);
        when(session.getId()).thenReturn("session-1");
        when(request.getAttribute(RequestIdFilter.REQUEST_ID_ATTRIBUTE)).thenReturn("request-1");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        IamPrincipal principal = new IamPrincipal(
                USER_ID, "manager", "Manager", "stored-hash", Set.of(), Set.of(), DataScopeContext.denyAll(), true);
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of()));
        when(userRepository.findActivePasswordHash(USER_ID)).thenReturn(Optional.of("stored-hash"));
        when(passwordEncoder.matches(anyString(), eq("stored-hash"))).thenReturn(false);
        EditGrantPolicyRepository policyRepository = mock(EditGrantPolicyRepository.class);
        when(policyRepository.findByUserId(any(UUID.class))).thenReturn(Optional.empty());
        EditGrantService service = new EditGrantService(
                userRepository,
                policyRepository,
                passwordEncoder,
                rateLimitProperties(),
                Clock.fixed(Instant.parse("2026-12-08T00:00:00Z"), ZoneOffset.UTC),
                new InMemoryFailureRateLimiter(Clock.fixed(Instant.parse("2026-12-08T00:00:00Z"), ZoneOffset.UTC)),
                auditService);

        assertThrows(org.springframework.security.access.AccessDeniedException.class, () -> grant(service));
        assertThrows(BusinessException.class, () -> grant(service));
        assertThrows(BusinessException.class, () -> grant(service));

        verify(userRepository, times(1)).findActivePasswordHash(USER_ID);
        verify(passwordEncoder, times(1)).matches(anyString(), eq("stored-hash"));
        verify(auditService, times(1)).record(
                eq("request-1"), eq(USER_ID.toString()), eq(USER_ID.toString()), eq("EDIT_GRANT"), eq("RATE_LIMITED"));
    }

    @Test
    void dedicatedCodeVerifiesAgainstPolicyHashAndHonoursDeadline() {
        IamUserRepository userRepository = mock(IamUserRepository.class);
        EditGrantPolicyRepository policyRepository = mock(EditGrantPolicyRepository.class);
        PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
        SecurityAuditService auditService = mock(SecurityAuditService.class);
        HttpServletRequest request = mock(HttpServletRequest.class);
        HttpSession session = mock(HttpSession.class);
        when(request.getSession(false)).thenReturn(session);
        when(request.getSession(true)).thenReturn(session);
        when(session.getId()).thenReturn("session-1");
        when(request.getAttribute(RequestIdFilter.REQUEST_ID_ATTRIBUTE)).thenReturn("request-1");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        IamPrincipal principal = new IamPrincipal(
                USER_ID, "manager", "Manager", "stored-hash", Set.of(), Set.of(), DataScopeContext.denyAll(), true);
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of()));
        Instant deadline = Instant.parse("2026-12-09T12:00:00Z");
        when(policyRepository.findByUserId(any(UUID.class))).thenReturn(Optional.of(
                new EditGrantPolicy(USER_ID.value(), "code-hash", deadline, null)));
        when(passwordEncoder.matches(eq("QW3RTY"), eq("code-hash"))).thenReturn(true);
        EditGrantService service = new EditGrantService(
                userRepository,
                policyRepository,
                passwordEncoder,
                rateLimitProperties(),
                Clock.fixed(Instant.parse("2026-12-08T00:00:00Z"), ZoneOffset.UTC),
                new InMemoryFailureRateLimiter(Clock.fixed(Instant.parse("2026-12-08T00:00:00Z"), ZoneOffset.UTC)),
                auditService);

        EditGrant grant = null;
        try (Password password = new Password("QW3RTY")) {
            grant = service.grant(USER_ID, password);
            assertEquals(deadline, grant.expiresAt());
        }
        verify(userRepository, times(0)).findActivePasswordHash(USER_ID);
        verify(session).setAttribute(eq(EditGrantService.SESSION_ATTRIBUTE), grant);
        verify(policyRepository).setGrantedUntil(eq(USER_ID.value()), eq(deadline), eq(USER_ID.toString()));
        verify(auditService).record(
                eq("request-1"), eq(USER_ID.toString()), eq(USER_ID.toString()), eq("EDIT_GRANT"), eq("SUCCESS"));
    }

    /** 解锁凭证持久到用户：会话没了（换标签页、重新登录）也不需要重新输码。 */
    @Test
    void persistentGrantAppliesWithoutSessionProof() {
        IamUserRepository userRepository = mock(IamUserRepository.class);
        EditGrantPolicyRepository policyRepository = mock(EditGrantPolicyRepository.class);
        HttpServletRequest request = mock(HttpServletRequest.class);
        HttpSession session = mock(HttpSession.class);
        when(request.getSession(false)).thenReturn(session);
        when(session.getAttribute(EditGrantService.SESSION_ATTRIBUTE)).thenReturn(null);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        IamPrincipal principal = new IamPrincipal(
                USER_ID, "manager", "Manager", "stored-hash", Set.of(), Set.of(), DataScopeContext.denyAll(), true);
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of()));
        Instant grantedUntil = Instant.parse("2026-12-08T01:00:00Z");
        when(policyRepository.findByUserId(any(UUID.class))).thenReturn(Optional.of(
                new EditGrantPolicy(USER_ID.value(), "code-hash", Instant.parse("2026-12-09T12:00:00Z"), grantedUntil)));
        EditGrantService service = new EditGrantService(
                userRepository, policyRepository, mock(PasswordEncoder.class), new IamProperties(),
                Clock.fixed(Instant.parse("2026-12-08T00:30:00Z"), ZoneOffset.UTC),
                new InMemoryFailureRateLimiter(Clock.fixed(Instant.parse("2026-12-08T00:30:00Z"), ZoneOffset.UTC)),
                mock(SecurityAuditService.class));

        assertEquals(grantedUntil, service.validUntil());
        service.requireValidGrant(USER_ID);
    }

    /** 管理员把截止时间调早即等于撤销，不必等持久凭证自然到期。 */
    @Test
    void adminDeadlineShortensPersistentGrant() {
        EditGrantPolicyRepository policyRepository = mock(EditGrantPolicyRepository.class);
        HttpServletRequest request = mock(HttpServletRequest.class);
        HttpSession session = mock(HttpSession.class);
        when(request.getSession(false)).thenReturn(session);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        IamPrincipal principal = new IamPrincipal(
                USER_ID, "manager", "Manager", "stored-hash", Set.of(), Set.of(), DataScopeContext.denyAll(), true);
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of()));
        when(policyRepository.findByUserId(any(UUID.class))).thenReturn(Optional.of(new EditGrantPolicy(
                USER_ID.value(), "code-hash", Instant.parse("2026-12-08T00:20:00Z"), Instant.parse("2026-12-08T01:00:00Z"))));
        EditGrantService service = new EditGrantService(
                mock(IamUserRepository.class), policyRepository, mock(PasswordEncoder.class), new IamProperties(),
                Clock.fixed(Instant.parse("2026-12-08T00:30:00Z"), ZoneOffset.UTC),
                new InMemoryFailureRateLimiter(Clock.fixed(Instant.parse("2026-12-08T00:30:00Z"), ZoneOffset.UTC)),
                mock(SecurityAuditService.class));

        assertEquals(null, service.validUntil());
        BusinessException exception = assertThrows(BusinessException.class, () -> service.requireValidGrant(USER_ID));
        assertEquals("EDIT_GRANT_REQUIRED", exception.code());
    }

    @Test
    void expiredDeadlineRejectsGrant() {
        IamUserRepository userRepository = mock(IamUserRepository.class);
        EditGrantPolicyRepository policyRepository = mock(EditGrantPolicyRepository.class);
        PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
        SecurityAuditService auditService = mock(SecurityAuditService.class);
        HttpServletRequest request = mock(HttpServletRequest.class);
        HttpSession session = mock(HttpSession.class);
        when(request.getSession(false)).thenReturn(session);
        when(request.getSession(true)).thenReturn(session);
        when(session.getId()).thenReturn("session-1");
        when(request.getAttribute(RequestIdFilter.REQUEST_ID_ATTRIBUTE)).thenReturn("request-1");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        IamPrincipal principal = new IamPrincipal(
                USER_ID, "manager", "Manager", "stored-hash", Set.of(), Set.of(), DataScopeContext.denyAll(), true);
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of()));
        Instant pastDeadline = Instant.parse("2026-12-07T00:00:00Z");
        when(policyRepository.findByUserId(any(UUID.class))).thenReturn(Optional.of(
                new EditGrantPolicy(USER_ID.value(), "code-hash", pastDeadline, null)));
        when(passwordEncoder.matches(anyString(), eq("code-hash"))).thenReturn(true);
        EditGrantService service = new EditGrantService(
                userRepository,
                policyRepository,
                passwordEncoder,
                rateLimitProperties(),
                Clock.fixed(Instant.parse("2026-12-08T00:00:00Z"), ZoneOffset.UTC),
                new InMemoryFailureRateLimiter(Clock.fixed(Instant.parse("2026-12-08T00:00:00Z"), ZoneOffset.UTC)),
                auditService);

        try (Password password = new Password("QW3RTY")) {
            BusinessException exception = assertThrows(BusinessException.class, () -> service.grant(USER_ID, password));
            assertEquals("EDIT_GRANT_DEADLINE_PASSED", exception.code());
        }
    }

    private static void grant(EditGrantService service) {
        try (Password password = new Password("wrong-password")) {
            service.grant(USER_ID, password);
        }
    }

    private static IamProperties rateLimitProperties() {
        IamProperties properties = new IamProperties();
        properties.getLoginRateLimit().setMaximumAttempts(1);
        properties.getLoginRateLimit().setWindow(Duration.ofMinutes(5));
        return properties;
    }
}
