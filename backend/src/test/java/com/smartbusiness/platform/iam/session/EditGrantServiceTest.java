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

import static org.junit.jupiter.api.Assertions.assertThrows;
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
        EditGrantService service = new EditGrantService(
                userRepository,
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
