package com.smartbusiness.platform.budget.infrastructure;

import java.util.List;
import java.util.Map;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.SelectProvider;
import org.apache.ibatis.annotations.Update;

/** MyBatis boundary for budget aggregates and allocation lock/read projections. */
@Mapper
public interface BudgetMapper {

    String PROJECT_COLUMNS = """
            p.id, p.fiscal_year, p.project_name, p.project_content, p.tech_investment_type,
            p.primary_category_code, p.secondary_category_code,
            p.project_start_date, p.expected_acceptance_date, p.annual_expected_expenditure_cents,
            p.quarter_one_total_cents, p.quarter_two_total_cents, p.quarter_three_total_cents, p.quarter_four_total_cents,
            p.total_cents, p.last_year_accrual_cents, p.current_year_accrual_cents, p.current_year_budget_cents,
            p.write_off_amount_cents, p.active, p.department_id, p.business_group_id, p.business_group_name,
            p.owner_id, p.owner_name, p.version,
            p.model_version, p.it_category_code, p.stock_status_code, p.previous_year_executed_cents,
            p.project_amount_cents, p.approval_amount_cents, p.budget_amount_description,
            p.fixed_asset_budget_excluding_tax_cents, p.fixed_asset_budget_description,
            p.fixed_asset_executed_cents, p.remarks, p.legacy_annual_expected_expenditure_cents,
            p.legacy_project_write_off_cents
            """;

    @SelectProvider(type = BudgetSqlProvider.class, method = "selectVisibleProjects")
    List<Map<String, Object>> selectVisibleProjects(BudgetQueryParameters parameters);

    @Select("SELECT " + PROJECT_COLUMNS + " FROM budget_project p WHERE p.id = #{id}")
    Map<String, Object> findProjectById(@Param("id") String id);

    @Select("SELECT " + PROJECT_COLUMNS + " FROM budget_project p WHERE p.id = #{id} FOR UPDATE")
    Map<String, Object> lockProjectById(@Param("id") String id);

    @Select({"<script>",
            "SELECT id, fiscal_year, budget_project_id, month_code, contract_id, planned_amount_cents, active, version",
            "FROM budget_monthly_detail WHERE budget_project_id IN",
            "<foreach collection='projectIds' item='id' open='(' separator=',' close=')'>#{id}</foreach>",
            "ORDER BY budget_project_id, month_code, id",
            "</script>"})
    List<Map<String, Object>> selectMonthlyDetailsByProjectIds(@Param("projectIds") List<String> projectIds);

    @Select("""
            SELECT id, fiscal_year, budget_project_id, month_code, contract_id, planned_amount_cents, active, version
            FROM budget_monthly_detail
            WHERE budget_project_id = #{projectId}
            ORDER BY id
            FOR UPDATE
            """)
    List<Map<String, Object>> lockMonthlyDetailsByProjectId(@Param("projectId") String projectId);

    @Select({"<script>",
            "SELECT id, budget_fiscal_year, budget_project_id, contract_fiscal_year, contract_id,",
            "payment_status_code, payment_date, payment_amount_cents, tax_amount_cents, write_off_amount_cents,",
            "write_off_date, execution_remarks, active, version",
            "FROM budget_contract_detail WHERE budget_project_id IN",
            "<foreach collection='projectIds' item='id' open='(' separator=',' close=')'>#{id}</foreach>",
            "ORDER BY budget_project_id, created_at, id",
            "</script>"})
    List<Map<String, Object>> selectContractDetailsByProjectIds(@Param("projectIds") List<String> projectIds);

    @Select({"<script>",
            "SELECT id, budget_project_id, contract_fiscal_year, contract_id, active",
            "FROM budget_contract_detail WHERE id IN",
            "<foreach collection='detailIds' item='id' open='(' separator=',' close=')'>#{id}</foreach>",
            "ORDER BY id",
            "</script>"})
    List<Map<String, Object>> selectContractDetailIdentitiesByIds(@Param("detailIds") List<String> detailIds);

