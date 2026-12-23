package com.smartbusiness.platform.e2e;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartbusiness.platform.common.audit.AuditCommand;
import com.smartbusiness.platform.common.audit.AuditDigest;
import com.smartbusiness.platform.common.audit.AuditWriter;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Creates disposable acceptance-test identities and records only while the Spring e2e profile is
 * active. It has no HTTP surface and refuses blank material rather than synthesizing credentials.
 */
@Component
@Profile("e2e")
@EnableConfigurationProperties(E2eFixtureProperties.class)
public final class E2eFixtureInitializer implements ApplicationRunner {

    private final E2eFixtureProperties properties;
    private final E2eFixtureSeeder seeder;

    public E2eFixtureInitializer(E2eFixtureProperties properties, E2eFixtureSeeder seeder) {
        this.properties = properties;
        this.seeder = seeder;
    }

    @Override
    public void run(ApplicationArguments arguments) {
        properties.requireComplete();
        seeder.seed(properties);
    }

    @Service
    @Profile("e2e")
    static class E2eFixtureSeeder {
        private static final int YEAR = 2026;
        private static final int CROSS_YEAR_CONTRACT_YEAR = 2025;
        private static final int EMPTY_BUDGET_YEAR = 2027;
        private static final int NO_WARNING_YEAR = 2028;
        private static final String ACTOR = "e2e-fixture";
        private static final UUID ALLOWED_DEPARTMENT = UUID.fromString("a2a00000-0000-4000-8000-000000000001");
        private static final UUID BLOCKED_DEPARTMENT = UUID.fromString("b2b00000-0000-4000-8000-000000000002");
        private static final UUID ALLOWED_BUDGET = UUID.fromString("a2a00000-0000-4000-8000-000000000011");
        private static final UUID BLOCKED_BUDGET = UUID.fromString("b2b00000-0000-4000-8000-000000000012");
        private static final UUID MUTABLE_BUDGET = UUID.fromString("a2a00000-0000-4000-8000-000000000013");
        private static final UUID DETAIL_BUDGET = UUID.fromString("a2a00000-0000-4000-8000-000000000014");
        static final UUID ALLOCATION_BUDGET_ALPHA = UUID.fromString("a2a00000-0000-4000-8000-000000000015");
        static final UUID ALLOCATION_BUDGET_BETA = UUID.fromString("a2a00000-0000-4000-8000-000000000016");
        private static final UUID ALLOWED_WARNING_BUDGET = UUID.fromString("a2a00000-0000-4000-8000-000000000017");
        private static final UUID BLOCKED_WARNING_BUDGET = UUID.fromString("b2b00000-0000-4000-8000-000000000018");
        private static final UUID MATCHING_WARNING_BUDGET = UUID.fromString("a2a00000-0000-4000-8000-000000000019");
        private static final UUID CONTRACT = UUID.fromString("a2a00000-0000-4000-8000-000000000021");
        private static final UUID CROSS_YEAR_CONTRACT = UUID.fromString("a2a00000-0000-4000-8000-000000000022");
        static final UUID ALLOCATION_EXECUTION_LINE = UUID.fromString("a2a00000-0000-4000-8000-000000000023");
        static final UUID ALLOCATION_TARGET_ALPHA = UUID.fromString("a2a00000-0000-4000-8000-000000000061");
        static final UUID ALLOCATION_TARGET_BETA = UUID.fromString("a2a00000-0000-4000-8000-000000000062");
        private static final UUID ALLOWED_INCIDENT = UUID.fromString("a2a00000-0000-4000-8000-000000000031");
        private static final UUID BLOCKED_INCIDENT = UUID.fromString("b2b00000-0000-4000-8000-000000000032");
        private static final UUID MCP_CLIENT = UUID.fromString("a2a00000-0000-4000-8000-000000000041");
        private static final UUID MCP_KEY = UUID.fromString("a2a00000-0000-4000-8000-000000000042");

        private final JdbcTemplate jdbcTemplate;
        private final PasswordEncoder passwordEncoder;
        private final AuditWriter auditWriter;
        private final ObjectMapper objectMapper;

        E2eFixtureSeeder(JdbcTemplate jdbcTemplate, PasswordEncoder passwordEncoder, AuditWriter auditWriter, ObjectMapper objectMapper) {
            this.jdbcTemplate = jdbcTemplate;
            this.passwordEncoder = passwordEncoder;
            this.auditWriter = auditWriter;
            this.objectMapper = objectMapper;
        }

