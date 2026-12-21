package com.smartbusiness.platform.iam.session;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.smartbusiness.platform.iam.audit.SecurityAuditService;
import com.smartbusiness.platform.iam.auth.IamPrincipal;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/** 管理员按用户管理编辑授权：生成验证码式编辑密码、设置授权截止时间。 */
@Service
public final class EditGrantPolicyService {

    /** 无易混淆字符（无 0/O/1/I/L）的验证码字母表。 */
    static final String CODE_ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
    static final int CODE_LENGTH = 6;

    private final EditGrantPolicyRepository repository;
    private final PasswordEncoder passwordEncoder;
    private final SecurityAuditService auditService;
    private final SecureRandom random = new SecureRandom();

    public EditGrantPolicyService(
            EditGrantPolicyRepository repository,
            PasswordEncoder passwordEncoder,
            SecurityAuditService auditService) {
        this.repository = repository;
        this.passwordEncoder = passwordEncoder;
        this.auditService = auditService;
    }

    public Optional<EditGrantPolicy> policyFor(UUID userId) {
        return repository.findByUserId(userId);
    }

    /** 编辑解锁密码来源：已生成验证码则用独立密码，否则回退登录密码。 */
    public String expectedPasswordSource(UUID userId) {
        return policyFor(userId).map(policy -> policy.usesDedicatedCode() ? "CODE" : "LOGIN").orElse("LOGIN");
    }

    public List<Map<String, Object>> listUsers(String search) {
        return repository.listUsers(search);
    }

    /** 随机生成验证码式编辑密码；明文只在本返回值中出现一次，服务端仅存 BCrypt 哈希。 */
    public GeneratedCode generateCode(UUID targetUserId, IamPrincipal actor, String requestId) {
        requireManage(actor, targetUserId, requestId, "GENERATE_DENIED");
        StringBuilder code = new StringBuilder(CODE_LENGTH);
        for (int index = 0; index < CODE_LENGTH; index += 1) {
            code.append(CODE_ALPHABET.charAt(random.nextInt(CODE_ALPHABET.length())));
        }
        String value = code.toString();
        repository.upsertCodeHash(targetUserId, passwordEncoder.encode(value), actor.userId().toString());
        auditService.record(requestId, actor.userId().toString(), targetUserId.toString(), "EDIT_GRANT_CODE", "GENERATED");
        return new GeneratedCode(value);
    }

    public void clearCode(UUID targetUserId, IamPrincipal actor, String requestId) {
        requireManage(actor, targetUserId, requestId, "CLEAR_DENIED");
        repository.upsertCodeHash(targetUserId, null, actor.userId().toString());
        auditService.record(requestId, actor.userId().toString(), targetUserId.toString(), "EDIT_GRANT_CODE", "CLEARED");
    }

    public void setDeadline(UUID targetUserId, Instant deadline, IamPrincipal actor, String requestId) {
        requireManage(actor, targetUserId, requestId, "DEADLINE_DENIED");
        repository.upsertDeadline(targetUserId, deadline, actor.userId().toString());
        auditService.record(requestId, actor.userId().toString(), targetUserId.toString(), "EDIT_GRANT_DEADLINE",
                deadline == null ? "CLEARED" : "SET");
    }

    private void requireManage(IamPrincipal actor, UUID targetUserId, String requestId, String deniedOutcome) {
        if (!actor.hasPermission("EDIT_GRANT_MANAGE")) {
            auditService.record(requestId, actor.userId().toString(), targetUserId.toString(), "EDIT_GRANT_POLICY", deniedOutcome);
            throw new AccessDeniedException("EDIT_GRANT_MANAGE permission required");
        }
    }

    public record GeneratedCode(String code) {
    }
}
