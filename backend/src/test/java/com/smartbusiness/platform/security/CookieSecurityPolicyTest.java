package com.smartbusiness.platform.security;

import com.smartbusiness.platform.iam.IamProperties;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CookieSecurityPolicyTest {

    @Test
    void rejectsInsecureCookieOverrideWhenNoDevelopmentProfileIsActive() {
        assertThrows(IllegalStateException.class, () -> new SecurityConfiguration(
                insecureProperties(), new MockEnvironment()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"prod", "staging", "production"})
    void rejectsInsecureCookieOverrideInNonDevelopmentProfile(String profile) {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles(profile);

        assertThrows(IllegalStateException.class, () -> new SecurityConfiguration(insecureProperties(), environment));
    }

    @ParameterizedTest
    @ValueSource(strings = {"local", "dev", "test", "e2e"})
    void permitsExplicitDevelopmentProfile(String profile) {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles(profile);

        assertDoesNotThrow(() -> new SecurityConfiguration(insecureProperties(), environment));
    }

    @Test
    void rejectsMixedDevelopmentAndProductionProfiles() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("dev", "prod");

        assertThrows(IllegalStateException.class, () -> new SecurityConfiguration(insecureProperties(), environment));
    }

    @Test
    void keepsProductionCookieSecureWhenNoOverrideIsRequested() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("prod");

        assertDoesNotThrow(() -> new SecurityConfiguration(new IamProperties(), environment));
    }

    private IamProperties insecureProperties() {
        IamProperties properties = new IamProperties();
        properties.getSession().setDevelopmentAllowInsecureCookie(true);
        return properties;
    }
}
