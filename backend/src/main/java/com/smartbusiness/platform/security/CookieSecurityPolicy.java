package com.smartbusiness.platform.security;

import java.util.Arrays;
import java.util.Set;

import com.smartbusiness.platform.iam.IamProperties;
import org.springframework.core.env.Environment;

/** Prevents an accidental insecure session or CSRF cookie configuration outside controlled development and test profiles. */
public final class CookieSecurityPolicy {

    private static final Set<String> DEVELOPMENT_PROFILES = Set.of("local", "dev", "test", "e2e");

    private CookieSecurityPolicy() {
    }

    public static void assertOverrideIsSafe(IamProperties properties, Environment environment) {
        if (!properties.getSession().isDevelopmentAllowInsecureCookie()) {
            return;
        }
        String[] activeProfiles = environment.getActiveProfiles();
        boolean onlyExplicitDevelopmentProfiles = activeProfiles.length > 0
                && Arrays.stream(activeProfiles).allMatch(DEVELOPMENT_PROFILES::contains);
        if (!onlyExplicitDevelopmentProfiles) {
            throw new IllegalStateException(
                    "iam.session.development-allow-insecure-cookie is permitted only in local, dev, test, or e2e profiles");
        }
    }
}
