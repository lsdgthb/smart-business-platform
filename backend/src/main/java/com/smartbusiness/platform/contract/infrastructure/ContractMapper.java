package com.smartbusiness.platform.contract.infrastructure;

import java.util.List;
import java.util.Map;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.SelectProvider;
import org.apache.ibatis.annotations.Update;

/** MyBatis boundary for contract tables. Every dynamic fragment is selected by ContractSqlProvider enums. */
@Mapper
public interface ContractMapper {

    String CONTRACT_COLUMNS = """
            c.id, c.fiscal_year, c.contract_number_raw, c.contract_number_normalized, c.name, c.active,
            c.counterparty, c.signed_date, c.effective_start_date, c.expiration_date,
            c.total_amount_cents, c.payable_amount_cents, c.archive_status_code, c.contract_status_code,
            c.auto_renew_code, c.exposure_code, c.accrual_status_code, c.last_year_accrual_cents,
            c.current_year_accrual_cents, c.current_year_budget_cents, c.write_off_amount_cents,
            c.procurement_major_code, c.procurement_minor_code, c.procurement_five_code,
            c.tb1_code, c.tb2_code, c.tb3_code, c.department_id, c.business_group_id, c.owner_id, c.version,
            c.group_serial, c.vendor_group_name, c.project_owner_name, c.handler_name, c.signatory_name,
            c.original_copy_count, c.exposure_amount_cents, c.executed_exposure_amount_cents,
            c.request_department_id, c.cost_department_id, c.remarks
            """;
    String CLAUSE_COLUMNS = """
            id, contract_id, sort_order, payment_stage_code, payment_status, expected_payment_date, actual_payment_date,
            payment_amount_cents, tax_included_amount_cents, tax_excluded_amount_cents, input_tax_amount_cents, active, version,
            payment_clause_text, payable_amount_cents, accrual_status_code, accrual_date, accrual_amount_cents,
            clause_payment_status, clause_payment_date
            """;

    @SelectProvider(type = ContractSqlProvider.class, method = "selectContracts")
    List<Map<String, Object>> selectContracts(ContractQueryParameters parameters);

    @SelectProvider(type = ContractSqlProvider.class, method = "selectFilterValues")
    List<String> selectFilterValues(ContractFilterValuesParameters parameters);

    @SelectProvider(type = ContractSqlProvider.class, method = "selectVisibleBudgetContractDisplays")
    List<Map<String, Object>> selectVisibleBudgetContractDisplays(ContractDisplayQueryParameters parameters);

    @Select("SELECT " + CONTRACT_COLUMNS + " FROM contract c WHERE c.id = #{id}")
    Map<String, Object> findContractById(@Param("id") String id);

    @Select("SELECT " + CONTRACT_COLUMNS + " FROM contract c WHERE c.id = #{id} FOR UPDATE")
    Map<String, Object> lockContractById(@Param("id") String id);

    @Select("SELECT id FROM contract WHERE fiscal_year = #{year} AND id = #{contractId} FOR UPDATE")
    String lockContractReference(@Param("year") int year, @Param("contractId") String contractId);

    @Select("SELECT " + CONTRACT_COLUMNS + " FROM contract c WHERE c.contract_number_normalized = #{normalized}")
    Map<String, Object> findContractByNormalizedNumber(@Param("normalized") String normalized);

    @Select("SELECT id FROM contract_group_serial_guard WHERE id = 1 FOR UPDATE")
    int lockGroupSerialAllocation();

    @Select("SELECT group_serial FROM contract ORDER BY group_serial DESC LIMIT 1 FOR SHARE")
    Long currentMaximumGroupSerial();

    @Select("SELECT " + CONTRACT_COLUMNS + " FROM contract c "
            + "WHERE c.fiscal_year = #{year} AND c.id = #{contractId} AND c.active = TRUE "
            + "AND (c.contract_status_code IS NULL OR c.contract_status_code <> 'PENDING') FOR SHARE")
    Map<String, Object> lockActiveContractForBudget(@Param("year") int year, @Param("contractId") String contractId);

