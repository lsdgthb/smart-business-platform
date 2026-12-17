package com.smartbusiness.platform.iam;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Explicit security defaults; insecure session cookies require an opt-in development override. */
@ConfigurationProperties("iam")
public class IamProperties {

    private final Session session = new Session();
    private final EditGrant editGrant = new EditGrant();
    private final LoginRateLimit loginRateLimit = new LoginRateLimit();
    private final Bootstrap bootstrap = new Bootstrap();

    public Session getSession() { return session; }
    public EditGrant getEditGrant() { return editGrant; }
    public LoginRateLimit getLoginRateLimit() { return loginRateLimit; }
    public Bootstrap getBootstrap() { return bootstrap; }

    public static class Session {
        private boolean developmentAllowInsecureCookie;
        public boolean isDevelopmentAllowInsecureCookie() { return developmentAllowInsecureCookie; }
        public void setDevelopmentAllowInsecureCookie(boolean value) { developmentAllowInsecureCookie = value; }
    }

    public static class EditGrant {
        private Duration duration = Duration.ofMinutes(30);
        public Duration getDuration() { return duration; }
        public void setDuration(Duration value) { duration = value; }
    }

    public static class LoginRateLimit {
        private int maximumAttempts = 5;
        private int maximumEntries = 10_000;
        private Duration window = Duration.ofMinutes(5);
        public int getMaximumAttempts() { return maximumAttempts; }
        public void setMaximumAttempts(int value) { maximumAttempts = value; }
        public int getMaximumEntries() { return maximumEntries; }
        public void setMaximumEntries(int value) { maximumEntries = value; }
        public Duration getWindow() { return window; }
        public void setWindow(Duration value) { window = value; }
    }

    public static class Bootstrap {
        private String username;
        private String password;
        private String displayName;
        public String getUsername() { return username; }
        public void setUsername(String value) { username = value; }
        public String getPassword() { return password; }
        public void setPassword(String value) { password = value; }
        public String getDisplayName() { return displayName; }
        public void setDisplayName(String value) { displayName = value; }
    }
}
