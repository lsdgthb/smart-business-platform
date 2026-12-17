package com.smartbusiness.platform.importexport;

import java.util.UUID;

import org.springframework.stereotype.Component;

/** Observes a validation operation after it owns the import-job row lock. */
public interface ImportValidationLockProbe {
    void afterTaskLock(UUID id);

    @Component
    final class Noop implements ImportValidationLockProbe {
        @Override
        public void afterTaskLock(UUID id) {
            // Production intentionally has no additional validation lock behavior.
        }
    }
}
