package com.smartbusiness.platform.iam;

import java.util.List;
import java.util.UUID;

import com.smartbusiness.platform.iam.audit.SecurityAuditService;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Creates the first administrator only when all bootstrap material is explicitly supplied through
 * configuration. It never synthesizes credentials and rejects a second initialization attempt.
 */
@Component
public final class IamAdminInitializer implements ApplicationRunner {

    private final IamProperties properties;
    private final InitializerCommand command;

    public IamAdminInitializer(IamProperties properties, InitializerCommand command) {
        this.properties = properties;
        this.command = command;
    }

    @Override
    public void run(ApplicationArguments arguments) {
        IamProperties.Bootstrap bootstrap = properties.getBootstrap();
        boolean anyProvided = isPresent(bootstrap.getUsername()) || isPresent(bootstrap.getPassword()) || isPresent(bootstrap.getDisplayName());
        if (!anyProvided) {
            return;
        }
        if (!isPresent(bootstrap.getUsername()) || !isPresent(bootstrap.getPassword()) || !isPresent(bootstrap.getDisplayName())) {
            command.reject();
            throw new IllegalStateException("IAM bootstrap requires username, password, and display name together");
        }
        command.initialize(bootstrap.getUsername(), bootstrap.getPassword(), bootstrap.getDisplayName());
    }

    private static boolean isPresent(String value) {
        return value != null && !value.isBlank();
    }

    @Service
    static class InitializerCommand {
        private static final String ADMIN_ROLE = "PLATFORM_ADMIN";
        private static final List<String> INITIAL_PERMISSIONS = List.of(
                "IAM_ADMIN", "YEAR_MANAGE", "DICTIONARY_MANAGE",
                "BUDGET_VIEW", "BUDGET_EDIT",
                "CONTRACT_VIEW", "CONTRACT_EDIT",
                "INCIDENT_VIEW", "INCIDENT_EDIT",
                "OVERVIEW_VIEW");

        private final IamUserRepository userRepository;
        private final PasswordEncoder passwordEncoder;
        private final SecurityAuditService auditService;

        InitializerCommand(IamUserRepository userRepository, PasswordEncoder passwordEncoder, SecurityAuditService auditService) {
            this.userRepository = userRepository;
            this.passwordEncoder = passwordEncoder;
            this.auditService = auditService;
        }

        @Transactional
        public void initialize(String username, String password, String displayName) {
            if (userRepository.anyUserExists()) {
                reject();
                throw new IllegalStateException("IAM bootstrap was already completed");
            }
            UserId userId = new UserId(UUID.randomUUID());
            userRepository.createUser(userId, username, displayName, passwordEncoder.encode(password));
            userRepository.ensureRole(UUID.randomUUID().toString(), ADMIN_ROLE, "Platform administrator");
            for (String permission : INITIAL_PERMISSIONS) {
                userRepository.ensurePermission(UUID.randomUUID().toString(), permission, permission);
                userRepository.grantRolePermission(ADMIN_ROLE, permission);
            }
            userRepository.grantRole(userId, ADMIN_ROLE);
            userRepository.grantAllScope(userId);
            auditService.record("bootstrap", userId.toString(), userId.toString(), "ADMIN_INITIALIZED", "SUCCESS");
        }

        public void reject() {
            auditService.record("bootstrap", "system", "system", "ADMIN_INITIALIZATION", "REJECTED");
        }
    }
}