        @Transactional
        public void seed(E2eFixtureProperties properties) {
            ensureYear(CROSS_YEAR_CONTRACT_YEAR);
            ensureYear(YEAR);
            ensureYear(EMPTY_BUDGET_YEAR);
            ensureYear(NO_WARNING_YEAR);
            ensureUsers(properties);
            ensureFixtureDictionary();
            ensureContract();
            ensureCrossYearContract();
            ensureBudgetProject(ALLOWED_BUDGET, "验收范围内预算项目", ALLOWED_DEPARTMENT);
            ensureBudgetProject(BLOCKED_BUDGET, "验收范围外预算项目", BLOCKED_DEPARTMENT);
            ensureBudgetProject(MUTABLE_BUDGET, "验收可编辑预算项目", ALLOWED_DEPARTMENT);
            ensureDetailBudgetProject();
            ensureWarningBudgetProject(ALLOWED_WARNING_BUDGET, "经营保障预警项目", ALLOWED_DEPARTMENT);
            ensureWarningBudgetProject(BLOCKED_WARNING_BUDGET, "范围外预警项目", BLOCKED_DEPARTMENT);
            ensureMatchingWarningBudgetProject();
            seedPaymentAllocationFixtures();
            ensureIncident(ALLOWED_INCIDENT, "验收范围内异常", ALLOWED_DEPARTMENT);
            ensureIncident(BLOCKED_INCIDENT, "验收范围外异常", BLOCKED_DEPARTMENT);
            ensureMcpAccount(properties.getMcpToken());
            auditWriter.record(new AuditCommand(
                    "e2e-fixture", ACTOR, "e2e-fixture", "2026", "INITIALIZED", "SUCCESS",
                    objectMapper.createObjectNode(), objectMapper.createObjectNode(),
                    objectMapper.createObjectNode().put("users", 5).put("year", YEAR).put("restrictedScope", "DEPARTMENT"),
                    AuditDigest.sha256("e2e-fixture:requested"), AuditDigest.sha256("e2e-fixture:initialized")));
        }

        void ensureYear(int year) {
            jdbcTemplate.update("""
                    INSERT IGNORE INTO fiscal_year (
                        fiscal_year, status, version, created_at, created_by, updated_at, updated_by)
                    VALUES (?, 'OPEN', 0, UTC_TIMESTAMP(6), ?, UTC_TIMESTAMP(6), ?)
                    """, year, ACTOR, ACTOR);
        }

        private void ensureUsers(E2eFixtureProperties properties) {
            ensureUser("leader", properties.getLeaderUsername(), properties.getLeaderPassword(), permissionsFor("leader"), null);
            ensureUser("budget", properties.getBudgetUsername(), properties.getBudgetPassword(), permissionsFor("budget"), null);
            ensureUser("contract", properties.getContractUsername(), properties.getContractPassword(), permissionsFor("contract"), null);
            ensureUser("concurrency", properties.getConcurrencyUsername(), properties.getConcurrencyPassword(), permissionsFor("concurrency"), null);
            ensureUser("restricted", properties.getRestrictedUsername(), properties.getRestrictedPassword(), permissionsFor("restricted"), ALLOWED_DEPARTMENT);
        }

        static Set<String> permissionsFor(String fixtureName) {
            return switch (fixtureName) {
                case "leader" -> Set.of("BUDGET_VIEW", "CONTRACT_VIEW", "INCIDENT_VIEW", "OVERVIEW_VIEW");
                case "budget" -> Set.of("BUDGET_VIEW", "BUDGET_EDIT", "CONTRACT_VIEW", "INCIDENT_VIEW", "INCIDENT_EDIT", "OVERVIEW_VIEW");
                case "concurrency" -> Set.of("BUDGET_VIEW", "BUDGET_EDIT", "CONTRACT_VIEW", "OVERVIEW_VIEW");
                case "contract" -> Set.of("CONTRACT_VIEW", "OVERVIEW_VIEW");
                case "restricted" -> Set.of("BUDGET_VIEW", "CONTRACT_VIEW", "INCIDENT_VIEW", "OVERVIEW_VIEW");
                default -> throw new IllegalArgumentException("Unknown E2E fixture identity: " + fixtureName);
            };
        }