    @Select("""
            SELECT id, budget_fiscal_year, budget_project_id, contract_fiscal_year, contract_id,
                   payment_status_code, payment_date, payment_amount_cents, write_off_amount_cents,
                   write_off_date, execution_remarks, active, version
            FROM budget_contract_detail
            WHERE budget_project_id = #{projectId}
            ORDER BY id
            FOR UPDATE
            """)
    List<Map<String, Object>> lockContractDetailsByProjectId(@Param("projectId") String projectId);

    @Select("""
            SELECT d.id, d.fiscal_year, d.budget_project_id, d.contract_id, d.active AS detail_active,
                   p.active AS project_active, p.department_id, p.business_group_id, p.owner_id
            FROM budget_monthly_detail d
            JOIN budget_project p ON p.id = d.budget_project_id AND p.fiscal_year = d.fiscal_year
            WHERE d.id = #{monthlyDetailId} AND d.fiscal_year = #{year}
            FOR UPDATE
            """)
    Map<String, Object> lockMonthlyDetailWithProject(@Param("year") int year, @Param("monthlyDetailId") String monthlyDetailId);

    @Select("""
            SELECT d.id, d.fiscal_year, d.budget_project_id, d.contract_id, d.active AS detail_active,
                   p.active AS project_active, p.department_id, p.business_group_id, p.owner_id
            FROM budget_monthly_detail d
            JOIN budget_project p ON p.id = d.budget_project_id AND p.fiscal_year = d.fiscal_year
            WHERE d.id = #{monthlyDetailId} AND d.fiscal_year = #{year}
            """)
    Map<String, Object> findMonthlyDetailWithProject(
            @Param("year") int year,
            @Param("monthlyDetailId") String monthlyDetailId);

    @Select("""
            SELECT d.id, d.budget_fiscal_year, d.budget_project_id, d.contract_fiscal_year, d.contract_id,
                   d.payment_status_code, d.active AS detail_active,
                   p.model_version, p.active AS project_active,
                   p.department_id, p.business_group_id, p.owner_id
            FROM budget_contract_detail d
            JOIN budget_project p
              ON p.id = d.budget_project_id AND p.fiscal_year = d.budget_fiscal_year
            WHERE d.id = #{detailId} AND d.budget_fiscal_year = #{year}
            FOR UPDATE
            """)
    Map<String, Object> lockContractDetailWithProject(
            @Param("year") int year,
            @Param("detailId") String detailId);

    @Select("""
            SELECT d.id, d.budget_fiscal_year, d.budget_project_id, d.contract_fiscal_year, d.contract_id,
                   d.payment_status_code, d.active AS detail_active,
                   p.model_version, p.active AS project_active,
                   p.department_id, p.business_group_id, p.owner_id
            FROM budget_contract_detail d
            JOIN budget_project p
              ON p.id = d.budget_project_id AND p.fiscal_year = d.budget_fiscal_year
            WHERE d.id = #{detailId} AND d.budget_fiscal_year = #{year}
            """)
    Map<String, Object> findContractDetailWithProject(
            @Param("year") int year,
            @Param("detailId") String detailId);

    @Select({"<script>",
            "SELECT COALESCE(monthly.budget_project_id, detail.budget_project_id) AS budget_project_id,",
            "COALESCE(SUM(a.allocation_amount_cents), 0) AS allocated_payment_cents",
            "FROM contract_payment_allocation a",
            "LEFT JOIN budget_monthly_detail monthly",
            "ON a.target_model = 'LEGACY_MONTHLY' AND monthly.id = a.budget_monthly_detail_id",
            "AND monthly.fiscal_year = a.fiscal_year",
            "LEFT JOIN budget_contract_detail detail",
            "ON a.target_model = 'CONTRACT_DETAIL' AND detail.id = a.budget_contract_detail_id",
            "AND detail.budget_fiscal_year = a.fiscal_year",
            "WHERE a.fiscal_year = #{year} AND a.active = TRUE",
            "AND COALESCE(monthly.budget_project_id, detail.budget_project_id) IN",
            "<foreach collection='projectIds' item='id' open='(' separator=',' close=')'>#{id}</foreach>",
            "GROUP BY COALESCE(monthly.budget_project_id, detail.budget_project_id)",
            "</script>"})
    List<Map<String, Object>> selectPaymentSummaries(@Param("year") int year, @Param("projectIds") List<String> projectIds);

