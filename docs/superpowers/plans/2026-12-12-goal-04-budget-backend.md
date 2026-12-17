# Goal 04 Budget Contract Details Backend Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking. Do not dispatch subagents unless the user explicitly requests delegation.

**Goal:** Add a backward-compatible backend model and API that saves month-free budget contract details, supports authorized cross-year contracts, protects server-owned formulas, preserves legacy financial facts, and prevents referenced contracts from being disabled.

**Architecture:** Keep V7 legacy monthly arrangements and their allocation ledger unchanged. Add an expand-only V13 project extension and `budget_contract_detail`, preserve the legacy write endpoint, and add a separate detail-model batch endpoint backed by a focused `BudgetDetailApplicationService`. Existing reads become additive and mask contract display data using current DataScope; legacy-to-detail conversion is explicit and one-way.

**Tech Stack:** Java 21, Spring Boot 3.5.7, Spring Security/Session, MyBatis 3.0.4, Flyway/MySQL 8, Testcontainers/JUnit 5, OpenAPI, Apache POI, Vue generated TypeScript client.

## Global Constraints

- Preserve the existing `http://localhost:5002` development stack. Never stop, rebuild, delete, migrate, or write test data to its services, containers, or volumes.
- Use only the isolated Testcontainers or `compose.e2e.yaml` acceptance environment for writes, migration rehearsals, concurrency tests, and fixtures.
- Do not access or depend on `D:\yingxuan-work\`.
- Do not commit, push, or create a PR.
- Preserve same-origin Session, CSRF, server-side Permission, DataScope, EditGrant, idempotency, optimistic locking, audit, and fiscal-year close protection.
- Money remains a canonical integer-cent JSON string and uses exact integer arithmetic; versions remain JSON strings.
- Business drafts remain browser memory only.
- Keep V7 legacy tables and V2 import/export behavior. All schema changes are additive in V13.
- The unresolved `writeOffAmountCents > paymentAmountCents` case returns 422 `BUDGET_WRITE_OFF_RULE_PENDING` without writing. This is a temporary isolation response, not a final finance rule.
- Frontend page implementation, V21 screenshots, and browser acceptance are delivered in the frontend Goal slice; this plan publishes the backend contract they depend on.

## File Structure

| Area | Responsibility |
| --- | --- |
| `backend/src/main/resources/db/migration/V13__add_budget_contract_details.sql` | Add project model/version fields, legacy snapshots, fixed IT dictionary, and cross-year detail table without changing legacy rows. |
| `backend/src/main/java/com/smartbusiness/platform/budget/application/BudgetModelVersion.java` | Define the one-way `LEGACY` / `DETAIL` model state. |
| `BudgetDetailProjectCommand.java`, `BudgetContractDetailCommand.java` | New write contract with no month or writable formula fields. |
| `BudgetContractDetailItem.java`, updated `BudgetProjectItem.java` | Additive read contract, formula result, legacy snapshots, and display status. |
| `BudgetDetailApplicationService.java` | Own new endpoint transaction, differential contract checks, conversion, formulas, audit, idempotency, and optimistic locking. |
| `BudgetDetailValidationService.java` | Validate dictionaries, capital dates, pending write-off rule, and immutable formula boundaries. |
| `BudgetMapper.java` | Persist/read V13 project fields and new details; keep all V7 mapper methods intact. |
| `ContractApplicationService.java`, `ContractMapper.java` | Lock authorized cross-year candidates and count both legacy and new budget references before deactivation. |
| `BudgetProjectController.java`, `BudgetDetailProjectBatchSaveRequest.java` | Publish `/detail-batch-save` without changing legacy `/batch-save`. |
| `BudgetContractDetailMigrationIT.java` | V12→V13 data-preservation and rollback-compatibility assertions. |
| `BudgetContractDetailIT.java` | Cross-year, DataScope, formulas, conversion, idempotency, optimistic lock, and close protection tests. |
| `ContractReferenceConcurrencyIT.java` | Cross-year reference/deactivation race invariant. |
| `ImportTemplate.java`, `ImportService.java`, `ExportService.java` | Add explicit budget V3 while retaining V2. |
| `api/openapi.yaml`, `frontend/src/api/generated/**` | Publish and generate the additive public contract. |
| `docs/acceptance/goal-04-*` | Isolated fixture, API verifier, migration reconciliation, and backend acceptance record. |

---

### Task 1: Expand the V13 schema and prove legacy preservation

**Files:**
- Create: `backend/src/main/resources/db/migration/V13__add_budget_contract_details.sql`
- Create: `backend/src/test/java/com/smartbusiness/platform/budget/BudgetContractDetailMigrationIT.java`
- Read-only reference: `backend/src/main/resources/db/migration/V7__create_budget_and_payment_allocation.sql`
- Read-only reference: `backend/src/main/resources/db/migration/V12__add_contract_groups_and_payment_clauses.sql`

**Interfaces:**
- Produces table `budget_contract_detail(id, budget_fiscal_year, budget_project_id, contract_fiscal_year, contract_id, payment_status_code, payment_date, payment_amount_cents, write_off_amount_cents, write_off_date, execution_remarks, active, version, created_at, created_by, updated_at, updated_by)`.
- Produces `budget_project.model_version` and the project/legacy columns named in the design.
- Leaves `budget_monthly_detail` and `contract_payment_allocation` byte-for-byte semantically unchanged.

- [x] **Step 1: Write the failing V12→V13 migration test**

Create a Testcontainers MySQL test that migrates only through V12, inserts a project with:

```java
jdbc.update("""
    INSERT INTO budget_project (
      id, fiscal_year, project_name, primary_category_code,
      annual_expected_expenditure_cents, quarter_one_total_cents,
      quarter_two_total_cents, quarter_three_total_cents, quarter_four_total_cents,
      total_cents, write_off_amount_cents, active, version,
      created_at, created_by, updated_at, updated_by)
    VALUES (?, 2026, '历史预算', 'CAT_1_OPERATIONS', 1234567, 0, 0, 0, 0,
      7654321, 89012, TRUE, 4, UTC_TIMESTAMP(6), 'fixture', UTC_TIMESTAMP(6), 'fixture')
    """, projectId);
```

Insert one `budget_monthly_detail` and one `contract_payment_allocation`, migrate to V13, then assert:

```java
assertEquals("LEGACY", text("SELECT model_version FROM budget_project WHERE id = ?", projectId));
assertEquals(1234567L, number("SELECT legacy_annual_expected_expenditure_cents FROM budget_project WHERE id = ?", projectId));
assertEquals(89012L, number("SELECT legacy_project_write_off_cents FROM budget_project WHERE id = ?", projectId));
assertEquals(1, count("SELECT COUNT(*) FROM budget_monthly_detail WHERE budget_project_id = ?", projectId));
assertEquals(1, count("SELECT COUNT(*) FROM contract_payment_allocation WHERE budget_monthly_detail_id = ?", detailId));
assertEquals(0, count("SELECT COUNT(*) FROM budget_contract_detail WHERE budget_project_id = ?", projectId));
```

- [x] **Step 2: Run the migration test and verify RED**

Run: `cd backend; .\mvnw.cmd -Dtest=BudgetContractDetailMigrationIT test`

Expected: FAIL because V13 columns/table do not exist.

- [x] **Step 3: Add the expand-only migration**

Implement:

```sql
ALTER TABLE budget_project
  ADD COLUMN model_version VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'LEGACY',
  ADD COLUMN it_category_code VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
  ADD COLUMN stock_status_code VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
  ADD COLUMN previous_year_executed_cents BIGINT UNSIGNED NULL,
  ADD COLUMN project_amount_cents BIGINT UNSIGNED NULL,
  ADD COLUMN approval_amount_cents BIGINT UNSIGNED NULL,
  ADD COLUMN budget_amount_description TEXT NULL,
  ADD COLUMN fixed_asset_budget_excluding_tax_cents BIGINT UNSIGNED NULL,
  ADD COLUMN fixed_asset_budget_description TEXT NULL,
  ADD COLUMN fixed_asset_executed_cents BIGINT UNSIGNED NULL,
  ADD COLUMN remarks TEXT NULL,
  ADD COLUMN legacy_annual_expected_expenditure_cents BIGINT UNSIGNED NULL,
  ADD COLUMN legacy_project_write_off_cents BIGINT UNSIGNED NULL,
  ADD CONSTRAINT ck_budget_project_model_version CHECK (model_version IN ('LEGACY', 'DETAIL'));

UPDATE budget_project
SET legacy_annual_expected_expenditure_cents = annual_expected_expenditure_cents,
    legacy_project_write_off_cents = write_off_amount_cents;
```

Create the new table with separate composite FKs:

```sql
FOREIGN KEY (budget_fiscal_year, budget_project_id)
  REFERENCES budget_project (fiscal_year, id) ON DELETE RESTRICT,
FOREIGN KEY (contract_fiscal_year, contract_id)
  REFERENCES contract (fiscal_year, id) ON DELETE RESTRICT
```

Seed fixed `BUDGET_IT_CATEGORY` with the seven PRD values using stable ASCII codes and `INSERT ... ON DUPLICATE KEY UPDATE`.

- [x] **Step 4: Run migration verification GREEN**

Run: `cd backend; .\mvnw.cmd -Dtest=BudgetContractDetailMigrationIT test`

Expected: PASS with exact legacy counts and amounts unchanged.

- [x] **Step 5: Inspect the migration diff checkpoint**

Run: `git diff -- backend/src/main/resources/db/migration/V13__add_budget_contract_details.sql backend/src/test/java/com/smartbusiness/platform/budget/BudgetContractDetailMigrationIT.java`

Expected: only additive DDL, snapshot backfill, dictionary seed, and its test. Do not commit.

### Task 2: Define the detail-model command, formula, and editable-cell boundary

**Files:**
- Create: `backend/src/main/java/com/smartbusiness/platform/budget/application/BudgetModelVersion.java`
- Create: `backend/src/main/java/com/smartbusiness/platform/budget/application/BudgetContractDetailCommand.java`
- Create: `backend/src/main/java/com/smartbusiness/platform/budget/application/BudgetDetailProjectCommand.java`
- Create: `backend/src/main/java/com/smartbusiness/platform/budget/application/BudgetContractDetailItem.java`
- Create: `backend/src/main/java/com/smartbusiness/platform/budget/application/BudgetDetailFormula.java`
- Create: `backend/src/main/java/com/smartbusiness/platform/budget/api/BudgetDetailProjectBatchSaveRequest.java`
- Modify: `backend/src/main/java/com/smartbusiness/platform/common/api/SubmittedEditableCellCounter.java`
- Test: `backend/src/test/java/com/smartbusiness/platform/budget/BudgetDetailFormulaTest.java`
- Create: `backend/src/test/java/com/smartbusiness/platform/common/api/SubmittedEditableCellCounterTest.java`

**Interfaces:**
- Produces `BudgetDetailFormula.calculate(List<BudgetContractDetailCommand>): FormulaResult`.
- `FormulaResult.annualExpectedExpenditureCents()` and `.includedFor(UUID detailId)` return exact `MoneyCents` for supported inputs.
- New commands contain no month and no writable formula property.

- [x] **Step 1: Write formula and JSON-boundary tests**

Test two active rows:

```java
var first = detail("10000001", "2500001");
var second = detail("24500025", "5000025");
var result = BudgetDetailFormula.calculate(List.of(first, second));
assertEquals("34500026", result.annualExpectedExpenditureCents().jsonValue());
assertEquals("7500000", result.includedFor(first.id()).jsonValue());
assertEquals("19500000", result.includedFor(second.id()).jsonValue());
```

Also assert inactive rows do not enter the annual sum, null amounts act as zero, and `writeOff > payment` throws `BusinessException` with code `BUDGET_WRITE_OFF_RULE_PENDING`.

Use `ObjectMapper` to deserialize a request containing `annualExpectedExpenditureCents` or `includedInAnnualBudgetCents`; assert the HTTP DTO rejects unknown formula properties rather than silently ignoring them.

- [x] **Step 2: Run focused tests RED**

Run: `cd backend; .\mvnw.cmd -Dtest=BudgetDetailFormulaTest,SubmittedEditableCellCounterTest test`

Expected: FAIL because new types and field allow-list do not exist.

- [x] **Step 3: Implement minimal records and exact arithmetic**

Define:

```java
public enum BudgetModelVersion { LEGACY, DETAIL }

public record BudgetContractDetailCommand(
    UUID id, Long version, int contractFiscalYear, UUID contractId,
    String paymentStatusCode, LocalDate paymentDate,
    MoneyCents paymentAmountCents, MoneyCents writeOffAmountCents,
    LocalDate writeOffDate, String executionRemarks, Boolean active) {}

public record BudgetDetailProjectCommand(
    UUID id, Long version, BudgetModelVersion modelVersion,
    String projectName, String primaryCategoryCode, String secondaryCategoryCode,
    String itCategoryCode, String stockStatusCode,
    LocalDate projectStartDate, LocalDate expectedAcceptanceDate,
    MoneyCents previousYearExecutedCents, MoneyCents projectAmountCents,
    MoneyCents approvalAmountCents,
    MoneyCents quarterOneTotalCents, MoneyCents quarterTwoTotalCents,
    MoneyCents quarterThreeTotalCents, MoneyCents quarterFourTotalCents,
    String budgetAmountDescription,
    MoneyCents fixedAssetBudgetExcludingTaxCents,
    String fixedAssetBudgetDescription, MoneyCents fixedAssetExecutedCents,
    String remarks, Boolean active,
    UUID departmentId, UUID businessGroupId, UUID ownerId,
    List<BudgetContractDetailCommand> contractDetails) {}
```

Use `Math.addExact` for supported annual sums and compare cent values before subtraction. Map overflow to 422 `BUDGET_AMOUNT_OUT_OF_RANGE`; map the unresolved overage only to `BUDGET_WRITE_OFF_RULE_PENDING`.

Add only these new editable child properties to `SubmittedEditableCellCounter`: `contractFiscalYear`, `contractId`, `paymentStatusCode`, `paymentDate`, `paymentAmountCents`, `writeOffAmountCents`, `writeOffDate`, `executionRemarks`, `active`.

- [x] **Step 4: Run focused tests GREEN**

Run: `cd backend; .\mvnw.cmd -Dtest=BudgetDetailFormulaTest,SubmittedEditableCellCounterTest test`

Expected: PASS; malformed numeric JSON remains rejected by `MoneyCents`.

- [x] **Step 5: Review checkpoint**

Verify the new command contains no `monthCode`, `annualExpectedExpenditureCents`, `includedInAnnualBudgetCents`, or legacy project write-off setter. Do not commit.

### Task 3: Make contract deactivation aware of cross-year detail references

**Files:**
- Modify: `backend/src/main/java/com/smartbusiness/platform/contract/infrastructure/ContractMapper.java`
- Modify: `backend/src/main/java/com/smartbusiness/platform/contract/application/ContractApplicationService.java`
- Modify: `backend/src/test/java/com/smartbusiness/platform/contract/ContractReferenceConcurrencyIT.java`

**Interfaces:**
- `ContractReferenceCounts.budgetProjects()` counts distinct projects from the union of legacy and V13 detail references.
- New `ContractApplicationService.requireAuthorizedBudgetContract(int contractFiscalYear, UUID contractId)` acquires the existing shared contract lock and returns immutable `BudgetContractReference` facts.

- [x] **Step 1: Add failing cross-year deactivation and race tests**

Create a 2025 contract and a 2026 budget detail reference directly through the new table fixture. Submit the existing 2025 contract with `active: false` and assert:

```java
assertEquals(HttpStatus.CONFLICT, response.getStatusCode());
assertEquals("CONTRACT_REFERENCED", response.getBody().path("code").asText());
assertEquals(1, response.getBody().path("impactSummary").path("budgetProjects").asInt());
```

Add a deterministic two-transaction test using the existing root-lock probe: one transaction creates the cross-year reference while the other deactivates the contract. Assert the winning transaction forces the losing operation to reject and:

```sql
SELECT COUNT(*)
FROM budget_contract_detail d
JOIN contract c ON c.id = d.contract_id
WHERE d.active = TRUE AND c.active = FALSE
```

returns zero.

- [x] **Step 2: Run reference tests RED**

Run: `cd backend; .\mvnw.cmd -Dtest=ContractReferenceConcurrencyIT test`

Expected: FAIL because reference counts ignore `budget_contract_detail`.

- [x] **Step 3: Extend the reference query and lock boundary**

Replace the budget project count with a distinct union:

```sql
SELECT COUNT(DISTINCT budget_project_id)
FROM (
  SELECT budget_project_id FROM budget_monthly_detail WHERE contract_id = refs.contract_id
  UNION ALL
  SELECT budget_project_id FROM budget_contract_detail WHERE contract_id = refs.contract_id
) budget_refs
```

Keep the contract-root lock ordering already used by contract writes. The budget reference method must lock `contract(fiscal_year, id)` with `FOR SHARE`, verify active/non-PENDING and `authorizationGuard.requireScope`, then return the real year/id.

- [x] **Step 4: Run reference tests GREEN**

Run: `cd backend; .\mvnw.cmd -Dtest=ContractReferenceConcurrencyIT test`

Expected: PASS, including the final database invariant.

- [x] **Step 5: Review checkpoint**

Confirm the SQL does not constrain `budget_contract_detail.budget_fiscal_year` to the contract year. Do not commit.

### Task 4: Persist and query V13 details with masked contract display data

**Files:**
- Modify: `backend/src/main/java/com/smartbusiness/platform/budget/infrastructure/BudgetMapper.java`
- Modify: `backend/src/main/java/com/smartbusiness/platform/budget/application/BudgetProjectItem.java`
- Modify: `backend/src/main/java/com/smartbusiness/platform/budget/application/BudgetApplicationService.java`
- Create: `backend/src/main/java/com/smartbusiness/platform/budget/application/BudgetContractDisplayResolver.java`
- Modify: `backend/src/main/java/com/smartbusiness/platform/contract/infrastructure/ContractMapper.java`
- Test: `backend/src/test/java/com/smartbusiness/platform/budget/BudgetContractDetailIT.java`

**Interfaces:**
- `BudgetMapper.lockContractDetailsByProjectId(String)` returns all detail rows ordered by ID with `FOR UPDATE`.
- `BudgetMapper.selectContractDetailsByProjectIds(List<String>)` returns active and retired rows required by the aggregate snapshot.
- `BudgetContractDisplayResolver.resolve(Set<ContractKey>, DataScopeContext)` returns only currently visible number/name pairs; missing keys map to `LINKED_BUT_UNAVAILABLE`.

- [x] **Step 1: Write failing additive-query and masking tests**

Insert one visible and one out-of-scope linked contract for a visible budget project. Query the existing `/projects/query` endpoint and assert:

```java
assertEquals("2025", item.path("contractDetails").get(0).path("contractFiscalYear").asText());
assertEquals("AVAILABLE", visible.path("contractDisplayStatus").asText());
assertEquals("HT-2025-001", visible.path("contractNumber").asText());
assertEquals("LINKED_BUT_UNAVAILABLE", hidden.path("contractDisplayStatus").asText());
assertTrue(hidden.path("contractNumber").isNull());
assertTrue(hidden.path("contractName").isNull());
assertEquals(1, item.path("legacyMonthlyDetails").size());
assertEquals(1, item.path("monthlyDetails").size());
```

- [x] **Step 2: Run query test RED**

Run: `cd backend; .\mvnw.cmd -Dtest=BudgetContractDetailIT#queryAddsDetailsAndMasksOutOfScopeContractDisplay test`

Expected: FAIL because V13 details are absent from the read model.

- [x] **Step 3: Add mapper methods and additive read projection**

Extend `PROJECT_COLUMNS` with V13 fields. Keep `monthlyDetails` for old clients and add `legacyMonthlyDetails` containing the same immutable legacy facts. Resolve display facts in chunks of at most 500 contract keys using server-built SQL and the authenticated DataScope; never return names from a plain unscoped join.

- [x] **Step 4: Run query test GREEN**

Run: `cd backend; .\mvnw.cmd -Dtest=BudgetContractDetailIT#queryAddsDetailsAndMasksOutOfScopeContractDisplay test`

Expected: PASS without changing legacy response properties.

- [x] **Step 5: Review checkpoint**

Inspect response JSON and SQL parameters; contract number/name must be absent for hidden keys, and no user input may become SQL syntax. Do not commit.

### Task 5: Implement detail batch save, differential authorization, and explicit conversion

**Files:**
- Create: `backend/src/main/java/com/smartbusiness/platform/budget/application/BudgetDetailBatchSaveCommand.java`
- Create: `backend/src/main/java/com/smartbusiness/platform/budget/application/BudgetDetailApplicationService.java`
- Create: `backend/src/main/java/com/smartbusiness/platform/budget/application/BudgetDetailValidationService.java`
- Modify: `backend/src/main/java/com/smartbusiness/platform/budget/api/BudgetProjectController.java`
- Modify: `backend/src/main/java/com/smartbusiness/platform/budget/infrastructure/BudgetMapper.java`
- Modify: `backend/src/main/java/com/smartbusiness/platform/budget/application/BudgetApplicationService.java`
- Test: `backend/src/test/java/com/smartbusiness/platform/budget/BudgetContractDetailIT.java`

**Interfaces:**
- POST `/api/v1/budget-years/{year}/projects/detail-batch-save`.
- `BudgetDetailApplicationService.batchSave(BudgetDetailBatchSaveCommand, Actor): BudgetBatchSaveResponse`.
- Legacy `BudgetApplicationService.batchSave` rejects a `DETAIL` project with `BUDGET_MODEL_VERSION_MISMATCH` and otherwise keeps V2 behavior.

- [x] **Step 1: Write failing end-to-end save tests**

Cover in separate test methods:

1. 2026 new project links an authorized 2025 contract with two month-free details and returns exact annual and included amounts.
2. Permissions outside the contract DataScope return 403 and insert zero project/detail rows.
3. Retry with the same idempotency key replays; a changed payload with that key returns the existing idempotency conflict.
4. Stale project or child version returns 409 and leaves all rows unchanged.
5. A client formula property returns 400 at the JSON boundary.
6. `writeOff > payment` returns 422 `BUDGET_WRITE_OFF_RULE_PENDING` and inserts nothing.

- [x] **Step 2: Run save tests RED**

Run: `cd backend; .\mvnw.cmd -Dtest=BudgetContractDetailIT test`

Expected: FAIL with 404 for the new endpoint.

- [x] **Step 3: Implement transaction and stable locking**

Use a new idempotency Route `/api/v1/budget-years/{year}/projects/detail-batch-save`. Before root locks, pre-read submitted existing detail identities only to classify references. Lock every new/changed contract key in `(contractFiscalYear, contractId)` order. Then lock projects and child rows in UUID order and re-check project ownership, child version, and contract key; any pre-read mismatch becomes 409.

For an unchanged existing contract key, skip the contract DataScope check and permit budget-side amount/date/remark edits. For a new or changed key, require the authorized shared contract lock. Never inspect client display text/status to make this decision.

- [x] **Step 4: Preserve conversion facts before formula overwrite**

When locked `before.model_version == LEGACY` and requested model is `DETAIL`, set:

```java
values.put("legacyAnnualExpectedExpenditureCents", before.get("annual_expected_expenditure_cents"));
values.put("legacyProjectWriteOffCents", before.get("write_off_amount_cents"));
values.put("modelVersion", "DETAIL");
```

Then sync details, calculate the active payment sum, and update the root annual field. Reject `DETAIL -> LEGACY`. In the legacy service, update legacy snapshots whenever legacy annual/project write-off values change, and reject writes to a DETAIL root.

- [x] **Step 5: Add differential invisible-link tests**

After creating a visible link, narrow the user contract scope while leaving the budget project visible. Submit the unchanged child ID/version/contract key with a new project remark and execution remark; assert 200 and unchanged contract key. Submit the same batch with an out-of-scope replacement contract; assert 403 and both remarks remain at their previous values.

- [x] **Step 6: Add conversion-history test**

Create a legacy project with annual `1234567`, project write-off `89012`, and one legacy month. Convert with two details totaling `3000003`. Assert response, refreshed query, database columns, and audit before/after all preserve `1234567` and `89012`, while effective annual is `3000003` and the legacy month row is unchanged.

- [x] **Step 7: Run complete detail integration tests GREEN**

Run: `cd backend; .\mvnw.cmd -Dtest=BudgetContractDetailIT test`

Expected: PASS for cross-year, permissions, formulas, differential save, conversion, idempotency, and optimistic locking.

- [x] **Step 8: Review checkpoint**

Run: `git diff -- backend/src/main/java/com/smartbusiness/platform/budget backend/src/main/java/com/smartbusiness/platform/contract backend/src/test/java/com/smartbusiness/platform/budget`

Expected: no formula input field, no month in new commands, and no legacy-table rewrite. Do not commit.

### Task 6: Preserve close and reporting behavior for both models

**Files:**
- Modify: `backend/src/main/java/com/smartbusiness/platform/budget/infrastructure/BudgetMapper.java`
- Modify: `backend/src/main/java/com/smartbusiness/platform/budget/application/BudgetQuarterClosingCheck.java`
- Modify: `backend/src/main/java/com/smartbusiness/platform/reporting/infrastructure/MetricSqlCompiler.java`
- Modify: `backend/src/main/java/com/smartbusiness/platform/reporting/domain/MetricRegistry.java`
- Modify: `backend/src/test/java/com/smartbusiness/platform/budget/BudgetContractDetailIT.java`
- Modify: `backend/src/test/java/com/smartbusiness/platform/reporting/MetricQueryIT.java`
- Modify: `backend/src/test/java/com/smartbusiness/platform/reporting/infrastructure/MetricSqlCompilerTest.java`

**Interfaces:**
- `annual_expected_expenditure_cents` remains the single effective field used by close and `BUDGET_ANNUAL_EXPECTED` reporting.
- Legacy rows retain their manual effective value; detail rows contain the last transactionally computed sum.

- [x] **Step 1: Add failing close-impact tests**

Test four cases: matching legacy, mismatching legacy, matching detail, mismatching detail. Assert only the two mismatches return `BUDGET_QUARTER_TOTAL_MISMATCH`, and closing the year with either mismatch returns 409 `FISCAL_YEAR_CLOSE_BLOCKED`.

- [x] **Step 2: Add failing report reconciliation test**

Insert one legacy effective annual and one detail effective annual, query `BUDGET_ANNUAL_EXPECTED`, and assert the aggregate equals their exact sum with DataScope applied once.

- [x] **Step 3: Run focused tests RED**

Run: `cd backend; .\mvnw.cmd -Dtest=BudgetContractDetailIT,MetricQueryIT,MetricSqlCompilerTest test`

Expected: at least the new model-specific assertions fail before mapper/report updates.

- [x] **Step 4: Keep close/report sources model-neutral**

Do not join detail rows in close/report SQL. Use the transactionally maintained effective annual column so one project contributes once. Update registry wording to document `LEGACY manual snapshot / DETAIL server sum` and keep metric version stable only if response semantics are additive; otherwise bump the metric calculation version explicitly.

- [x] **Step 5: Run focused tests GREEN**

Run: `cd backend; .\mvnw.cmd -Dtest=BudgetContractDetailIT,MetricQueryIT,MetricSqlCompilerTest test`

Expected: PASS, with close protection unchanged.

- [x] **Step 6: Review checkpoint**

Confirm no query sums both root annual and child payments, which would double count. Do not commit.

### Task 7: Publish OpenAPI and regenerate the client contract

**Files:**
- Modify: `api/openapi.yaml`
- Regenerate: `frontend/src/api/generated/**`
- Modify: `backend/src/test/java/com/smartbusiness/platform/integration/mcp/McpOpenApiContractTest.java`

**Interfaces:**
- Adds operation `batchSaveBudgetDetailProjects` and schemas `BudgetDetailProjectBatchSaveRequest`, `BudgetDetailProjectUpsertRequest`, `BudgetContractDetailUpsertRequest`, `BudgetContractDetail`, and `BudgetModelVersion`.
- Keeps legacy operation/schema unchanged and marks legacy-only response/write fields as deprecated where supported.

- [x] **Step 1: Add failing OpenAPI contract assertions**

Assert the new path exists, versions and money use string schemas, `contractFiscalYear` is required, no month exists in the new detail schema, formula properties are readOnly and absent from upsert, and both legacy/new endpoints document 401/403/409/422.

- [x] **Step 2: Run contract test RED**

Run: `cd backend; .\mvnw.cmd -Dtest=McpOpenApiContractTest test`

Expected: FAIL because the path/schemas are absent.

- [x] **Step 3: Update OpenAPI and generate client**

Document differential authorization, explicit one-way conversion, masked display status, cross-year semantics, pending write-off code, and close protection. Run: `corepack pnpm --dir frontend run generate-api`.

- [x] **Step 4: Verify API contract GREEN**

Run: `cd backend; .\mvnw.cmd -Dtest=McpOpenApiContractTest test`

Run: `corepack pnpm --dir frontend run typecheck`

Expected: both PASS; generated files are not hand-edited.

- [x] **Step 5: Review checkpoint**

Run: `git diff -- api/openapi.yaml frontend/src/api/generated`

Expected: additive generated contract plus explicit new endpoint. Do not commit.

### Task 8: Add budget V3 import/export without changing V2

**Files:**
- Modify: `backend/src/main/java/com/smartbusiness/platform/importexport/api/ImportExportController.java`
- Modify: `backend/src/main/java/com/smartbusiness/platform/importexport/ImportTemplate.java`
- Modify: `backend/src/main/java/com/smartbusiness/platform/importexport/ImportModels.java`
- Modify: `backend/src/main/java/com/smartbusiness/platform/importexport/ImportService.java`
- Modify: `backend/src/main/java/com/smartbusiness/platform/importexport/ExportService.java`
- Modify: `backend/src/main/java/com/smartbusiness/platform/importexport/XlsxCodec.java`
- Modify: `backend/src/test/java/com/smartbusiness/platform/importexport/ImportExportDomainIT.java`
- Modify: `backend/src/test/java/com/smartbusiness/platform/importexport/ImportExportIT.java`
- Modify: `backend/src/test/java/com/smartbusiness/platform/importexport/ImportEditableCellCountTest.java`
- Modify: `api/openapi.yaml`
- Regenerate: `frontend/src/api/generated/**`

**Interfaces:**
- V2 continues to use the legacy command and cannot overwrite a DETAIL project.
- V3 columns are: project/model fields, `contractFiscalYear`, `contractId`, `paymentStatusCode`, `paymentDate`, `paymentAmount`, `writeOffAmount`, `writeOffDate`, `executionRemarks`, child source ID/version/active, and root source ID/version.
- Formula and legacy snapshot columns are export-only or omitted from import; they are never writable.
- Template/export endpoints accept optional `version`; budget defaults to V3, `version=2` returns legacy budget format, and contract remains V2. Upload/validation routes by the workbook envelope rather than a query parameter.

- [x] **Step 1: Write failing V2/V3 compatibility tests**

Assert: `GET /templates/BUDGET?version=2` keeps exact V2 columns; default budget template is V3; V2 round-trip preserves month and plan amount; V2 update of DETAIL project rejects; V3 has no month; V3 cross-year detail round-trips exact cents/dates/status/remarks; V3 cannot import formula columns; V3 overage returns the pending error without partial staging apply.

- [x] **Step 2: Run import/export tests RED**

Run: `cd backend; .\mvnw.cmd -Dtest=ImportExportDomainIT,ImportExportIT,ImportEditableCellCountTest test`

Expected: FAIL because budget V3 is absent.

- [x] **Step 3: Implement explicit version routing**

Parse the workbook envelope before selecting columns. Route `module=BUDGET, version=2` to existing legacy mapping and `version=3` to `BudgetDetailProjectCommand`. Add optional `version` to template/export controller methods, default budget to V3, validate only `2` or `3`, and retain source IDs/versions as strings. Update OpenAPI and regenerate the client after the endpoint parameters change.

- [x] **Step 4: Run import/export tests GREEN**

Run: `cd backend; .\mvnw.cmd -Dtest=ImportExportDomainIT,ImportExportIT,ImportEditableCellCountTest test`

Expected: PASS with exact V2 and V3 column assertions.

- [x] **Step 5: Review checkpoint**

Inspect a generated V3 workbook using Apache POI assertions: no month/formula input column, contract year present, amounts in the declared unit, and source versions preserved as text. Run `corepack pnpm --dir frontend run typecheck` after regeneration. Do not commit.

### Task 9: Run backend verification and isolated acceptance

**Files:**
- Create: `docs/acceptance/goal-04-budget-fixtures.sql`
- Create: `docs/acceptance/goal-04-budget-api.mjs`
- Create: `docs/acceptance/goal-04-budget-backend.md`
- Read-only reference: `compose.e2e.yaml`, `frontend/tests/e2e/fixtures.mjs`

**Interfaces:**
- Fixture creates authorized 2025/2026 contracts, allowed/blocked scopes, a legacy budget with month/amount/snapshots, and no dependency on the 5002 stack.
- Verifier exercises normal HTTP Session/CSRF/EditGrant paths and records IDs/versions as strings.

- [x] **Step 1: Create the isolated acceptance fixture and verifier**

The verifier must assert:

```text
2026 budget -> authorized 2025 contract: saved and refreshed
two payments / two write-offs: annual and per-line formulas exact
out-of-scope replacement: rejected and batch rolled back
hidden unchanged link: differential update succeeds without display leak
legacy conversion: old annual/project write-off/month preserved
2025 contract deactivation while referenced: 409 CONTRACT_REFERENCED
write-off over payment: 422 BUDGET_WRITE_OFF_RULE_PENDING and no write
```

- [x] **Step 2: Run the full backend suite**

Run: `cd backend; .\mvnw.cmd verify`

Expected: PASS with zero failures. If Docker/Testcontainers is unavailable, record the exact command and infrastructure error; do not substitute the 5002 database.

- [x] **Step 3: Run frontend contract checks affected by generation**

Run: `corepack pnpm --dir frontend run lint`

Run: `corepack pnpm --dir frontend run typecheck`

Run: `corepack pnpm --dir frontend run test`

Expected: all PASS; this does not claim the later budget-page UI or screenshots are complete.

- [x] **Step 4: Validate isolated Compose configuration**

Run: `docker compose --env-file .env.e2e -f compose.e2e.yaml --profile e2e config --quiet`

Expected: PASS and project remains `smart-business-platform-e2e`; no host ports expose backend or MySQL.

- [x] **Step 5: Run isolated API and migration acceptance**

Use only the existing E2E Compose contract. Start it with `--abort-on-container-exit --exit-code-from e2e`, run the Goal 04 verifier inside that network, collect logs/evidence, then remove only the isolated E2E project and its private volume using the exact `compose.e2e.yaml` project. Never run `docker compose down` against the development project.

- [x] **Step 6: Write the backend acceptance record**

Record modified files, exact command outputs, test counts, migration before/after reconciliation, acceptance IDs/amounts, screenshot ownership handoff, unresolved over-write-off rule, and the frontend interfaces now available. Do not claim UI screenshot or full page acceptance from backend evidence.

- [x] **Step 7: Final requirement audit**

Map every Goal 04 backend requirement to a test or acceptance artifact. Confirm no requirement is supported only by “endpoint returned 200” or “page opened.” Inspect `git diff` and `git status --short`; preserve all unrelated existing changes. Do not commit.
