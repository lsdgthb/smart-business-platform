package com.smartbusiness.platform.dictionary;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DictionaryReferenceTest {

    @Test
    void acceptsAStableUppercaseMachineCodeWithoutChangingItsValue() {
        DictionaryReference reference = new DictionaryReference("BUDGET_CATEGORY", "CAT_1_1_INFORMATION_SYSTEM_OPERATIONS", 2026);

        assertEquals("BUDGET_CATEGORY", reference.typeCode());
        assertEquals("CAT_1_1_INFORMATION_SYSTEM_OPERATIONS", reference.code());
        assertEquals(2026, reference.year());
    }

    @Test
    void rejectsUnsafeOrAmbiguousCodesAndNonFourDigitYears() {
        assertThrows(IllegalArgumentException.class,
                () -> new DictionaryReference("budget_category", "CAT_1", 2026));
        assertThrows(IllegalArgumentException.class,
                () -> new DictionaryReference("BUDGET_CATEGORY", "CAT 1", 2026));
        assertThrows(IllegalArgumentException.class,
                () -> new DictionaryReference("BUDGET_CATEGORY", "CAT_1", 99));
    }

    @Test
    void permissionUpgradeMigrationGrantsBothManagementPermissionsOnlyToExistingPlatformAdministrators() throws IOException {
        var resource = getClass().getResourceAsStream("/db/migration/V5__upgrade_platform_admin_management_permissions.sql");
        assertNotNull(resource);
        String migration = new String(resource.readAllBytes(), StandardCharsets.UTF_8);

        assertTrue(migration.contains("'YEAR_MANAGE'"));
        assertTrue(migration.contains("'DICTIONARY_MANAGE'"));
        assertTrue(migration.contains("ON DUPLICATE KEY UPDATE"));
        assertTrue(migration.contains("INSERT IGNORE INTO role_permission"));
        assertTrue(migration.contains("WHERE r.role_code = 'PLATFORM_ADMIN'"));
        assertFalse(migration.contains("INSERT INTO iam_role"));
        assertFalse(migration.contains("INSERT INTO iam_user"));
    }
}