    @Select("""
            SELECT id, fiscal_year, target_model, budget_monthly_detail_id, budget_contract_detail_id,
                   legacy_monthly_detail_id, execution_line_id, allocation_amount_cents, active, version
            FROM contract_payment_allocation
            WHERE execution_line_id = #{executionLineId}
            ORDER BY id
            FOR UPDATE
            """)
    List<Map<String, Object>> lockAllocationsByExecutionLineId(@Param("executionLineId") String executionLineId);

    @Select("""
            SELECT id, execution_line_id, allocation_amount_cents, version
            FROM contract_payment_allocation
            WHERE fiscal_year = #{year} AND target_model = 'CONTRACT_DETAIL'
              AND budget_contract_detail_id = #{detailId} AND active = TRUE
            ORDER BY id
            FOR UPDATE
            """)
    List<Map<String, Object>> lockActiveAllocationsByContractDetail(
            @Param("year") int year,
            @Param("detailId") String detailId);

    @Select("""
            SELECT a.id, a.fiscal_year, a.target_model, a.budget_monthly_detail_id,
                   a.budget_contract_detail_id, a.legacy_monthly_detail_id, a.execution_line_id,
                   a.allocation_amount_cents, a.active, a.version,
                   COALESCE(monthly.fiscal_year, detail.budget_fiscal_year) AS budget_fiscal_year,
                   project.id AS target_project_id, project.project_name AS target_project_name,
                   project.department_id, project.business_group_id, project.owner_id,
                   COALESCE(monthly.contract_id, detail.contract_id) AS target_contract_id,
                   target_contract.contract_number_raw AS target_contract_number,
                   target_contract.name AS target_contract_name
            FROM contract_payment_allocation a
            LEFT JOIN budget_monthly_detail monthly
              ON a.target_model = 'LEGACY_MONTHLY' AND monthly.id = a.budget_monthly_detail_id
             AND monthly.fiscal_year = a.fiscal_year
            LEFT JOIN budget_contract_detail detail
              ON a.target_model = 'CONTRACT_DETAIL' AND detail.id = a.budget_contract_detail_id
             AND detail.budget_fiscal_year = a.fiscal_year
            JOIN budget_project project
              ON project.id = COALESCE(monthly.budget_project_id, detail.budget_project_id)
             AND project.fiscal_year = COALESCE(monthly.fiscal_year, detail.budget_fiscal_year)
            JOIN contract target_contract
              ON target_contract.id = COALESCE(monthly.contract_id, detail.contract_id)
             AND target_contract.fiscal_year = COALESCE(monthly.fiscal_year, detail.contract_fiscal_year)
            WHERE a.execution_line_id = #{executionLineId}
            ORDER BY a.created_at, a.id
            """)
    List<Map<String, Object>> selectAllocationViewsByExecutionLineId(
            @Param("executionLineId") String executionLineId);

    @SelectProvider(type = PaymentAllocationSqlProvider.class, method = "selectVisibleTargets")
    List<Map<String, Object>> selectVisibleAllocationTargets(PaymentAllocationTargetQueryParameters parameters);

    @Select("""
            SELECT d.id, d.budget_fiscal_year, d.budget_project_id, d.contract_fiscal_year,
                   d.contract_id, d.payment_status_code, d.payment_date, d.payment_amount_cents,
                   d.active AS detail_active, d.version,
                   p.project_name, p.active AS project_active, p.model_version,
                   p.department_id AS project_department_id,
                   p.business_group_id AS project_business_group_id,
                   p.owner_id AS project_owner_id,
                   c.contract_number_raw, c.name AS contract_name, c.active AS contract_active,
                   c.department_id AS contract_department_id,
                   c.business_group_id AS contract_business_group_id,
                   c.owner_id AS contract_owner_id
            FROM budget_contract_detail d
            JOIN budget_project p
              ON p.id = d.budget_project_id AND p.fiscal_year = d.budget_fiscal_year
            JOIN contract c
              ON c.id = d.contract_id AND c.fiscal_year = d.contract_fiscal_year
            WHERE d.budget_fiscal_year = #{year} AND d.id = #{detailId}
            """)
    Map<String, Object> findAllocationTargetView(
            @Param("year") int year,
            @Param("detailId") String detailId);

