package com.smartbusiness.platform.e2e;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Runtime-only material for disposable acceptance fixtures. This type is registered exclusively by
 * the e2e-profile runner and never supplies defaults for credentials or bearer values.
 */
@ConfigurationProperties("e2e")
public final class E2eFixtureProperties {

    private static final Pattern MCP_TOKEN = Pattern.compile("sbp_[A-Za-z0-9_-]{32,128}");

    private String leaderUsername;
    private String leaderPassword;
    private String budgetUsername;
    private String budgetPassword;
    private String contractUsername;
    private String contractPassword;
    private String concurrencyUsername;
    private String concurrencyPassword;
    private String restrictedUsername;
    private String restrictedPassword;
    private String mcpToken;

    public String getLeaderUsername() { return leaderUsername; }
    public void setLeaderUsername(String value) { leaderUsername = value; }
    public String getLeaderPassword() { return leaderPassword; }
    public void setLeaderPassword(String value) { leaderPassword = value; }
    public String getBudgetUsername() { return budgetUsername; }
    public void setBudgetUsername(String value) { budgetUsername = value; }
    public String getBudgetPassword() { return budgetPassword; }
    public void setBudgetPassword(String value) { budgetPassword = value; }
    public String getContractUsername() { return contractUsername; }
    public void setContractUsername(String value) { contractUsername = value; }
    public String getContractPassword() { return contractPassword; }
    public void setContractPassword(String value) { contractPassword = value; }
    public String getConcurrencyUsername() { return concurrencyUsername; }
    public void setConcurrencyUsername(String value) { concurrencyUsername = value; }
    public String getConcurrencyPassword() { return concurrencyPassword; }
    public void setConcurrencyPassword(String value) { concurrencyPassword = value; }
    public String getRestrictedUsername() { return restrictedUsername; }
    public void setRestrictedUsername(String value) { restrictedUsername = value; }
    public String getRestrictedPassword() { return restrictedPassword; }
    public void setRestrictedPassword(String value) { restrictedPassword = value; }
    public String getMcpToken() { return mcpToken; }
    public void setMcpToken(String value) { mcpToken = value; }

    /** Reports configuration names only so failed startup cannot disclose material supplied by CI. */
    public void requireComplete() {
        List<String> missing = new ArrayList<>();
        required(missing, "E2E_LEADER_USERNAME", leaderUsername);
        required(missing, "E2E_LEADER_PASSWORD", leaderPassword);
        required(missing, "E2E_BUDGET_USERNAME", budgetUsername);
        required(missing, "E2E_BUDGET_PASSWORD", budgetPassword);
        required(missing, "E2E_CONTRACT_USERNAME", contractUsername);
        required(missing, "E2E_CONTRACT_PASSWORD", contractPassword);
        required(missing, "E2E_CONCURRENCY_USERNAME", concurrencyUsername);
        required(missing, "E2E_CONCURRENCY_PASSWORD", concurrencyPassword);
        required(missing, "E2E_RESTRICTED_USERNAME", restrictedUsername);
        required(missing, "E2E_RESTRICTED_PASSWORD", restrictedPassword);
        required(missing, "E2E_MCP_TOKEN", mcpToken);
        if (!missing.isEmpty()) {
            throw new IllegalStateException("E2E fixture configuration is incomplete: " + String.join(", ", missing));
        }
        if (!MCP_TOKEN.matcher(mcpToken).matches()) {
            throw new IllegalStateException("E2E fixture configuration is invalid: E2E_MCP_TOKEN");
        }
    }

    private static void required(List<String> missing, String name, String value) {
        if (value == null || value.isBlank()) missing.add(name);
    }
}
