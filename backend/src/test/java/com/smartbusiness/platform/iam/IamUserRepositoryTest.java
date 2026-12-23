package com.smartbusiness.platform.iam;

import java.sql.ResultSet;
import java.util.List;
import java.util.UUID;

import com.smartbusiness.platform.iam.auth.IamPrincipal;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class IamUserRepositoryTest {

    private static final String USER_ID = "11111111-1111-1111-1111-111111111111";

    @Test
    void explicitUserReportProfileReplacesOnlyRoleDerivedReportPermissions() throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        ResultSet user = mock(ResultSet.class);
        when(user.getString("id")).thenReturn(USER_ID);
        when(user.getString("username")).thenReturn("ordinary.user");
        when(user.getString("display_name")).thenReturn("普通用户");
        when(user.getString("password_hash")).thenReturn("bcrypt-hash");
        when(user.getString("status")).thenReturn("ACTIVE");

        when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class))).thenAnswer(invocation -> {
            String sql = invocation.getArgument(0);
            if (sql.contains("FROM iam_user")) {
                @SuppressWarnings("unchecked")
                RowMapper<Object> mapper = invocation.getArgument(1);
                return List.of(mapper.mapRow(user, 0));
            }
            return List.of();
        });
        when(jdbc.queryForList(anyString(), any(Class.class), any(Object[].class))).thenAnswer(invocation -> {
            String sql = invocation.getArgument(0);
            if (sql.contains("SELECT r.role_code")) return List.of("PLATFORM_USER");
            if (sql.contains("user_report_permission_profile")) return List.of("CONTRACT_VIEW");
            if (sql.contains("role_permission")) return List.of("BUDGET_VIEW", "YEAR_MANAGE");
            return List.of();
        });

        IamPrincipal principal = new IamUserRepository(jdbc)
                .findActivePrincipalById(UserId.parse(USER_ID))
                .orElseThrow();

        assertEquals(java.util.Set.of("CONTRACT_VIEW", "YEAR_MANAGE"), principal.permissions());
    }
}