    @Select("""
            SELECT a.id, a.version, a.execution_line_id, a.allocation_amount_cents, a.active,
                   source_line.actual_payment_date, source_line.payment_amount_cents AS source_payment_amount_cents,
                   source_contract.id AS source_contract_id,
                   source_contract.fiscal_year AS source_contract_fiscal_year,
                   source_contract.contract_number_raw AS source_contract_number,
                   source_contract.name AS source_contract_name,
                   source_contract.department_id AS source_department_id,
                   source_contract.business_group_id AS source_business_group_id,
                   source_contract.owner_id AS source_owner_id,
                   (SELECT COALESCE(SUM(allocation_total.allocation_amount_cents), 0)
                      FROM contract_payment_allocation allocation_total
                     WHERE allocation_total.execution_line_id = a.execution_line_id
                       AND allocation_total.active = TRUE) AS source_allocated_amount_cents
            FROM contract_payment_allocation a
            JOIN contract_execution_line source_line ON source_line.id = a.execution_line_id
            JOIN contract source_contract ON source_contract.id = source_line.contract_id
            WHERE a.fiscal_year = #{year} AND a.target_model = 'CONTRACT_DETAIL'
              AND a.budget_contract_detail_id = #{detailId}
            ORDER BY a.created_at, a.id
            """)
    List<Map<String, Object>> selectAllocationViewsByContractDetail(
            @Param("year") int year,
            @Param("detailId") String detailId);

    @Select("""
            SELECT id, fiscal_year, target_model, budget_monthly_detail_id, budget_contract_detail_id,
                   legacy_monthly_detail_id, execution_line_id, allocation_amount_cents, active, version
            FROM contract_payment_allocation
            WHERE id = #{id}
            FOR UPDATE
            """)
    Map<String, Object> lockAllocationById(@Param("id") String id);

    @Select("""
            SELECT p.id, p.project_name
            FROM budget_project p
            WHERE p.fiscal_year = #{year}
              AND (CAST(p.quarter_one_total_cents AS DECIMAL(65, 0))
                 + CAST(p.quarter_two_total_cents AS DECIMAL(65, 0))
                 + CAST(p.quarter_three_total_cents AS DECIMAL(65, 0))
                 + CAST(p.quarter_four_total_cents AS DECIMAL(65, 0)))
                 <> CAST(p.annual_expected_expenditure_cents AS DECIMAL(65, 0))
            ORDER BY p.project_name, p.id
            """)
    List<Map<String, Object>> selectQuarterMismatches(@Param("year") int year);

    @Insert("""
            INSERT INTO budget_project (
                id, fiscal_year, project_name, primary_category_code, secondary_category_code,
                project_start_date, expected_acceptance_date, annual_expected_expenditure_cents,
                quarter_one_total_cents, quarter_two_total_cents, quarter_three_total_cents, quarter_four_total_cents,
                total_cents, last_year_accrual_cents, current_year_accrual_cents, current_year_budget_cents,
                write_off_amount_cents, active, department_id, business_group_id, owner_id, version,
                created_at, created_by, updated_at, updated_by
            ) VALUES (
                #{id}, #{year}, #{projectName}, #{primaryCategoryCode}, #{secondaryCategoryCode},
                #{projectStartDate}, #{expectedAcceptanceDate}, #{annualExpectedExpenditureCents},
                #{quarterOneTotalCents}, #{quarterTwoTotalCents}, #{quarterThreeTotalCents}, #{quarterFourTotalCents},
                #{totalCents}, #{lastYearAccrualCents}, #{currentYearAccrualCents}, #{currentYearBudgetCents},
                #{writeOffAmountCents}, #{active}, #{departmentId}, #{businessGroupId}, #{ownerId}, 0,
                UTC_TIMESTAMP(6), #{actorId}, UTC_TIMESTAMP(6), #{actorId}
            )
            """)
    int insertProject(Map<String, Object> values);

