package com.smartbusiness.platform.contract;

import java.util.List;
import java.util.UUID;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Proves the fixed contract department catalogue is complete, ordered and UUID-addressable. */
@Testcontainers(disabledWithoutDocker = true)
class ContractDepartmentOptionMigrationIT {

    private static final List<String> EXPECTED_LABELS = List.of(
            "国开行", "综合事务部", "资产运营部", "机构合作部", "零售业务部", "创新业务部", "风险控制部",
            "人力资源部(HR共享服务中心)", "船舶事业部风险控制部", "船舶事业部市场一部", "船舶事业部市场三部",
            "船舶事业部研发部", "能源与设备业务四部", "船舶事业部技术管理部", "船舶事业部综合事务部",
            "船舶事业部市场二部", "财会部(财务共享服务中心)", "经营管理部(数据管理中心)", "能源与设备业务三部",
            "风险管理部数字化中心", "审计部", "业务审批部", "纪委办公室(党委巡察办)", "人力资源部(党委组织部)",
            "科技租赁业务部", "信息科技部", "普惠金融事业部", "办公室(党委办公室、党委宣传部)", "创新管理部",
            "采购管理部", "资金部", "资产管理部", "能源与设备业务一部", "内控合规部", "经营管理部", "法律事务部",
            "董事会办公室", "船舶事业部", "财会部", "产品市场部", "能源与设备业务二部", "风险管理部", "业务保障部门",
            "业务推动部门", "公司领导", "能源与设备业务事业群", "业务支持部门", "国银航空金融租赁有限公司",
            "公司本部", "集团公司");

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4")
            .withUsername("platform_test")
            .withPassword("platform_test_password");

    @Test
    void v24SeedsExactlyTheApprovedDepartmentCatalogue() {
        DataSource dataSource = new DriverManagerDataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
        Flyway.configure()
                .dataSource(dataSource)
                .locations("classpath:db/migration")
                .target(MigrationVersion.fromVersion("24"))
                .load()
                .migrate();
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);

        List<String> ids = jdbc.queryForList(
                "SELECT id FROM contract_department_option WHERE active = TRUE ORDER BY sort_order, id", String.class);
        List<String> labels = jdbc.queryForList(
                "SELECT label FROM contract_department_option WHERE active = TRUE ORDER BY sort_order, id", String.class);

        assertEquals(50, ids.size());
        ids.forEach(UUID::fromString);
        assertEquals("d1800000-0000-4000-8000-000000000001", ids.getFirst());
        assertEquals("d1800000-0000-4000-8000-000000000050", ids.getLast());
        assertEquals(EXPECTED_LABELS, labels);
    }
}
