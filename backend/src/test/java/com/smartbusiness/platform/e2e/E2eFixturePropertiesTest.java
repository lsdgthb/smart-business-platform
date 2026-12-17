package com.smartbusiness.platform.e2e;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class E2eFixturePropertiesTest {

    @Test
    void rejectsIncompleteFixtureMaterialWithoutLeakingAProvidedPassword() {
        E2eFixtureProperties properties = complete();
        properties.setMcpToken("");

        IllegalStateException exception = assertThrows(IllegalStateException.class, properties::requireComplete);

        assertTrue(exception.getMessage().contains("E2E_MCP_TOKEN"));
        assertFalse(exception.getMessage().contains("fixture-password-not-for-logs"));
    }

    @Test
    void acceptsCompleteFixtureMaterial() {
        complete().requireComplete();
    }

    private E2eFixtureProperties complete() {
        E2eFixtureProperties properties = new E2eFixtureProperties();
        properties.setLeaderUsername("leader");
        properties.setLeaderPassword("fixture-password-not-for-logs");
        properties.setBudgetUsername("budget");
        properties.setBudgetPassword("fixture-password-not-for-logs");
        properties.setContractUsername("contract");
        properties.setContractPassword("fixture-password-not-for-logs");
        properties.setConcurrencyUsername("concurrency");
        properties.setConcurrencyPassword("fixture-password-not-for-logs");
        properties.setRestrictedUsername("restricted");
        properties.setRestrictedPassword("fixture-password-not-for-logs");
        properties.setMcpToken("sbp_abcdefghijklmnopqrstuvwxyz0123456789ABCDE");
        return properties;
    }
}