    @Insert("""
            INSERT INTO budget_project (
                id, fiscal_year, model_version, project_name, project_content, tech_investment_type,
                primary_category_code, secondary_category_code,
                it_category_code, stock_status_code,
                previous_year_executed_cents, project_amount_cents, approval_amount_cents,
                annual_expected_expenditure_cents, quarter_one_total_cents, quarter_two_total_cents,
                quarter_three_total_cents, quarter_four_total_cents, budget_amount_description,
                fixed_asset_budget_excluding_tax_cents, fixed_asset_budget_description, fixed_asset_executed_cents,
                remarks, active, department_id, business_group_id, business_group_name, owner_id, owner_name, version,
                created_at, created_by, updated_at, updated_by)
            VALUES (
                #{id}, #{year}, #{modelVersion}, #{projectName}, #{projectContent}, #{techInvestmentType},
                #{primaryCategoryCode}, #{secondaryCategoryCode},
                #{itCategoryCode}, #{stockStatusCode},
                #{previousYearExecutedCents}, #{projectAmountCents}, #{approvalAmountCents},
                #{annualExpectedExpenditureCents}, #{quarterOneTotalCents}, #{quarterTwoTotalCents},
                #{quarterThreeTotalCents}, #{quarterFourTotalCents}, #{budgetAmountDescription},
                #{fixedAssetBudgetExcludingTaxCents}, #{fixedAssetBudgetDescription}, #{fixedAssetExecutedCents},
                #{remarks}, #{active}, #{departmentId}, #{businessGroupId}, #{businessGroupName},
                #{ownerId}, #{ownerName}, 0,
                UTC_TIMESTAMP(6), #{actorId}, UTC_TIMESTAMP(6), #{actorId})
            """)
    int insertDetailProject(Map<String, Object> values);

    @Update("""
            UPDATE budget_project SET
                model_version = #{modelVersion}, project_name = #{projectName},
                project_content = #{projectContent}, tech_investment_type = #{techInvestmentType},
                primary_category_code = #{primaryCategoryCode}, secondary_category_code = #{secondaryCategoryCode},
                it_category_code = #{itCategoryCode}, stock_status_code = #{stockStatusCode},
                previous_year_executed_cents = #{previousYearExecutedCents},
                project_amount_cents = #{projectAmountCents}, approval_amount_cents = #{approvalAmountCents},
                annual_expected_expenditure_cents = #{annualExpectedExpenditureCents},
                quarter_one_total_cents = #{quarterOneTotalCents}, quarter_two_total_cents = #{quarterTwoTotalCents},
                quarter_three_total_cents = #{quarterThreeTotalCents}, quarter_four_total_cents = #{quarterFourTotalCents},
                budget_amount_description = #{budgetAmountDescription},
                fixed_asset_budget_excluding_tax_cents = #{fixedAssetBudgetExcludingTaxCents},
                fixed_asset_budget_description = #{fixedAssetBudgetDescription},
                fixed_asset_executed_cents = #{fixedAssetExecutedCents}, remarks = #{remarks},
                legacy_annual_expected_expenditure_cents = #{legacyAnnualExpectedExpenditureCents},
                legacy_project_write_off_cents = #{legacyProjectWriteOffCents},
                active = #{active}, department_id = #{departmentId}, business_group_id = #{businessGroupId},
                business_group_name = #{businessGroupName}, owner_id = #{ownerId}, owner_name = #{ownerName},
                version = version + 1,
                updated_at = UTC_TIMESTAMP(6), updated_by = #{actorId}
            WHERE id = #{id} AND fiscal_year = #{year} AND version = #{expectedVersion}
            """)
    int updateDetailProject(Map<String, Object> values);

