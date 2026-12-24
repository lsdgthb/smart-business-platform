package com.smartbusiness.platform.iam.session;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.smartbusiness.platform.common.api.RequestIdFilter;
import com.smartbusiness.platform.iam.auth.IamPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** 管理员按用户管理编辑授权（验证码式编辑密码 + 授权截止时间）。 */
@RestController
@RequestMapping("/api/v1/iam")
public class EditGrantPolicyController {

    private final EditGrantPolicyService policyService;

    public EditGrantPolicyController(EditGrantPolicyService policyService) {
        this.policyService = policyService;
    }

    public record UserPolicyView(
            UUID userId,
            String username,
            String displayName,
            String status,
            boolean hasCode,
            Instant grantExpiresAt,
            Instant policyUpdatedAt) {
    }

    public record GeneratedCodeView(String code) {
    }

    public record DeadlineRequest(String grantExpiresAt) {
    }

    @GetMapping("/edit-grant-policies")
    public List<UserPolicyView> list(@RequestParam(value = "search", required = false) String search) {
        List<Map<String, Object>> rows = policyService.listUsers(search);
        return rows.stream().map(row -> new UserPolicyView(
                UUID.fromString(String.valueOf(row.get("id"))),
                String.valueOf(row.get("username")),
                String.valueOf(row.get("display_name")),
                String.valueOf(row.get("status")),
                hasCode(row.get("has_code")),
                deadline(row),
                updatedAt(row))).toList();
    }

    /** MySQL 的布尔表达式经 JDBC 返回为数值 1/0（而非 java Boolean），需兼容 Boolean/Number/String。 */
    private static boolean hasCode(Object value) {
        if (value instanceof Boolean flag) return flag;
        if (value instanceof Number number) return number.intValue() != 0;
        return value != null && Boolean.parseBoolean(value.toString());
    }

    @PostMapping("/users/{userId}/edit-grant-code")
    public ResponseEntity<GeneratedCodeView> generateCode(@PathVariable String userId) {
        UUID target = UUID.fromString(userId);
        IamPrincipal actor = currentPrincipal();
        EditGrantPolicyService.GeneratedCode code = policyService.generateCode(target, actor, requestId());
        return ResponseEntity.status(HttpStatus.CREATED).body(new GeneratedCodeView(code.code()));
    }

    @DeleteMapping("/users/{userId}/edit-grant-code")
    public ResponseEntity<Void> clearCode(@PathVariable String userId) {
        policyService.clearCode(UUID.fromString(userId), currentPrincipal(), requestId());
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/users/{userId}/edit-grant-policy")
    public ResponseEntity<Void> setDeadline(@PathVariable String userId, @RequestBody DeadlineRequest request) {
        UUID target = UUID.fromString(userId);
        Instant deadline = parseDeadline(request.grantExpiresAt());
        policyService.setDeadline(target, deadline, currentPrincipal(), requestId());
        return ResponseEntity.noContent().build();
    }

    private Instant parseDeadline(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            LocalDateTime parsed = LocalDateTime.parse(value);
            return parsed.toInstant(ZoneOffset.UTC);
        } catch (DateTimeParseException exception) {
            try {
                return Instant.parse(value);
            } catch (DateTimeParseException fallback) {
                throw new AccessDeniedException("Invalid deadline format");
            }
        }
    }

    private Instant deadline(Map<String, Object> row) {
        return EditGrantPolicyRepository.toInstant(row.get("grant_expires_at"));
    }

    private Instant updatedAt(Map<String, Object> row) {
        return EditGrantPolicyRepository.toInstant(row.get("policy_updated_at"));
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
        throw new IllegalStateException("Edit grant policy management requires an HTTP request");
    }

    private String requestId() {
        HttpServletRequest request = request();
        Object value = request.getAttribute(RequestIdFilter.REQUEST_ID_ATTRIBUTE);
        return value instanceof String id ? id : "security";
    }
}
