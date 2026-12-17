# Versioned XLSX Import/Export Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Deliver versioned, secure XLSX budget and contract export plus staged, previewed, idempotent import confirmation.

**Architecture:** Uploads are bounded and parsed through Apache POI's event/SAX reader into JSON staging rows; no parsed file value reaches a business table until a successful confirmation transaction. The confirmation path rebuilds trusted application commands and invokes the existing budget/contract application services, retaining their year, dictionary, scope, edit-grant, audit, idempotency, locking, and transaction behavior. Exports obtain records through the existing scope-aware query services and write escaped string cells using SXSSF.

**Tech Stack:** Spring Boot 3.5 / Java 21, MyBatis/JDBC, Flyway/MySQL 8.4, Apache POI OOXML, Vue 3 / TypeScript / Vite.

**Spec:** `D:\pyproject\smart_business_platform\.superpowers\sdd\2026-12-08-smart-business-platform\task-14-brief.md`

## Global Constraints

- Create only `V10__create_import_export_tracking.sql`; do not modify V8 or V9.
- Do not directly persist uploaded values into budget or contract business tables.
- Use streaming Apache POI reading/writing; reject formulas, formula-injection text, non-XLSX MIME/signature, ZIP bombs, excess sheets, rows, and bytes.
- Template headers state units exactly: budget 万元 and contract 元; budget accepts ≤6 decimals that resolve exactly to cents, contract accepts ≤2 decimals; never round silently.
- Import confirmation is all-or-nothing and idempotent; failed validation never changes business tables.
- Export only DataScope-filtered records; no new dependency other than required POI artifacts; never edit a lockfile.
- Do not commit, push, publish, reset, checkout, or clean.

## Review Focus

- A ZIP which declares a tiny compressed size but massive extracted XML must be rejected before parsing; covered by `ImportExportIT.rejectsZipBomb`.
- Numeric cells formatted as formulas or formula result caches must be rejected rather than evaluated; covered by `ImportExportIT.rejectsFormulaCells`.
- Repeated upload of identical bytes must have deterministic SHA-256 identity but still create an independently confirmable task; covered by `ImportExportIT.confirmReplayIsIdempotent`.
- A scoped viewer must never receive an out-of-scope row in an XLSX export; covered by `ImportExportIT.exportsOnlyRowsInDataScope`.
- Text beginning with `=`, `+`, `-`, or `@` must be prefixed with an apostrophe in exported XLSX cells; covered by `ImportExportIT.escapesSpreadsheetFormulaInjection`.

---

### Task 1: Migration, transport contracts, and failing integration tests

**Files:**
- Create: `backend/src/main/resources/db/migration/V10__create_import_export_tracking.sql`
- Create: `backend/src/main/java/com/smartbusiness/platform/importexport/api/ImportExportController.java`
- Create: `backend/src/test/java/com/smartbusiness/platform/importexport/ImportExportIT.java`

**Interfaces:**
- Produces `POST /api/v1/import-jobs`, `POST /api/v1/import-jobs/{id}/validate`, `POST /api/v1/import-jobs/{id}/confirm`, `GET /api/v1/import-jobs/{id}`, `/errors`, `/preview`; and template/export GET routes.

- [ ] **Step 1: Write integration tests for rejected templates and safe failure paths**
- [ ] **Step 2: Run `./backend/mvnw test -Dtest=ImportExportIT` and confirm the missing endpoints/tests fail**
- [ ] **Step 3: Create V10 task/staging/error tables and minimal API contracts**
- [ ] **Step 4: Run the focused integration test and verify transport compilation**

### Task 2: Secure streaming XLSX codec and versioned templates

**Files:**
- Create: `backend/src/main/java/com/smartbusiness/platform/importexport/XlsxCodec.java`
- Create: `backend/src/main/java/com/smartbusiness/platform/importexport/ImportTemplate.java`
- Create: `backend/src/main/java/com/smartbusiness/platform/importexport/SpreadsheetText.java`
- Modify: `backend/pom.xml`
- Test: `backend/src/test/java/com/smartbusiness/platform/importexport/ImportExportIT.java`