    @Select("""
            SELECT c.id FROM contract c
            WHERE c.fiscal_year = #{year}
              AND c.id = (SELECT l.contract_id FROM contract_execution_line l WHERE l.id = #{executionLineId})
            FOR UPDATE
            """)
    String lockContractForAllocation(@Param("year") int year, @Param("executionLineId") String executionLineId);

    @Select("""
            SELECT l.id, l.contract_id, c.fiscal_year, l.actual_payment_date, l.payment_amount_cents, l.version,
                   c.department_id, c.business_group_id, c.owner_id
            FROM contract_execution_line l
            JOIN contract c ON c.id = l.contract_id
            WHERE c.fiscal_year = #{year} AND c.active = TRUE AND l.id = #{executionLineId}
              AND (c.contract_status_code IS NULL OR c.contract_status_code <> 'PENDING')
              AND l.payment_status = 'PAID' AND l.active = TRUE
            FOR UPDATE
            """)
    Map<String, Object> lockPaidExecutionLineForAllocation(@Param("year") int year, @Param("executionLineId") String executionLineId);

    @Select("""
            SELECT l.id, l.contract_id, c.fiscal_year, c.contract_number_raw, c.name AS contract_name,
                   l.actual_payment_date, l.payment_amount_cents, l.version,
                   c.department_id, c.business_group_id, c.owner_id
            FROM contract_execution_line l
            JOIN contract c ON c.id = l.contract_id
            WHERE c.fiscal_year = #{year} AND c.active = TRUE AND l.id = #{executionLineId}
              AND (c.contract_status_code IS NULL OR c.contract_status_code <> 'PENDING')
              AND l.payment_status = 'PAID' AND l.active = TRUE
            """)
    Map<String, Object> findPaidExecutionLineForAllocation(
            @Param("year") int year,
            @Param("executionLineId") String executionLineId);

    @Select({"<script>",
            "SELECT l.id, l.contract_id, c.fiscal_year, c.contract_number_raw, c.name AS contract_name,",
            "l.actual_payment_date, l.payment_amount_cents, l.version,",
            "COALESCE(SUM(CASE WHEN a.active = TRUE THEN a.allocation_amount_cents ELSE 0 END), 0) AS allocated_amount_cents,",
            "c.department_id, c.business_group_id, c.owner_id",
            "FROM contract_execution_line l",
            "JOIN contract c ON c.id = l.contract_id",
            "LEFT JOIN contract_payment_allocation a ON a.execution_line_id = l.id",
            "WHERE c.fiscal_year = #{year} AND c.id = #{contractId} AND c.active = TRUE",
            "AND (c.contract_status_code IS NULL OR c.contract_status_code &lt;&gt; 'PENDING')",
            "AND l.payment_status = 'PAID' AND l.active = TRUE",
            "<if test='cursorPaymentDate != null and cursorExecutionLineId != null'>",
            "AND (l.actual_payment_date &gt; #{cursorPaymentDate}",
            "OR (l.actual_payment_date = #{cursorPaymentDate} AND l.id &gt; #{cursorExecutionLineId}))",
            "</if>",
            "GROUP BY l.id, l.contract_id, c.fiscal_year, c.contract_number_raw, c.name,",
            "l.actual_payment_date, l.payment_amount_cents, l.version,",
            "c.department_id, c.business_group_id, c.owner_id",
            "ORDER BY l.actual_payment_date, l.id LIMIT #{limit}",
            "</script>"})
    List<Map<String, Object>> findPaidExecutionLineOptions(
            @Param("year") int year,
            @Param("contractId") String contractId,
            @Param("cursorPaymentDate") java.time.LocalDate cursorPaymentDate,
            @Param("cursorExecutionLineId") String cursorExecutionLineId,
            @Param("limit") int limit);