        void ensureUser(String fixtureName, String username, String password, Set<String> permissions, UUID departmentScope) {
            UUID userId = fixtureId("user:" + fixtureName);
            String roleCode = "E2E_" + fixtureName.toUpperCase() + "_ROLE";
            jdbcTemplate.update("""
                    INSERT INTO iam_user (id, username, display_name, password_hash, status, created_at, updated_at)
                    VALUES (?, ?, ?, ?, 'ACTIVE', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                    ON DUPLICATE KEY UPDATE display_name = VALUES(display_name), password_hash = VALUES(password_hash),
                        status = 'ACTIVE', updated_at = UTC_TIMESTAMP(6)
                    """, userId.toString(), username, fixtureDisplayName(fixtureName), passwordEncoder.encode(password));
            ensureRole(roleCode, fixtureDisplayName(fixtureName) + "角色");
            jdbcTemplate.update("""
                    DELETE FROM role_permission
                    WHERE role_id = (SELECT id FROM iam_role WHERE role_code = ?)
                    """, roleCode);
            for (String permission : permissions) {
                ensurePermission(permission);
                jdbcTemplate.update("""
                        INSERT IGNORE INTO role_permission (role_id, permission_id, granted_at)
                        SELECT r.id, p.id, UTC_TIMESTAMP(6) FROM iam_role r JOIN iam_permission p
                        WHERE r.role_code = ? AND p.permission_code = ?
                        """, roleCode, permission);
            }
            jdbcTemplate.update("DELETE FROM user_role WHERE user_id = ?", userId.toString());
            jdbcTemplate.update("""
                    INSERT IGNORE INTO user_role (user_id, role_id, granted_at)
                    SELECT ?, id, UTC_TIMESTAMP(6) FROM iam_role WHERE role_code = ?
                    """, userId.toString(), roleCode);
            jdbcTemplate.update("DELETE FROM user_data_scope WHERE user_id = ?", userId.toString());
            if (departmentScope == null) {
                jdbcTemplate.update("""
                        INSERT INTO user_data_scope (id, user_id, scope_type, scope_target_id, created_at)
                        VALUES (?, ?, 'ALL', NULL, UTC_TIMESTAMP(6))
                        """, fixtureId("scope:" + fixtureName).toString(), userId.toString());
            } else {
                jdbcTemplate.update("""
                        INSERT INTO user_data_scope (id, user_id, scope_type, scope_target_id, created_at)
                        VALUES (?, ?, 'DEPARTMENT', ?, UTC_TIMESTAMP(6))
                        """, fixtureId("scope:" + fixtureName).toString(), userId.toString(), departmentScope.toString());
            }
        }

        private static String fixtureDisplayName(String fixtureName) {
            return switch (fixtureName) {
                case "leader" -> "验收领导";
                case "budget" -> "验收预算经理";
                case "contract" -> "验收合同经理";
                case "concurrency" -> "验收并发经理";
                case "restricted" -> "验收限域经理";
                default -> throw new IllegalArgumentException("Unknown E2E fixture identity: " + fixtureName);
            };
        }

        private void ensureRole(String code, String displayName) {
            jdbcTemplate.update("""
                    INSERT INTO iam_role (id, role_code, display_name, created_at, updated_at)
                    VALUES (?, ?, ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                    ON DUPLICATE KEY UPDATE display_name = VALUES(display_name), updated_at = VALUES(updated_at)
                    """, fixtureId("role:" + code).toString(), code, displayName);
        }

        private void ensurePermission(String code) {
            jdbcTemplate.update("""
                    INSERT INTO iam_permission (id, permission_code, display_name, created_at, updated_at)
                    VALUES (?, ?, ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                    ON DUPLICATE KEY UPDATE display_name = VALUES(display_name), updated_at = VALUES(updated_at)
                    """, fixtureId("permission:" + code).toString(), code, code);
        }

        private void ensureFixtureDictionary() {
            jdbcTemplate.update("""
                    INSERT INTO dict_item (type_code, code, label_raw, parent_code, effective_from_year, effective_to_year,
                        active, sort_order, version, created_at, created_by, updated_at, updated_by)
                    VALUES ('CONTRACT_STATUS', 'E2E_HISTORICAL_STATUS', '历史已停用状态', NULL, ?, NULL,
                        FALSE, 999, 0, UTC_TIMESTAMP(6), ?, UTC_TIMESTAMP(6), ?)
                    ON DUPLICATE KEY UPDATE label_raw = VALUES(label_raw), active = FALSE, updated_at = UTC_TIMESTAMP(6), updated_by = VALUES(updated_by)
                    """, YEAR, ACTOR, ACTOR);
        }

        private void ensureContract() {
            jdbcTemplate.update("""
                    INSERT INTO contract (id, fiscal_year, contract_number_raw, contract_number_normalized, name, active,
                        contract_status_code, department_id, version, created_at, created_by, updated_at, updated_by)
                    VALUES (?, ?, 'E2E-CONTRACT-2026', 'E2E-CONTRACT-2026', '验收历史合同', TRUE,
                        'E2E_HISTORICAL_STATUS', ?, 0, UTC_TIMESTAMP(6), ?, UTC_TIMESTAMP(6), ?)
                    ON DUPLICATE KEY UPDATE name = VALUES(name), active = TRUE, contract_status_code = VALUES(contract_status_code),
                        department_id = VALUES(department_id), updated_at = UTC_TIMESTAMP(6), updated_by = VALUES(updated_by)
                    """, CONTRACT.toString(), YEAR, ALLOWED_DEPARTMENT.toString(), ACTOR, ACTOR);
        }