    @Update("""
            UPDATE budget_project SET
                project_name = #{projectName}, primary_category_code = #{primaryCategoryCode},
                secondary_category_code = #{secondaryCategoryCode}, it_category_code = #{itCategoryCode},
                stock_status_code = #{stockStatusCode}, project_start_date = #{projectStartDate},
                expected_acceptance_date = #{expectedAcceptanceDate},
                previous_year_executed_cents = #{previousYearExecutedCents},
                project_amount_cents = #{projectAmountCents}, approval_amount_cents = #{approvalAmountCents},
                quarter_one_total_cents = COALESCE(#{quarterOneTotalCents}, quarter_one_total_cents),
                quarter_two_total_cents = COALESCE(#{quarterTwoTotalCents}, quarter_two_total_cents),
                quarter_three_total_cents = COALESCE(#{quarterThreeTotalCents}, quarter_three_total_cents),
                quarter_four_total_cents = COALESCE(#{quarterFourTotalCents}, quarter_four_total_cents),
                budget_amount_description = #{budgetAmountDescription},
                fixed_asset_budget_excluding_tax_cents = #{fixedAssetBudgetExcludingTaxCents},
                fixed_asset_budget_description = #{fixedAssetBudgetDescription},
                fixed_asset_executed_cents = #{fixedAssetExecutedCents}, remarks = #{remarks},
                active = #{active}, department_id = #{departmentId}, business_group_id = #{businessGroupId},
                business_group_name = #{businessGroupName}, owner_id = #{ownerId}, owner_name = #{ownerName},
                version = version + 1,
                updated_at = UTC_TIMESTAMP(6), updated_by = #{actorId}
            WHERE id = #{id} AND fiscal_year = #{year} AND model_version = 'LEGACY'
              AND version = #{expectedVersion}
            """)
    int updateLegacyProjectFields(Map<String, Object> values);

    @Update("""
            UPDATE budget_project SET
                project_name = #{projectName}, primary_category_code = #{primaryCategoryCode},
                secondary_category_code = #{secondaryCategoryCode}, project_start_date = #{projectStartDate},
                expected_acceptance_date = #{expectedAcceptanceDate}, annual_expected_expenditure_cents = #{annualExpectedExpenditureCents},
                quarter_one_total_cents = #{quarterOneTotalCents}, quarter_two_total_cents = #{quarterTwoTotalCents},
                quarter_three_total_cents = #{quarterThreeTotalCents}, quarter_four_total_cents = #{quarterFourTotalCents},
                total_cents = #{totalCents}, last_year_accrual_cents = #{lastYearAccrualCents},
                current_year_accrual_cents = #{currentYearAccrualCents}, current_year_budget_cents = #{currentYearBudgetCents},
                write_off_amount_cents = #{writeOffAmountCents},
                legacy_annual_expected_expenditure_cents = #{annualExpectedExpenditureCents},
                legacy_project_write_off_cents = #{writeOffAmountCents},
                active = #{active}, department_id = #{departmentId},
                business_group_id = #{businessGroupId}, owner_id = #{ownerId}, version = version + 1,
                updated_at = UTC_TIMESTAMP(6), updated_by = #{actorId}
            WHERE id = #{id} AND fiscal_year = #{year} AND version = #{expectedVersion}
            """)
    int updateProject(Map<String, Object> values);

    @Insert("""
            INSERT INTO budget_monthly_detail (
                id, fiscal_year, budget_project_id, month_code, contract_id, planned_amount_cents, active, version,
                created_at, created_by, updated_at, updated_by
            ) VALUES (
                #{id}, #{year}, #{projectId}, #{monthCode}, #{contractId}, #{plannedAmountCents}, #{active}, 0,
                UTC_TIMESTAMP(6), #{actorId}, UTC_TIMESTAMP(6), #{actorId}
            )
            """)
    int insertMonthlyDetail(Map<String, Object> values);