    @Select({"<script>",
            "SELECT " + CLAUSE_COLUMNS,
            "FROM contract_execution_line WHERE active = TRUE AND contract_id IN",
            "<foreach collection='contractIds' item='id' open='(' separator=',' close=')'>#{id}</foreach>",
            "ORDER BY contract_id, sort_order, id",
            "</script>"})
    List<Map<String, Object>> selectExecutionLinesByContractIds(@Param("contractIds") List<String> contractIds);

    @Select("SELECT " + CLAUSE_COLUMNS + """
            FROM contract_execution_line
            WHERE contract_id = #{contractId}
            ORDER BY sort_order, id
            FOR UPDATE
            """)
    List<Map<String, Object>> lockExecutionLinesByContractId(@Param("contractId") String contractId);

    @Update("""
            UPDATE contract SET vendor_group_name = #{vendorGroupName}, project_owner_name = #{projectOwnerName},
                handler_name = #{handlerName}, signatory_name = #{signatoryName}, original_copy_count = #{originalCopyCount},
                exposure_amount_cents = #{exposureAmountCents}, executed_exposure_amount_cents = #{executedExposureAmountCents},
                request_department_id = #{requestDepartmentId}, cost_department_id = #{costDepartmentId}, remarks = #{remarks}
            WHERE id = #{id}
            """)
    void updateContractDetails(Map<String, Object> values);

    @Update("""
            UPDATE contract_execution_line SET payment_clause_text = #{clauseText}, payable_amount_cents = #{clausePayableAmountCents},
                accrual_status_code = #{clauseAccrualStatus}, accrual_date = #{clauseAccrualDate},
                accrual_amount_cents = #{clauseAccrualAmountCents}, clause_payment_status = #{clausePaymentStatus},
                clause_payment_date = #{clausePaymentDate}
            WHERE id = #{id} AND contract_id = #{contractId}
            """)
    void updateClauseTerms(Map<String, Object> values);

    @Insert("""
            INSERT INTO contract (
                id, group_serial, fiscal_year, contract_number_raw, contract_number_normalized, name, active, counterparty,
                signed_date, effective_start_date, expiration_date, total_amount_cents, payable_amount_cents,
                archive_status_code, contract_status_code, auto_renew_code, exposure_code, accrual_status_code,
                last_year_accrual_cents, current_year_accrual_cents, current_year_budget_cents, write_off_amount_cents,
                procurement_major_code, procurement_minor_code, procurement_five_code, tb1_code, tb2_code, tb3_code,
                department_id, business_group_id, owner_id, version, created_at, created_by, updated_at, updated_by
            ) VALUES (
                #{id}, #{groupSerial}, #{year}, #{contractNumberRaw}, #{contractNumberNormalized}, #{name}, #{active}, #{counterparty},
                #{signedDate}, #{effectiveStartDate}, #{expirationDate}, #{totalAmountCents}, #{payableAmountCents},
                #{archiveStatusCode}, #{contractStatusCode}, #{autoRenewCode}, #{exposureCode}, #{accrualStatusCode},
                #{lastYearAccrualCents}, #{currentYearAccrualCents}, #{currentYearBudgetCents}, #{writeOffAmountCents},
                #{procurementMajorCode}, #{procurementMinorCode}, #{procurementFiveCode}, #{tb1Code}, #{tb2Code}, #{tb3Code},
                #{departmentId}, #{businessGroupId}, #{ownerId}, 0, UTC_TIMESTAMP(6), #{actorId}, UTC_TIMESTAMP(6), #{actorId}
            )
            """)
    int insertContract(Map<String, Object> values);