        private void ensureCrossYearContract() {
            jdbcTemplate.update("""
                    INSERT INTO contract (id, fiscal_year, contract_number_raw, contract_number_normalized, name, active,
                        department_id, version, created_at, created_by, updated_at, updated_by)
                    VALUES (?, 2025, 'E2E-CONTRACT-2025', 'E2E-CONTRACT-2025', '验收跨年度合同', TRUE,
                        ?, 0, UTC_TIMESTAMP(6), ?, UTC_TIMESTAMP(6), ?)
                    ON DUPLICATE KEY UPDATE name = VALUES(name), active = TRUE, department_id = VALUES(department_id),
                        updated_at = UTC_TIMESTAMP(6), updated_by = VALUES(updated_by)
                    """, CROSS_YEAR_CONTRACT.toString(), ALLOWED_DEPARTMENT.toString(), ACTOR, ACTOR);
        }

        private void ensureBudgetProject(UUID id, String name, UUID departmentId) {
            jdbcTemplate.update("""
                    INSERT INTO budget_project (id, fiscal_year, project_name, primary_category_code, secondary_category_code,
                        annual_expected_expenditure_cents, quarter_one_total_cents, quarter_two_total_cents,
                        quarter_three_total_cents, quarter_four_total_cents, active, department_id, version,
                        created_at, created_by, updated_at, updated_by)
                    VALUES (?, ?, ?, 'CAT_1_OPERATIONS', 'CAT_1_1_INFORMATION_SYSTEM_OPERATIONS', 1000000, 250000, 250000, 250000, 250000,
                        TRUE, ?, 0, UTC_TIMESTAMP(6), ?, UTC_TIMESTAMP(6), ?)
                    ON DUPLICATE KEY UPDATE project_name = VALUES(project_name), active = TRUE, department_id = VALUES(department_id),
                        updated_at = UTC_TIMESTAMP(6), updated_by = VALUES(updated_by)
                    """, id.toString(), YEAR, name, departmentId.toString(), ACTOR, ACTOR);
        }

        private void ensureDetailBudgetProject() {
            jdbcTemplate.update("""
                    INSERT INTO budget_project (id, fiscal_year, project_name, primary_category_code, secondary_category_code,
                        annual_expected_expenditure_cents, quarter_one_total_cents, quarter_two_total_cents,
                        quarter_three_total_cents, quarter_four_total_cents, active, model_version, department_id, version,
                        created_at, created_by, updated_at, updated_by)
                    VALUES (?, ?, '验收合同明细预算项目', 'CAT_1_OPERATIONS', 'CAT_1_1_INFORMATION_SYSTEM_OPERATIONS',
                        0, 0, 0, 0, 0, TRUE, 'DETAIL', ?, 0, UTC_TIMESTAMP(6), ?, UTC_TIMESTAMP(6), ?)
                    ON DUPLICATE KEY UPDATE project_name = VALUES(project_name), active = TRUE,
                        model_version = 'DETAIL', department_id = VALUES(department_id),
                        updated_at = UTC_TIMESTAMP(6), updated_by = VALUES(updated_by)
                    """, DETAIL_BUDGET.toString(), YEAR, ALLOWED_DEPARTMENT.toString(), ACTOR, ACTOR);
        }

        private void ensureWarningBudgetProject(UUID id, String name, UUID departmentId) {
            jdbcTemplate.update("""
                    INSERT INTO budget_project (id, fiscal_year, project_name, primary_category_code, secondary_category_code,
                        annual_expected_expenditure_cents, quarter_one_total_cents, quarter_two_total_cents,
                        quarter_three_total_cents, quarter_four_total_cents, active, department_id, version,
                        created_at, created_by, updated_at, updated_by)
                    VALUES (?, ?, ?, 'CAT_1_OPERATIONS', 'CAT_1_1_INFORMATION_SYSTEM_OPERATIONS',
                        10000000, 2500000, 2500000, 2000000, 2000000, TRUE, ?, 0,
                        UTC_TIMESTAMP(6), ?, UTC_TIMESTAMP(6), ?)
                    ON DUPLICATE KEY UPDATE project_name = VALUES(project_name),
                        annual_expected_expenditure_cents = VALUES(annual_expected_expenditure_cents),
                        quarter_one_total_cents = VALUES(quarter_one_total_cents),
                        quarter_two_total_cents = VALUES(quarter_two_total_cents),
                        quarter_three_total_cents = VALUES(quarter_three_total_cents),
                        quarter_four_total_cents = VALUES(quarter_four_total_cents),
                        active = TRUE, department_id = VALUES(department_id),
                        updated_at = UTC_TIMESTAMP(6), updated_by = VALUES(updated_by)
                    """, id.toString(), YEAR, name, departmentId.toString(), ACTOR, ACTOR);
        }

