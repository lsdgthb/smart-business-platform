import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'

// Run inside the isolated acceptance network after goal-04-budget-fixtures.sql is applied.
const base = process.env.GOAL04_BASE_URL ?? 'http://backend:8080'
const prefix = `G4-${randomUUID().slice(0, 8).toUpperCase()}`
const allowedDepartment = 'a2a00000-0000-4000-8000-000000000001'
const allowedContract = 'c4000000-0000-4000-8000-000000000001'
const blockedContract = 'c4000000-0000-4000-8000-000000000002'
const legacyProject = 'd4000000-0000-4000-8000-000000000001'
const hiddenLinkProject = 'd4000000-0000-4000-8000-000000000002'

async function request(path, { session, method = 'GET', body, key, status = 200 } = {}) {
  const headers = new Headers()
  if (body !== undefined) headers.set('Content-Type', 'application/json')
  if (key) headers.set('Idempotency-Key', key)
  if (session) {
    headers.set('Cookie', session.cookies.join('; '))
    headers.set(session.headerName, session.token)
  }
  const response = await fetch(base + '/api/v1' + path, {
    method, headers, body: body === undefined ? undefined : JSON.stringify(body),
  })
  const text = await response.text()
  const data = text ? JSON.parse(text) : null
  const context = `${method} ${path}: ${text}`
  if (Array.isArray(status)) assert.ok(status.includes(response.status), context)
  else assert.equal(response.status, status, context)
  return {
    data,
    status: response.status,
    cookies: response.headers.getSetCookie().map(cookie => cookie.split(';', 1)[0]),
  }
}

async function login(role, grant = false) {
  const username = process.env[`E2E_${role}_USERNAME`]
  const password = process.env[`E2E_${role}_PASSWORD`]
  assert.ok(username && password, `Missing ${role} fixture credentials`)
  const csrf = await request('/auth/csrf')
  const session = { ...csrf.data, cookies: csrf.cookies }
  const authenticated = await request('/auth/login', {
    session, method: 'POST', body: { username, password },
  })
  session.cookies.push(...authenticated.cookies.filter(cookie => cookie.startsWith('SESSION=')))
  if (grant) {
    await request('/auth/edit-grant', { session, method: 'POST', body: { password } })
  }
  return session
}

async function budgetRows(session) {
  const result = await request('/budget-years/2026/projects/query', {
    session, method: 'POST', body: { limit: 100 },
  })
  return result.data.items
}

async function budgetById(session, id) {
  const row = (await budgetRows(session)).find(item => item.id === id)
  assert.ok(row, `Budget ${id} is not visible`)
  return row
}

async function budgetByName(session, name) {
  const row = (await budgetRows(session)).find(item => item.projectName === name)
  assert.ok(row, `Budget ${name} is not visible`)
  return row
}

async function saveBudgets(session, items, status = 200) {
  return (await request('/budget-years/2026/projects/detail-batch-save', {
    session, method: 'POST', key: randomUUID(), body: { items }, status,
  })).data
}

function detailSnapshot(detail) {
  return {
    id: detail.id,
    version: detail.version,
    contractFiscalYear: detail.contractFiscalYear,
    contractId: detail.contractId,
    paymentStatusCode: detail.paymentStatusCode,
    paymentDate: detail.paymentDate,
    paymentAmountCents: detail.paymentAmountCents,
    writeOffAmountCents: detail.writeOffAmountCents,
    writeOffDate: detail.writeOffDate,
    executionRemarks: detail.executionRemarks,
    active: detail.active,
  }
}

function projectSnapshot(project, contractDetails = project.contractDetails.map(detailSnapshot)) {
  return {
    id: project.id,
    version: project.version,
    modelVersion: project.modelVersion,
    projectName: project.projectName,
    primaryCategoryCode: project.primaryCategoryCode,
    secondaryCategoryCode: project.secondaryCategoryCode,
    itCategoryCode: project.itCategoryCode,
    stockStatusCode: project.stockStatusCode,
    projectStartDate: project.projectStartDate,
    expectedAcceptanceDate: project.expectedAcceptanceDate,
    previousYearExecutedCents: project.previousYearExecutedCents,
    projectAmountCents: project.projectAmountCents,
    approvalAmountCents: project.approvalAmountCents,
    quarterOneTotalCents: project.quarterOneTotalCents,
    quarterTwoTotalCents: project.quarterTwoTotalCents,
    quarterThreeTotalCents: project.quarterThreeTotalCents,
    quarterFourTotalCents: project.quarterFourTotalCents,
    budgetAmountDescription: project.budgetAmountDescription,
    fixedAssetBudgetExcludingTaxCents: project.fixedAssetBudgetExcludingTaxCents,
    fixedAssetBudgetDescription: project.fixedAssetBudgetDescription,
    fixedAssetExecutedCents: project.fixedAssetExecutedCents,
    remarks: project.remarks,
    active: project.active,
    departmentId: project.departmentId,
    businessGroupId: project.businessGroupId,
    ownerId: project.ownerId,
    contractDetails,
  }
}

