package com.smartbusiness.platform.iam.auth;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicReference;

import com.smartbusiness.platform.common.api.BusinessException;
import com.smartbusiness.platform.iam.IamProperties;
import com.smartbusiness.platform.iam.IamUserRepository;
import com.smartbusiness.platform.iam.Password;
import com.smartbusiness.platform.iam.audit.SecurityAuditService;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/** Verifies local BCrypt credentials without exposing account existence or password failures. */
@Service
public final class LocalAuthenticationService {

    private final IamUserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final InMemoryFailureRateLimiter rateLimiter;
    private final IamProperties properties;
    private final SecurityAuditService auditService;
    private final String unknownUserHash;

    public LocalAuthenticationService(
            IamUserRepository userRepository,
            PasswordEncoder passwordEncoder,
            InMemoryFailureRateLimiter rateLimiter,
            IamProperties properties,
            SecurityAuditService auditService) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.rateLimiter = rateLimiter;
        this.properties = properties;
        this.auditService = auditService;
        byte[] random = new byte[32];
        new SecureRandom().nextBytes(random);
        this.unknownUserHash = passwordEncoder.encode(Base64.getEncoder().encodeToString(random));
    }

    public IamPrincipal authenticate(String username, Password password, String rateLimitKey, String requestId) {
        String combinedKey = "login:username:" + username + ":" + rateLimitKey;
        AtomicReference<IamPrincipal> principalReference = new AtomicReference<>();
        InMemoryFailureRateLimiter.VerificationResult verification = rateLimiter.verify(
                combinedKey,
                properties.getLoginRateLimit().getMaximumAttempts(),
                properties.getLoginRateLimit().getWindow(),
                () -> {
                    IamPrincipal principal = userRepository.findActivePrincipalByUsername(username).orElse(null);
                    principalReference.set(principal);
                    String hash = principal == null ? unknownUserHash : principal.getPassword();
                    return passwordEncoder.matches(password.revealForVerification(), hash);
                });
        if (verification == InMemoryFailureRateLimiter.VerificationResult.RATE_LIMITED) {
            if (rateLimiter.markRateLimitRejectionAudited(combinedKey)) {
                auditService.record(requestId, "anonymous", "anonymous", "LOGIN", "RATE_LIMITED");
            }
            throw new BusinessException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED");
        }
        IamPrincipal principal = principalReference.get();
        if (principal == null || verification != InMemoryFailureRateLimiter.VerificationResult.MATCHED) {
            auditService.record(requestId, "anonymous", "anonymous", "LOGIN", "FAILURE");
            throw new BadCredentialsException("Authentication failed");
        }

        auditService.record(requestId, principal.userId().toString(), principal.userId().toString(), "LOGIN", "SUCCESS");
        return principal;
    }
}