        private void ensureMatchingWarningBudgetProject() {
            jdbcTemplate.update("""
                    INSERT INTO budget_project (id, fiscal_year, project_name, primary_category_code, secondary_category_code,
                        annual_expected_expenditure_cents, quarter_one_total_cents, quarter_two_total_cents,
                        quarter_three_total_cents, quarter_four_total_cents, active, department_id, version,
                        created_at, created_by, updated_at, updated_by)
                    VALUES (?, ?, '年度计划一致项目', 'CAT_1_OPERATIONS', 'CAT_1_1_INFORMATION_SYSTEM_OPERATIONS',
                        10000000, 2500000, 2500000, 2500000, 2500000, TRUE, ?, 0,
                        UTC_TIMESTAMP(6), ?, UTC_TIMESTAMP(6), ?)
                    ON DUPLICATE KEY UPDATE annual_expected_expenditure_cents = VALUES(annual_expected_expenditure_cents),
                        quarter_one_total_cents = VALUES(quarter_one_total_cents),
                        quarter_two_total_cents = VALUES(quarter_two_total_cents),
                        quarter_three_total_cents = VALUES(quarter_three_total_cents),
                        quarter_four_total_cents = VALUES(quarter_four_total_cents), active = TRUE,
                        department_id = VALUES(department_id), updated_at = UTC_TIMESTAMP(6), updated_by = VALUES(updated_by)
                    """, MATCHING_WARNING_BUDGET.toString(), NO_WARNING_YEAR, ALLOWED_DEPARTMENT.toString(), ACTOR, ACTOR);
        }

        void seedPaymentAllocationFixtures() {
            ensureAllocationBudgetProject(ALLOCATION_BUDGET_ALPHA, "验收支付分摊项目甲", ALLOWED_DEPARTMENT);
            ensureAllocationBudgetProject(ALLOCATION_BUDGET_BETA, "验收支付分摊项目乙", BLOCKED_DEPARTMENT);
            ensureAuthoritativePaymentSource();
            ensureAllocationTarget(ALLOCATION_TARGET_ALPHA, ALLOCATION_BUDGET_ALPHA, "甲目标");
            ensureAllocationTarget(ALLOCATION_TARGET_BETA, ALLOCATION_BUDGET_BETA, "乙目标");
            jdbcTemplate.update("""
                    UPDATE contract_payment_allocation
                    SET active = FALSE, version = version + 1,
                        updated_at = UTC_TIMESTAMP(6), updated_by = ?
                    WHERE active = TRUE
                      AND (execution_line_id = ? OR budget_contract_detail_id IN (?, ?))
                    """, ACTOR, ALLOCATION_EXECUTION_LINE.toString(),
                    ALLOCATION_TARGET_ALPHA.toString(), ALLOCATION_TARGET_BETA.toString());
        }