async function contractByNumber(session, number) {
  const result = await request('/contracts/sheet/query', {
    session, method: 'POST', body: { search: number },
  })
  assert.equal(result.data.items.length, 1)
  return result.data.items[0]
}

function contractSnapshot(row, fields = {}) {
  const {
    year, groupSerial, referenceCounts, legacyFinancialReview, payableAmountCents,
    accrualStatusCode, lastYearAccrualCents, currentYearAccrualCents,
    currentYearBudgetCents, writeOffAmountCents, executionLines, ...editable
  } = row
  return { ...editable, executionLines: [], ...fields }
}

const editor = await login('RESTRICTED', true)
const contractEditor = await login('CONTRACT', true)

// Authorized 2025 contract on a 2026 budget; two exact line formulas survive refresh.
const crossYearName = `${prefix} 跨年预算`
const created = (await saveBudgets(editor, [{
  modelVersion: 'DETAIL',
  projectName: crossYearName,
  primaryCategoryCode: 'CAT_1_OPERATIONS',
  secondaryCategoryCode: 'CAT_1_1_INFORMATION_SYSTEM_OPERATIONS',
  departmentId: allowedDepartment,
  contractDetails: [
    {
      contractFiscalYear: 2025,
      contractId: allowedContract,
      paymentStatusCode: 'PAID',
      paymentDate: '2026-03-01',
      paymentAmountCents: '25000000',
      writeOffAmountCents: '500000',
      writeOffDate: '2026-03-02',
      executionRemarks: '第一笔支付',
    },
    {
      contractFiscalYear: 2025,
      contractId: allowedContract,
      paymentStatusCode: 'ACCRUED',
      paymentAmountCents: '18000000',
      writeOffAmountCents: '0',
      executionRemarks: '第二笔计提',
    },
  ],
}])).items[0]
assert.equal(created.annualExpectedExpenditureCents, '43000000')
assert.deepEqual(created.contractDetails.map(detail => detail.includedInAnnualBudgetCents), ['24500000', '18000000'])
assert.ok(typeof created.id === 'string' && typeof created.version === 'string')
assert.ok(created.contractDetails.every(detail => typeof detail.id === 'string' && typeof detail.version === 'string'))
const refreshed = await budgetByName(editor, crossYearName)
assert.equal(refreshed.id, created.id)
assert.equal(refreshed.annualExpectedExpenditureCents, '43000000')
assert.deepEqual(refreshed.contractDetails.map(detail => detail.contractFiscalYear), [2025, 2025])
assert.deepEqual(refreshed.contractDetails.map(detail => detail.includedInAnnualBudgetCents), ['24500000', '18000000'])

// Replacing a link with an out-of-scope contract rejects the whole batch.
const hiddenBefore = await budgetById(editor, hiddenLinkProject)
assert.equal(hiddenBefore.contractDetails[0].contractDisplayStatus, 'LINKED_BUT_UNAVAILABLE')
assert.equal(hiddenBefore.contractDetails[0].contractNumber, null)
assert.equal(hiddenBefore.contractDetails[0].contractName, null)
const replacement = projectSnapshot(refreshed)
replacement.contractDetails[0] = {
  ...replacement.contractDetails[0], contractId: blockedContract, contractFiscalYear: 2025,
}
const failedHiddenName = `${hiddenBefore.projectName} 不应保存`
const denied = await saveBudgets(editor, [
  replacement,
  { ...projectSnapshot(hiddenBefore), projectName: failedHiddenName },
], 403)
assert.equal(denied.code, 'FORBIDDEN')
assert.equal((await budgetById(editor, refreshed.id)).contractDetails[0].contractId, allowedContract)
assert.equal((await budgetById(editor, hiddenLinkProject)).projectName, hiddenBefore.projectName)

// An unchanged invisible association remains writable as a delta and never leaks display fields.
const hiddenName = `${hiddenBefore.projectName} 已差量保存`
const hiddenSaved = (await saveBudgets(editor, [{
  ...projectSnapshot(hiddenBefore), projectName: hiddenName,
}])).items[0]
assert.equal(hiddenSaved.projectName, hiddenName)
assert.equal(hiddenSaved.contractDetails[0].contractId, blockedContract)
assert.equal(hiddenSaved.contractDetails[0].contractDisplayStatus, 'LINKED_BUT_UNAVAILABLE')
assert.equal(hiddenSaved.contractDetails[0].contractNumber, null)
assert.equal(hiddenSaved.contractDetails[0].contractName, null)

