package com.smartbusiness.platform.iam.admin;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class UserSessionRevokerTest {

    @Test
    void revokesEveryJdbcSessionForTheTargetUsername() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);

        new UserSessionRevoker(jdbc).revokeAll("ordinary.user");

        verify(jdbc).update(contains("DELETE FROM SPRING_SESSION"), eq("ordinary.user"));
    }
}