        private void ensureAllocationBudgetProject(UUID id, String name, UUID departmentId) {
            jdbcTemplate.update("""
                    INSERT INTO budget_project (id, fiscal_year, project_name, primary_category_code, secondary_category_code,
                        annual_expected_expenditure_cents, quarter_one_total_cents, quarter_two_total_cents,
                        quarter_three_total_cents, quarter_four_total_cents, active, model_version, department_id, version,
                        created_at, created_by, updated_at, updated_by)
                    VALUES (?, ?, ?, 'CAT_1_OPERATIONS', 'CAT_1_1_INFORMATION_SYSTEM_OPERATIONS',
                        100000, 100000, 0, 0, 0, TRUE, 'DETAIL', ?, 0,
                        UTC_TIMESTAMP(6), ?, UTC_TIMESTAMP(6), ?)
                    ON DUPLICATE KEY UPDATE
                        version = version + IF(
                            NOT (project_name <=> VALUES(project_name))
                            OR NOT (annual_expected_expenditure_cents <=> VALUES(annual_expected_expenditure_cents))
                            OR NOT (quarter_one_total_cents <=> VALUES(quarter_one_total_cents))
                            OR NOT (quarter_two_total_cents <=> 0)
                            OR NOT (quarter_three_total_cents <=> 0)
                            OR NOT (quarter_four_total_cents <=> 0)
                            OR NOT (active <=> TRUE)
                            OR NOT (model_version <=> 'DETAIL')
                            OR NOT (department_id <=> VALUES(department_id)), 1, 0),
                        updated_at = IF(
                            NOT (project_name <=> VALUES(project_name))
                            OR NOT (annual_expected_expenditure_cents <=> VALUES(annual_expected_expenditure_cents))
                            OR NOT (quarter_one_total_cents <=> VALUES(quarter_one_total_cents))
                            OR NOT (quarter_two_total_cents <=> 0)
                            OR NOT (quarter_three_total_cents <=> 0)
                            OR NOT (quarter_four_total_cents <=> 0)
                            OR NOT (active <=> TRUE)
                            OR NOT (model_version <=> 'DETAIL')
                            OR NOT (department_id <=> VALUES(department_id)), UTC_TIMESTAMP(6), updated_at),
                        updated_by = IF(
                            NOT (project_name <=> VALUES(project_name))
                            OR NOT (annual_expected_expenditure_cents <=> VALUES(annual_expected_expenditure_cents))
                            OR NOT (quarter_one_total_cents <=> VALUES(quarter_one_total_cents))
                            OR NOT (quarter_two_total_cents <=> 0)
                            OR NOT (quarter_three_total_cents <=> 0)
                            OR NOT (quarter_four_total_cents <=> 0)
                            OR NOT (active <=> TRUE)
                            OR NOT (model_version <=> 'DETAIL')
                            OR NOT (department_id <=> VALUES(department_id)), VALUES(updated_by), updated_by),
                        project_name = VALUES(project_name),
                        annual_expected_expenditure_cents = VALUES(annual_expected_expenditure_cents),
                        quarter_one_total_cents = VALUES(quarter_one_total_cents),
                        quarter_two_total_cents = 0, quarter_three_total_cents = 0, quarter_four_total_cents = 0,
                        active = TRUE, model_version = 'DETAIL', department_id = VALUES(department_id)
                    """, id.toString(), YEAR, name, departmentId.toString(), ACTOR, ACTOR);
        }