    @Update("""
            UPDATE contract SET
                name = #{name}, active = #{active}, counterparty = #{counterparty}, signed_date = #{signedDate},
                effective_start_date = #{effectiveStartDate}, expiration_date = #{expirationDate},
                total_amount_cents = #{totalAmountCents}, payable_amount_cents = #{payableAmountCents},
                archive_status_code = #{archiveStatusCode}, contract_status_code = #{contractStatusCode},
                auto_renew_code = #{autoRenewCode}, exposure_code = #{exposureCode}, accrual_status_code = #{accrualStatusCode},
                last_year_accrual_cents = #{lastYearAccrualCents}, current_year_accrual_cents = #{currentYearAccrualCents},
                current_year_budget_cents = #{currentYearBudgetCents}, write_off_amount_cents = #{writeOffAmountCents},
                procurement_major_code = #{procurementMajorCode}, procurement_minor_code = #{procurementMinorCode},
                procurement_five_code = #{procurementFiveCode}, tb1_code = #{tb1Code}, tb2_code = #{tb2Code}, tb3_code = #{tb3Code},
                department_id = #{departmentId}, business_group_id = #{businessGroupId}, owner_id = #{ownerId},
                version = version + 1, updated_at = UTC_TIMESTAMP(6), updated_by = #{actorId}
            WHERE id = #{id} AND fiscal_year = #{year} AND version = #{expectedVersion}
            """)
    int updateContract(Map<String, Object> values);

    @Insert("""
            INSERT INTO contract_execution_line (
                id, contract_id, sort_order, payment_stage_code, payment_status, expected_payment_date,
                actual_payment_date, payment_amount_cents, tax_included_amount_cents, tax_excluded_amount_cents,
                input_tax_amount_cents, active, version, created_at, created_by, updated_at, updated_by
            ) VALUES (
                #{id}, #{contractId}, #{sortOrder}, #{paymentStageCode}, #{paymentStatus}, #{expectedPaymentDate},
                #{actualPaymentDate}, #{paymentAmountCents}, #{taxIncludedAmountCents}, #{taxExcludedAmountCents},
                #{inputTaxAmountCents}, #{active}, 0, UTC_TIMESTAMP(6), #{actorId}, UTC_TIMESTAMP(6), #{actorId}
            )
            """)
    int insertExecutionLine(Map<String, Object> values);

    @Update("""
            UPDATE contract_execution_line SET
                sort_order = #{sortOrder}, payment_stage_code = #{paymentStageCode}, payment_status = #{paymentStatus},
                expected_payment_date = #{expectedPaymentDate}, actual_payment_date = #{actualPaymentDate},
                payment_amount_cents = #{paymentAmountCents}, tax_included_amount_cents = #{taxIncludedAmountCents},
                tax_excluded_amount_cents = #{taxExcludedAmountCents}, input_tax_amount_cents = #{inputTaxAmountCents},
                active = #{active}, version = version + 1, updated_at = UTC_TIMESTAMP(6), updated_by = #{actorId}
            WHERE id = #{id} AND contract_id = #{contractId} AND version = #{expectedVersion}
            """)
    int updateExecutionLine(Map<String, Object> values);

    @Select({"<script>",
            "SELECT refs.contract_id,",
            "(SELECT COUNT(DISTINCT budget_refs.budget_project_id)",
            " FROM (",
            "   SELECT d.contract_id, d.budget_project_id FROM budget_monthly_detail d",
            "   UNION ALL",
            "   SELECT d.contract_id, d.budget_project_id FROM budget_contract_detail d",
            " ) budget_refs",
            " WHERE budget_refs.contract_id = refs.contract_id) AS budget_projects,",
            "(SELECT COUNT(*) FROM contract_payment_allocation a JOIN budget_monthly_detail d ON d.id = a.budget_monthly_detail_id WHERE d.contract_id = refs.contract_id) AS payment_allocations,",
            "(SELECT COUNT(*) FROM incident_contract ic WHERE ic.contract_id = refs.contract_id) AS incidents",
            "FROM (<foreach collection='contractIds' item='id' separator=' UNION ALL '>SELECT #{id} AS contract_id</foreach>) refs",
            "</script>"})
    List<Map<String, Object>> selectReferenceCountsByContractIds(@Param("contractIds") List<String> contractIds);
}
