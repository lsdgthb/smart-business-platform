export const E2E_YEAR = 2026
export const BUDGET_PROJECT_ID = 'a2a00000-0000-4000-8000-000000000011'
export const MUTABLE_BUDGET_PROJECT_ID = 'a2a00000-0000-4000-8000-000000000013'
export const DETAIL_BUDGET_PROJECT_ID = 'a2a00000-0000-4000-8000-000000000014'
export const ALLOWED_BUDGET_NAME = '验收范围内预算项目'
export const OUTSIDE_SCOPE_BUDGET_NAME = '验收范围外预算项目'
export const ALLOWED_DETAIL_BUDGET_NAME = '验收支付分摊项目甲'
export const OUTSIDE_SCOPE_DETAIL_BUDGET_NAME = '验收支付分摊项目乙'
export const BUDGET_PERSISTED_NAME = '验收保存后预算项目'
export const CONCURRENCY_FIRST_NAME = '验收并发首个预算项目'
export const CONCURRENCY_SECOND_NAME = '验收并发第二个预算项目'
export const HISTORICAL_STATUS_CODE = 'E2E_HISTORICAL_STATUS'
export const ACTIVE_CONTRACT_NUMBER = 'E2E-CONTRACT-2026'
export const CROSS_YEAR_CONTRACT_NUMBER = 'E2E-CONTRACT-2025'
export const ALLOWED_INCIDENT_TITLE = '验收范围内异常'
export const OUTSIDE_SCOPE_INCIDENT_TITLE = '验收范围外异常'
export const projectNameCellSelector = `.ag-row[row-id="${MUTABLE_BUDGET_PROJECT_ID}"] .ag-cell[col-id="projectName"]`
export const detailProjectNameCellSelector = `.ag-row[row-id="project:${DETAIL_BUDGET_PROJECT_ID}"] .ag-cell[col-id="projectName"]`