        private void ensureAuthoritativePaymentSource() {
            jdbcTemplate.update("""
                    INSERT INTO contract_execution_line (
                        id, contract_id, sort_order, payment_stage_code, payment_status,
                        expected_payment_date, actual_payment_date, payment_amount_cents,
                        tax_included_amount_cents, tax_excluded_amount_cents, input_tax_amount_cents,
                        active, version, payment_clause_text, payable_amount_cents,
                        accrual_status_code, accrual_date, accrual_amount_cents,
                        clause_payment_status, clause_payment_date,
                        created_at, created_by, updated_at, updated_by)
                    VALUES (?, ?, 6000, 'E2E_GOAL_06', 'PAID',
                        '2026-06-15', '2026-06-15', 100000,
                        100000, 100000, 0,
                        TRUE, 0, 'Goal 06 权威付款', 100000,
                        'PAID', '2026-06-15', 100000,
                        'PAID', '2026-06-15',
                        UTC_TIMESTAMP(6), ?, UTC_TIMESTAMP(6), ?)
                    ON DUPLICATE KEY UPDATE
                        version = version + IF(
                            NOT (contract_id <=> VALUES(contract_id))
                            OR NOT (sort_order <=> VALUES(sort_order))
                            OR NOT (payment_stage_code <=> VALUES(payment_stage_code))
                            OR NOT (payment_status <=> 'PAID')
                            OR NOT (expected_payment_date <=> VALUES(expected_payment_date))
                            OR NOT (actual_payment_date <=> VALUES(actual_payment_date))
                            OR NOT (payment_amount_cents <=> 100000)
                            OR NOT (tax_included_amount_cents <=> 100000)
                            OR NOT (tax_excluded_amount_cents <=> 100000)
                            OR NOT (input_tax_amount_cents <=> 0)
                            OR NOT (active <=> TRUE)
                            OR NOT (payment_clause_text <=> VALUES(payment_clause_text))
                            OR NOT (payable_amount_cents <=> 100000)
                            OR NOT (accrual_status_code <=> 'PAID')
                            OR NOT (accrual_date <=> VALUES(accrual_date))
                            OR NOT (accrual_amount_cents <=> 100000)
                            OR NOT (clause_payment_status <=> 'PAID')
                            OR NOT (clause_payment_date <=> VALUES(clause_payment_date)), 1, 0),
                        updated_at = IF(
                            NOT (contract_id <=> VALUES(contract_id))
                            OR NOT (sort_order <=> VALUES(sort_order))
                            OR NOT (payment_stage_code <=> VALUES(payment_stage_code))
                            OR NOT (payment_status <=> 'PAID')
                            OR NOT (expected_payment_date <=> VALUES(expected_payment_date))
                            OR NOT (actual_payment_date <=> VALUES(actual_payment_date))
                            OR NOT (payment_amount_cents <=> 100000)
                            OR NOT (tax_included_amount_cents <=> 100000)
                            OR NOT (tax_excluded_amount_cents <=> 100000)
                            OR NOT (input_tax_amount_cents <=> 0)
                            OR NOT (active <=> TRUE)
                            OR NOT (payment_clause_text <=> VALUES(payment_clause_text))
                            OR NOT (payable_amount_cents <=> 100000)
                            OR NOT (accrual_status_code <=> 'PAID')
                            OR NOT (accrual_date <=> VALUES(accrual_date))
                            OR NOT (accrual_amount_cents <=> 100000)
                            OR NOT (clause_payment_status <=> 'PAID')
                            OR NOT (clause_payment_date <=> VALUES(clause_payment_date)), UTC_TIMESTAMP(6), updated_at),
                        updated_by = IF(
                            NOT (contract_id <=> VALUES(contract_id))
                            OR NOT (sort_order <=> VALUES(sort_order))
                            OR NOT (payment_stage_code <=> VALUES(payment_stage_code))
                            OR NOT (payment_status <=> 'PAID')
                            OR NOT (expected_payment_date <=> VALUES(expected_payment_date))
                            OR NOT (actual_payment_date <=> VALUES(actual_payment_date))
                            OR NOT (payment_amount_cents <=> 100000)
                            OR NOT (tax_included_amount_cents <=> 100000)
                            OR NOT (tax_excluded_amount_cents <=> 100000)
                            OR NOT (input_tax_amount_cents <=> 0)
                            OR NOT (active <=> TRUE)
                            OR NOT (payment_clause_text <=> VALUES(payment_clause_text))
                            OR NOT (payable_amount_cents <=> 100000)
                            OR NOT (accrual_status_code <=> 'PAID')
                            OR NOT (accrual_date <=> VALUES(accrual_date))
                            OR NOT (accrual_amount_cents <=> 100000)
                            OR NOT (clause_payment_status <=> 'PAID')
                            OR NOT (clause_payment_date <=> VALUES(clause_payment_date)), VALUES(updated_by), updated_by),
                        contract_id = VALUES(contract_id), sort_order = VALUES(sort_order),
                        payment_stage_code = VALUES(payment_stage_code), payment_status = 'PAID',
                        expected_payment_date = VALUES(expected_payment_date), actual_payment_date = VALUES(actual_payment_date),
                        payment_amount_cents = 100000, tax_included_amount_cents = 100000,
                        tax_excluded_amount_cents = 100000, input_tax_amount_cents = 0, active = TRUE,
                        payment_clause_text = VALUES(payment_clause_text), payable_amount_cents = 100000,
                        accrual_status_code = 'PAID', accrual_date = VALUES(accrual_date), accrual_amount_cents = 100000,
                        clause_payment_status = 'PAID', clause_payment_date = VALUES(clause_payment_date)
                    """, ALLOCATION_EXECUTION_LINE.toString(), CONTRACT.toString(), ACTOR, ACTOR);
        }