**Interfaces:**
- Produces `XlsxCodec.read(InputStream, ImportTemplate)` and `XlsxCodec.write(ImportTemplate, Stream<List<String>>, OutputStream)`.

- [ ] **Step 1: Add failing tests for formula, unit/version mismatch, precision, MIME, sheet/row limits, ZIP bombs, and export formula escaping**
- [ ] **Step 2: Add only Apache POI OOXML dependency and implement SAX parsing/SXSSF writing with size and ZIP protections**
- [ ] **Step 3: Run focused tests and verify all hostile input cases pass**

### Task 3: Staging validation, preview, and atomic confirmation

**Files:**
- Create: `backend/src/main/java/com/smartbusiness/platform/importexport/ImportService.java`
- Create: `backend/src/main/java/com/smartbusiness/platform/importexport/ImportJobRepository.java`
- Create: `backend/src/main/java/com/smartbusiness/platform/importexport/ImportModels.java`
- Modify: `backend/src/main/java/com/smartbusiness/platform/importexport/api/ImportExportController.java`
- Test: `backend/src/test/java/com/smartbusiness/platform/importexport/ImportExportIT.java`

**Interfaces:**
- Consumes `BudgetApplicationService.batchSave(BudgetBatchSaveCommand, Actor)` and `ContractApplicationService.batchSave(ContractBatchSaveCommand, Actor)`.
- Produces `upload`, `validate`, `preview`, and `confirm` operations with `UPLOADED`, `INVALID`, `VALIDATED`, `CONFIRMED` job states.

- [ ] **Step 1: Write failing tests for unknown dictionary, inactive/cross-year contract, duplicate contract number, zero business writes for invalid jobs, and idempotent confirmation**
- [ ] **Step 2: Persist metadata/staging/errors, construct only new aggregate commands, and preflight validation in a rolled-back transaction**
- [ ] **Step 3: Confirm all staged commands with one confirm idempotency key inside a transaction; persist confirmed state only on success**
- [ ] **Step 4: Run `./backend/mvnw test -Dtest=ImportExportIT` and verify focused suite passes**

### Task 4: Scope-limited exports and front-end import task page

**Files:**
- Create: `backend/src/main/java/com/smartbusiness/platform/importexport/ExportService.java`
- Modify: `backend/src/main/java/com/smartbusiness/platform/importexport/api/ImportExportController.java`
- Create: `frontend/src/features/admin/ImportJobsPage.vue`
- Create: `frontend/src/features/admin/ImportPreviewDialog.vue`
- Modify: `frontend/src/App.vue`
- Create: `docs/architecture/import-export.md`
- Test: `backend/src/test/java/com/smartbusiness/platform/importexport/ImportExportIT.java`

**Interfaces:**
- Produces `/api/v1/import-export/templates/{module}`, `/api/v1/import-export/budget-years/{year}/export`, and `/api/v1/import-export/contract-years/{year}/export`.

- [ ] **Step 1: Add failing export scope and formula-injection integration tests plus front-end component tests where tooling permits**
- [ ] **Step 2: Export via existing application query services and add task upload, status polling, error download, preview, and confirm controls**
- [ ] **Step 3: Document template columns, limits, state transitions, API endpoints, and security boundary**
- [ ] **Step 4: Run `./backend/mvnw test -Dtest=ImportExportIT`; run frontend typecheck/test; record environmental blockers truthfully**

## Self-Review

All brief requirements map to Tasks 1–4: V10 migration (Task 1), templates/streaming/abuse resistance/formula safety/precision (Task 2), staging/preflight/preview/idempotent atomic domain confirmation (Task 3), scope-limited export and import-task UI (Task 4). No V8/V9 change or lockfile change is planned. Review-focus cases each have a named integration test.