    @Insert("""
            INSERT INTO budget_contract_detail (
                id, budget_fiscal_year, budget_project_id, contract_fiscal_year, contract_id,
                payment_status_code, payment_date, payment_amount_cents, tax_amount_cents, write_off_amount_cents,
                write_off_date, execution_remarks, active, version,
                created_at, created_by, updated_at, updated_by)
            VALUES (
                #{id}, #{year}, #{projectId}, #{contractFiscalYear}, #{contractId},
                #{paymentStatusCode}, #{paymentDate}, #{paymentAmountCents}, #{taxAmountCents}, #{writeOffAmountCents},
                #{writeOffDate}, #{executionRemarks}, #{active}, 0,
                UTC_TIMESTAMP(6), #{actorId}, UTC_TIMESTAMP(6), #{actorId})
            """)
    int insertContractDetail(Map<String, Object> values);

    @Update("""
            UPDATE budget_contract_detail SET
                contract_fiscal_year = #{contractFiscalYear}, contract_id = #{contractId},
                payment_status_code = #{paymentStatusCode}, payment_date = #{paymentDate},
                payment_amount_cents = #{paymentAmountCents}, tax_amount_cents = #{taxAmountCents}, write_off_amount_cents = #{writeOffAmountCents},
                write_off_date = #{writeOffDate}, execution_remarks = #{executionRemarks}, active = #{active},
                version = version + 1, updated_at = UTC_TIMESTAMP(6), updated_by = #{actorId}
            WHERE id = #{id} AND budget_fiscal_year = #{year} AND budget_project_id = #{projectId}
              AND version = #{expectedVersion}
            """)
    int updateContractDetail(Map<String, Object> values);

    @Update("""
            UPDATE budget_contract_detail SET
                active = FALSE, version = version + 1,
                updated_at = UTC_TIMESTAMP(6), updated_by = #{actorId}
            WHERE id = #{id} AND budget_fiscal_year = #{year} AND budget_project_id = #{projectId}
              AND version = #{expectedVersion} AND active = TRUE
            """)
    int retireContractDetail(Map<String, Object> values);

    @Update("""
            UPDATE budget_monthly_detail SET
                month_code = #{monthCode}, contract_id = #{contractId}, planned_amount_cents = #{plannedAmountCents},
                active = #{active}, version = version + 1, updated_at = UTC_TIMESTAMP(6), updated_by = #{actorId}
            WHERE id = #{id} AND fiscal_year = #{year} AND budget_project_id = #{projectId} AND version = #{expectedVersion}
            """)
    int updateMonthlyDetail(Map<String, Object> values);

    @Insert("""
            INSERT INTO contract_payment_allocation (
                id, fiscal_year, target_model, budget_monthly_detail_id, budget_contract_detail_id,
                legacy_monthly_detail_id, execution_line_id, allocation_amount_cents, active, version,
                created_at, created_by, updated_at, updated_by
            ) VALUES (
                #{id}, #{year}, #{targetModel}, #{monthlyDetailId}, #{budgetContractDetailId},
                #{legacyMonthlyDetailId}, #{executionLineId}, #{allocationAmountCents}, #{active}, 0,
                UTC_TIMESTAMP(6), #{actorId}, UTC_TIMESTAMP(6), #{actorId}
            )
            """)
    int insertAllocation(Map<String, Object> values);

    @Update("""
            UPDATE contract_payment_allocation SET
                allocation_amount_cents = #{allocationAmountCents}, active = #{active}, version = version + 1,
                updated_at = UTC_TIMESTAMP(6), updated_by = #{actorId}
            WHERE id = #{id} AND fiscal_year = #{year} AND target_model = #{targetModel}
              AND execution_line_id = #{executionLineId} AND version = #{expectedVersion}
              AND ((#{targetModel} = 'LEGACY_MONTHLY' AND budget_monthly_detail_id = #{monthlyDetailId})
                OR (#{targetModel} = 'CONTRACT_DETAIL' AND budget_contract_detail_id = #{budgetContractDetailId}))
            """)
    int updateAllocation(Map<String, Object> values);
}