// Explicit LEGACY -> DETAIL conversion preserves old annual, project write-off and month facts.
const legacyBefore = await budgetById(editor, legacyProject)
assert.equal(legacyBefore.modelVersion, 'LEGACY')
assert.equal(legacyBefore.annualExpectedExpenditureCents, '12345678')
assert.equal(legacyBefore.writeOffAmountCents, '234567')
assert.equal(legacyBefore.legacyMonthlyDetails[0].monthCode, 'MONTH_03')
assert.equal(legacyBefore.legacyMonthlyDetails[0].plannedAmountCents, '345678')
const convertedInput = {
  ...projectSnapshot(legacyBefore, [{
    contractFiscalYear: 2025,
    contractId: allowedContract,
    paymentStatusCode: 'PAID',
    paymentDate: '2026-04-01',
    paymentAmountCents: '990000',
    writeOffAmountCents: '90000',
    writeOffDate: '2026-04-02',
    executionRemarks: '转换后明细',
  }]),
  modelVersion: 'DETAIL',
}
const converted = (await saveBudgets(editor, [convertedInput])).items[0]
assert.equal(converted.modelVersion, 'DETAIL')
assert.equal(converted.annualExpectedExpenditureCents, '990000')
assert.equal(converted.legacyAnnualExpectedExpenditureCents, '12345678')
assert.equal(converted.legacyProjectWriteOffCents, '234567')
assert.equal(converted.legacyMonthlyDetails[0].monthCode, 'MONTH_03')
assert.equal(converted.legacyMonthlyDetails[0].plannedAmountCents, '345678')
const convertedRefresh = await budgetById(editor, legacyProject)
assert.equal(convertedRefresh.legacyAnnualExpectedExpenditureCents, '12345678')
assert.equal(convertedRefresh.legacyProjectWriteOffCents, '234567')
assert.equal(convertedRefresh.legacyMonthlyDetails[0].id, 'e4000000-0000-4000-8000-000000000001')

// The open financial-rule item remains an explicit 422 with no project inserted.
const overageName = `${prefix} 核销超额不得保存`
const overage = await saveBudgets(editor, [{
  modelVersion: 'DETAIL', projectName: overageName,
  primaryCategoryCode: 'CAT_1_OPERATIONS',
  secondaryCategoryCode: 'CAT_1_1_INFORMATION_SYSTEM_OPERATIONS',
  departmentId: allowedDepartment,
  contractDetails: [{
    contractFiscalYear: 2025, contractId: allowedContract, paymentStatusCode: 'PAID',
    paymentAmountCents: '6000', writeOffAmountCents: '8000',
  }],
}], 422)
assert.equal(overage.code, 'BUDGET_WRITE_OFF_RULE_PENDING')
assert.ok(!(await budgetRows(editor)).some(row => row.projectName === overageName))

// A referenced 2025 contract cannot be deactivated through the normal contract page API.
const contract = await contractByNumber(contractEditor, 'G4-AUTH-2025')
const deactivation = await request('/contract-years/2025/sheet/clause-batch-save', {
  session: contractEditor,
  method: 'POST',
  key: randomUUID(),
  body: { items: [contractSnapshot(contract, { active: false })] },
  status: 409,
})
assert.equal(deactivation.data.code, 'CONTRACT_REFERENCED')
assert.equal((await contractByNumber(contractEditor, 'G4-AUTH-2025')).active, true)

console.log(JSON.stringify({
  crossYearProjectId: refreshed.id,
  crossYearProjectVersion: refreshed.version,
  crossYearDetailIds: refreshed.contractDetails.map(detail => detail.id),
  crossYearDetailVersions: refreshed.contractDetails.map(detail => detail.version),
  annualExpectedExpenditureCents: refreshed.annualExpectedExpenditureCents,
  includedInAnnualBudgetCents: refreshed.contractDetails.map(detail => detail.includedInAnnualBudgetCents),
  hiddenLinkProjectId: hiddenSaved.id,
  hiddenLinkStatus: hiddenSaved.contractDetails[0].contractDisplayStatus,
  convertedLegacyProjectId: convertedRefresh.id,
  legacyAnnualExpectedExpenditureCents: convertedRefresh.legacyAnnualExpectedExpenditureCents,
  legacyProjectWriteOffCents: convertedRefresh.legacyProjectWriteOffCents,
  legacyMonthlyDetailId: convertedRefresh.legacyMonthlyDetails[0].id,
  deactivationFailure: deactivation.data.code,
  overageFailure: overage.code,
}, null, 2))