        private void ensureAllocationTarget(UUID id, UUID projectId, String remarks) {
            jdbcTemplate.update("""
                    INSERT INTO budget_contract_detail (
                        id, budget_fiscal_year, budget_project_id, contract_fiscal_year, contract_id,
                        payment_status_code, payment_date, payment_amount_cents, write_off_amount_cents,
                        write_off_date, execution_remarks, active, version,
                        created_at, created_by, updated_at, updated_by)
                    VALUES (?, ?, ?, ?, ?, 'PAID', '2026-06-15', 100000, 0,
                        NULL, ?, TRUE, 0, UTC_TIMESTAMP(6), ?, UTC_TIMESTAMP(6), ?)
                    ON DUPLICATE KEY UPDATE
                        version = version + IF(
                            NOT (budget_project_id <=> VALUES(budget_project_id))
                            OR NOT (contract_fiscal_year <=> VALUES(contract_fiscal_year))
                            OR NOT (contract_id <=> VALUES(contract_id))
                            OR NOT (payment_status_code <=> 'PAID')
                            OR NOT (payment_date <=> VALUES(payment_date))
                            OR NOT (payment_amount_cents <=> 100000)
                            OR NOT (write_off_amount_cents <=> 0)
                            OR write_off_date IS NOT NULL
                            OR NOT (execution_remarks <=> VALUES(execution_remarks))
                            OR NOT (active <=> TRUE), 1, 0),
                        updated_at = IF(
                            NOT (budget_project_id <=> VALUES(budget_project_id))
                            OR NOT (contract_fiscal_year <=> VALUES(contract_fiscal_year))
                            OR NOT (contract_id <=> VALUES(contract_id))
                            OR NOT (payment_status_code <=> 'PAID')
                            OR NOT (payment_date <=> VALUES(payment_date))
                            OR NOT (payment_amount_cents <=> 100000)
                            OR NOT (write_off_amount_cents <=> 0)
                            OR write_off_date IS NOT NULL
                            OR NOT (execution_remarks <=> VALUES(execution_remarks))
                            OR NOT (active <=> TRUE), UTC_TIMESTAMP(6), updated_at),
                        updated_by = IF(
                            NOT (budget_project_id <=> VALUES(budget_project_id))
                            OR NOT (contract_fiscal_year <=> VALUES(contract_fiscal_year))
                            OR NOT (contract_id <=> VALUES(contract_id))
                            OR NOT (payment_status_code <=> 'PAID')
                            OR NOT (payment_date <=> VALUES(payment_date))
                            OR NOT (payment_amount_cents <=> 100000)
                            OR NOT (write_off_amount_cents <=> 0)
                            OR write_off_date IS NOT NULL
                            OR NOT (execution_remarks <=> VALUES(execution_remarks))
                            OR NOT (active <=> TRUE), VALUES(updated_by), updated_by),
                        budget_project_id = VALUES(budget_project_id),
                        contract_fiscal_year = VALUES(contract_fiscal_year), contract_id = VALUES(contract_id),
                        payment_status_code = 'PAID', payment_date = VALUES(payment_date),
                        payment_amount_cents = 100000, write_off_amount_cents = 0, write_off_date = NULL,
                        execution_remarks = VALUES(execution_remarks), active = TRUE
                    """, id.toString(), YEAR, projectId.toString(), YEAR, CONTRACT.toString(),
                    remarks, ACTOR, ACTOR);
        }

        private void ensureIncident(UUID id, String title, UUID departmentId) {
            jdbcTemplate.update("""
                    INSERT INTO business_incident (id, fiscal_year, title, occurred_on, type_code, severity_code, status_code,
                        description, estimated_impact_cents, active, department_id, version, created_at, created_by, updated_at, updated_by)
                    VALUES (?, ?, ?, '2026-01-15', 'OPERATIONAL', 'LOW', 'PENDING', '验收异常说明', 300, TRUE, ?, 0,
                        UTC_TIMESTAMP(6), ?, UTC_TIMESTAMP(6), ?)
                    ON DUPLICATE KEY UPDATE title = VALUES(title), active = TRUE, department_id = VALUES(department_id),
                        updated_at = UTC_TIMESTAMP(6), updated_by = VALUES(updated_by)
                    """, id.toString(), YEAR, title, departmentId.toString(), ACTOR, ACTOR);
        }

        private void ensureMcpAccount(String bearerValue) {
            jdbcTemplate.update("""
                    INSERT INTO api_client (id, client_name, status, created_at, updated_at)
                    VALUES (?, 'e2e-restricted-mcp', 'ACTIVE', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                    ON DUPLICATE KEY UPDATE status = 'ACTIVE', updated_at = UTC_TIMESTAMP(6)
                    """, MCP_CLIENT.toString());
            jdbcTemplate.update("DELETE FROM api_key WHERE client_id = ?", MCP_CLIENT.toString());
            jdbcTemplate.update("DELETE FROM api_client_data_scope WHERE client_id = ?", MCP_CLIENT.toString());
            jdbcTemplate.update("""
                    INSERT INTO api_client_data_scope (id, client_id, scope_type, scope_target_id, created_at)
                    VALUES (?, ?, 'DEPARTMENT', ?, UTC_TIMESTAMP(6))
                    """, fixtureId("mcp-scope").toString(), MCP_CLIENT.toString(), ALLOWED_DEPARTMENT.toString());
            jdbcTemplate.update("""
                    INSERT INTO api_key (id, client_id, prefix, secret_hash, scopes_json, status, expires_at, created_at)
                    VALUES (?, ?, ?, ?, ?, 'ACTIVE', NULL, UTC_TIMESTAMP(6))
                    """, MCP_KEY.toString(), MCP_CLIENT.toString(), bearerValue.substring(0, 16), sha256(bearerValue),
                    "[\"mcp:records:query\",\"incident:read\"]");
        }

        private static UUID fixtureId(String value) {
            return UUID.nameUUIDFromBytes(("smart-business-platform:e2e:" + value).getBytes(StandardCharsets.UTF_8));
        }

        private static String sha256(String value) {
            try {
                return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
            } catch (NoSuchAlgorithmException exception) {
                throw new IllegalStateException("SHA-256 is unavailable", exception);
            }
        }
    }
}
