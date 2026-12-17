package com.smartbusiness.platform.iam.auth;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.smartbusiness.platform.common.api.BusinessException;
import com.smartbusiness.platform.iam.IamProperties;
import com.smartbusiness.platform.iam.IamUserRepository;
import com.smartbusiness.platform.iam.Password;
import com.smartbusiness.platform.iam.UserId;
import com.smartbusiness.platform.iam.audit.SecurityAuditService;
import com.smartbusiness.platform.iam.authorization.DataScopeContext;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LocalAuthenticationServiceTest {

    @Test
    void repeatedRateLimitedLoginDoesNotQueryCredentialsOrRepeatAudit() {
        IamUserRepository userRepository = mock(IamUserRepository.class);
        PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
        SecurityAuditService auditService = mock(SecurityAuditService.class);
        IamProperties properties = rateLimitProperties();
        IamPrincipal principal = new IamPrincipal(
                new UserId(UUID.fromString("11111111-1111-1111-1111-111111111111")),
                "manager", "Manager", "stored-hash", Set.of(), Set.of(), DataScopeContext.denyAll(), true);
        when(passwordEncoder.encode(anyString())).thenReturn("unknown-user-hash");
        when(userRepository.findActivePrincipalByUsername("manager")).thenReturn(Optional.of(principal));
        when(passwordEncoder.matches(anyString(), eq("stored-hash"))).thenReturn(false);
        LocalAuthenticationService service = new LocalAuthenticationService(
                userRepository,
                passwordEncoder,
                new InMemoryFailureRateLimiter(Clock.fixed(Instant.parse("2026-12-08T00:00:00Z"), ZoneOffset.UTC)),
                properties,
                auditService);

        assertThrows(BadCredentialsException.class, () -> authenticate(service));
        assertThrows(BusinessException.class, () -> authenticate(service));
        assertThrows(BusinessException.class, () -> authenticate(service));

        verify(userRepository, times(1)).findActivePrincipalByUsername("manager");
        verify(passwordEncoder, times(1)).matches(anyString(), eq("stored-hash"));
        verify(auditService, times(1)).record(
                eq("request-1"), eq("anonymous"), eq("anonymous"), eq("LOGIN"), eq("RATE_LIMITED"));
    }

    private static void authenticate(LocalAuthenticationService service) {
        try (Password password = new Password("wrong-password")) {
            service.authenticate("manager", password, "no-session", "request-1");
        }
    }

    private static IamProperties rateLimitProperties() {
        IamProperties properties = new IamProperties();
        properties.getLoginRateLimit().setMaximumAttempts(1);
        properties.getLoginRateLimit().setWindow(Duration.ofMinutes(5));
        return properties;
    }
}
