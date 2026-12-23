package com.smartbusiness.platform.iam.admin;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Removes all persisted cookie sessions for a user after password reset or logical deletion. */
@Component
public final class UserSessionRevoker {

    private final JdbcTemplate jdbcTemplate;

    public UserSessionRevoker(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public void revokeAll(String username) {
        jdbcTemplate.update("DELETE FROM SPRING_SESSION WHERE PRINCIPAL_NAME = ?", username);
    }
}
