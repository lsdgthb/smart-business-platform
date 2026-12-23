package com.smartbusiness.platform.iam.admin;

import java.util.Set;
import java.util.UUID;

import com.smartbusiness.platform.common.audit.AuditDigest;
import com.smartbusiness.platform.common.idempotency.IdempotencyKey;
import com.smartbusiness.platform.common.idempotency.RequestHash;
import com.smartbusiness.platform.iam.Password;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Password-safe HTTP contract for administrator-managed ordinary accounts. */
@RestController
@RequestMapping(path = "/api/v1/admin/users", produces = MediaType.APPLICATION_JSON_VALUE)
public class UserManagementController {

    private final UserManagementService service;

    public UserManagementController(UserManagementService service) {
        this.service = service;
    }

    @GetMapping
    public ManagedUserPage list(
            @RequestParam(required = false, defaultValue = "") @Size(max = 160) String keyword,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize) {
        return service.list(keyword, page, pageSize);
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public ManagedUser create(
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody CreateUserRequest request) {
        RequestHash requestHash = hash(request.canonical());
        try (Password password = new Password(request.password());
             Password confirmation = new Password(request.confirmPassword())) {
            return service.create(
                    new CreateManagedUser(request.username(), request.displayName(), request.permissions()),
                    password,
                    confirmation,
                    new IdempotencyKey(idempotencyKey),
                    requestHash);
        }
    }

    @PatchMapping(path = "/{userId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ManagedUser update(
            @PathVariable UUID userId,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody UpdateUserRequest request) {
        return service.update(
                userId,
                new UpdateManagedUser(request.displayName(), request.permissions(), request.version()),
                new IdempotencyKey(idempotencyKey),
                hash(userId + "|" + request.canonical()));
    }

    @PostMapping(path = "/{userId}/reset-password", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ManagedUser resetPassword(
            @PathVariable UUID userId,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody ResetPasswordRequest request) {
        try (Password password = new Password(request.password());
             Password confirmation = new Password(request.confirmPassword())) {
            return service.resetPassword(
                    userId,
                    request.version(),
                    password,
                    confirmation,
                    new IdempotencyKey(idempotencyKey),
                    hash(userId + "|" + request.canonical()));
        }
    }

    @DeleteMapping(path = "/{userId}")
    public UserManagementRepository.DisabledUser delete(
            @PathVariable UUID userId,
            @RequestParam @Pattern(regexp = "0|[1-9][0-9]*") String version,
            @RequestHeader("Idempotency-Key") String idempotencyKey) {
        return service.delete(
                userId,
                version,
                new IdempotencyKey(idempotencyKey),
                hash(userId + "|" + version));
    }

    private RequestHash hash(String canonical) {
        return new RequestHash(AuditDigest.sha256(canonical));
    }

    public record CreateUserRequest(
            @NotBlank @Size(max = 128) @Pattern(regexp = "[A-Za-z0-9._-]+") String username,
            @NotBlank @Size(max = 160) String displayName,
            @NotBlank @Size(max = 1024) String password,
            @NotBlank @Size(max = 1024) String confirmPassword,
            @NotEmpty Set<@Pattern(regexp = "[A-Z_]+") String> permissions) {

        String canonical() {
            return username + "|" + displayName + "|" + sorted(permissions) + "|" + password + "|" + confirmPassword;
        }
    }

    public record UpdateUserRequest(
            @NotBlank @Size(max = 160) String displayName,
            @NotEmpty Set<@Pattern(regexp = "[A-Z_]+") String> permissions,
            @NotBlank @Pattern(regexp = "0|[1-9][0-9]*") String version) {

        String canonical() {
            return displayName + "|" + sorted(permissions) + "|" + version;
        }
    }

    public record ResetPasswordRequest(
            @NotBlank @Size(max = 1024) String password,
            @NotBlank @Size(max = 1024) String confirmPassword,
            @NotBlank @Pattern(regexp = "0|[1-9][0-9]*") String version) {

        String canonical() {
            return password + "|" + confirmPassword + "|" + version;
        }
    }

    private static String sorted(Set<String> permissions) {
        return permissions.stream().sorted().reduce((left, right) -> left + "," + right).orElse("");
    }
}
