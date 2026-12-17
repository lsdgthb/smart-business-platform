import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'

// Run from the isolated acceptance network with the e2e fixture env file.
const base = 'http://backend:8080'
const prefix = `G2-${randomUUID().slice(0, 8).toUpperCase()}`
const [allowedDepartment, blockedDepartment] = [
  'a2a00000-0000-4000-8000-000000000001',
  'b2b00000-0000-4000-8000-000000000002',
]

async function request(path, { session, method = 'GET', body, key, status = 200 } = {}) {
  const headers = new Headers()
  if (body !== undefined) headers.set('Content-Type', 'application/json')
  if (key) headers.set('Idempotency-Key', key)
  if (session) {
    headers.set('Cookie', session.cookies.join('; '))
    headers.set(session.headerName, session.token)
  }
  const response = await fetch(base + '/api/v1' + path, { method, headers, body: JSON.stringify(body) })
  const data = await response.json()
  const context = `${method} ${path}: ${JSON.stringify(data)}`
  if (Array.isArray(status)) assert.ok(status.includes(response.status), context)
  else assert.equal(response.status, status, context)
  return { data, status: response.status, cookies: response.headers.getSetCookie().map(cookie => cookie.split(';', 1)[0]) }
}

async function login(role, grant = false) {
  const username = process.env[`E2E_${role}_USERNAME`]
  const password = process.env[`E2E_${role}_PASSWORD`]
  assert.ok(username && password, `Missing ${role} fixture credentials`)
  const csrf = await request('/auth/csrf')
  const session = { ...csrf.data, cookies: csrf.cookies }
  const authenticated = await request('/auth/login', { session, method: 'POST', body: { username, password } })
  session.cookies.push(...authenticated.cookies.filter(cookie => cookie.startsWith('SESSION=')))
  if (grant) await request('/auth/edit-grant', { session, method: 'POST', body: { password } })
  return session
}

const query = async (session, body, status = 200) =>
  (await request('/contracts/sheet/query', { session, method: 'POST', body, status })).data
const save = async (session, year, item, { status = 200, key = randomUUID(), legacy = false } = {}) =>
  (await request(`/contract-years/${year}/sheet/${legacy ? '' : 'clause-'}batch-save`, {
    session, key, method: 'POST', body: { items: [item] }, status,
  })).data
const yearAction = async (session, path, body) =>
  (await request(`/admin/fiscal-years${path}`, { session, key: randomUUID(), method: 'POST',
    body, status: path ? 200 : 201 })).data
const contract = (suffix, fields = {}) => ({
  contractNumber: `${prefix}-${suffix}`, name: `${prefix} 推荐合同 ${suffix}`,
  departmentId: allowedDepartment, executionLines: [], ...fields,
})
const snapshot = (row, executionLines) => {
  const {
    year, groupSerial, referenceCounts, legacyFinancialReview, payableAmountCents, accrualStatusCode,
    lastYearAccrualCents, currentYearAccrualCents, currentYearBudgetCents, writeOffAmountCents, ...root
  } = row
  return { ...root, executionLines }
}
const clauseSnapshot = ({ id, version, sortOrder, active, taxIncludedAmountCents, taxExcludedAmountCents, clause }) =>
  ({ id, version, sortOrder, active, taxIncludedAmountCents, taxExcludedAmountCents, clause })
const read = async (session, number) => {
  const result = await query(session, { search: number })
  assert.equal(result.items.length, 1)
  return result.items[0]
}
const firstItem = (result) => result.items[0]

async function verifyReview(editor, budget, only) {
  const historicalNumber = 'E2E-CONTRACT-2026'
  const monthlyDetailId = 'a2a00000-0000-4000-8000-000000000065'
  async function load(index) {
    const root = await read(editor, historicalNumber)
    return { root, line: root.executionLines[index] }
  }
  const legacyRead = async () => firstItem((await request('/contract-years/2026/sheet/query', {
    session: editor, method: 'POST', body: { filters: [{ field: 'contractNumber', operator: 'EQ', value: historicalNumber }] },
  })).data)
  const edit = (root, line, fields, clauseFields, options) => save(editor, 2026, snapshot(root, [{
    ...clauseSnapshot(line), ...fields, clause: { ...line.clause, ...clauseFields },
  }]), options)
  const allocate = (line, amount, status = 200, fields = {}) => request('/budget-years/2026/payment-allocations', {
    session: budget, method: 'POST', key: randomUUID(), status,
    body: { monthlyDetailId, executionLineId: line.id, allocationAmountCents: amount, ...fields },
  })
  const tests = {
    '新条款清空计税金额后清空进项税': async () => {
      const row = firstItem(await save(editor, 2026, contract('RESET-INPUT-TAX', { executionLines: [{
        sortOrder: 1, taxIncludedAmountCents: '10000', taxExcludedAmountCents: '9000', clause: { text: '税额清空测试' },
      }] })))
      assert.equal(row.executionLines[0].inputTaxAmountCents, '1000')
      const saved = firstItem(await edit(row, row.executionLines[0],
        { taxIncludedAmountCents: null, taxExcludedAmountCents: null }, {}))
      assert.equal(saved.executionLines[0].inputTaxAmountCents, null)
      assert.equal(saved.executionLines[0].calculatedInputTaxAmountCents, null)
      assert.deepEqual(await read(editor, row.contractNumber), saved)
    },
    '正文编辑保留历史进项税': async () => {
      const { root, line } = await load(0)
      assert.equal(line.inputTaxAmountCents, '600')
      assert.equal(line.taxIncludedAmountCents, null)
      assert.equal(line.taxExcludedAmountCents, null)
      await edit(root, line, {}, { text: '只更正历史条款正文' })
      const current = (await load(0)).line
      assert.equal(current.clause.text, '只更正历史条款正文')
      assert.equal(current.inputTaxAmountCents, '600')
      assert.equal(current.calculatedInputTaxAmountCents, null)
      assert.deepEqual((await legacyRead()).executionLines[0], current)
    },
    '日期更正保留实际支付': async () => {
      const { root, line } = await load(1)
      assert.equal(line.paymentAmountCents, '8000')
      assert.equal(line.taxIncludedAmountCents, '10000')
      await edit(root, line, {}, { paymentDate: '2026-03-12' })
      const current = (await load(1)).line
      assert.equal(current.actualPaymentDate, '2026-03-12')
      assert.equal(current.paymentAmountCents, '8000')
      assert.deepEqual((await legacyRead()).executionLines[1], current)
      assert.equal((await allocate(current, '7900')).data.remainingUnallocatedCents, '100')
    },
    '已分摊付款的金额和状态约束': async () => {
      const { root, line } = await load(2)
      assert.equal((await allocate(line, '8000')).data.remainingUnallocatedCents, '2000')
      const rejected = await edit(root, line, { taxIncludedAmountCents: '6000' }, {}, { status: 422 })
      assert.equal(rejected.code, 'PAYMENT_ALLOCATION_EXCEEDS_PAID_AMOUNT')
      assert.deepEqual((await load(2)).line, line)
      await edit(root, line, { taxIncludedAmountCents: '8000' }, {})
      const current = await load(2)
      assert.equal(current.line.paymentAmountCents, '8000')
      const unpaid = await edit(current.root, current.line, {}, { paymentStatus: 'ACCRUED', paymentDate: null }, { status: 422 })
      assert.equal(unpaid.code, 'PAYMENT_ALLOCATION_REQUIRES_PAID_SOURCE')
      assert.deepEqual((await load(2)).line, current.line)
    },
    '付款降低和新增分摊并发': async () => {
      const initial = (await load(3)).line
      await allocate(initial, '7000')
      let edits = 0
      let allocations = 0
      for (let i = 0; i < 8; i++) {
        const { root, line } = await load(3)
        const editPayment = () => request('/contract-years/2026/sheet/clause-batch-save', {
          session: editor, method: 'POST', key: randomUUID(), status: [200, 422], body: { items: [snapshot(root, [{
            ...clauseSnapshot(line), taxIncludedAmountCents: '7000',
          }])] },
        })
        const addAllocation = () => allocate(line, '2000', [200, 422])
        const [edited, allocated] = await Promise.all(i % 2
          ? [editPayment(), addAllocation()]
          : [addAllocation(), editPayment()].reverse())
        assert.equal(Number(edited.status === 200) + Number(allocated.status === 200), 1)
        const current = await load(3)
        if (allocated.status === 200) {
          allocations++
          assert.equal(edited.data.code, 'PAYMENT_ALLOCATION_EXCEEDS_PAID_AMOUNT')
          assert.equal(current.line.paymentAmountCents, '10000')
          assert.equal(allocated.data.remainingUnallocatedCents, '1000')
          await allocate(line, '2000', 200, { id: allocated.data.id, version: allocated.data.version, active: false })
        } else {
          edits++
          assert.equal(allocated.data.code, 'PAYMENT_ALLOCATION_EXCEEDS_PAID_AMOUNT')
          assert.equal(current.line.paymentAmountCents, '7000')
          await edit(current.root, current.line, { taxIncludedAmountCents: '10000' }, {})
        }
      }
      console.log(`并发成功方分布：付款编辑 ${edits} 次，新增分摊 ${allocations} 次`)
    },
    '列筛选百分号与下划线按字面匹配': async () => {
      const matching = firstItem(await save(editor, 2026, contract('LITERAL-5%_A', { name: `${prefix} 5%_A` })))
      await save(editor, 2026, contract('LITERAL-5XYA', { name: `${prefix} 5XYA` }))
      for (const field of ['name', 'contractNumber']) {
        for (const value of ['5%', '_A']) {
          const result = await query(editor, { search: prefix, filters: [{ field, operator: 'CONTAINS', value }] })
          assert.deepEqual(result.items.map(row => row.id), [matching.id])
        }
      }
    },
    '年度 EQ 与 IN 的值形状': async () => {
      for (const [operator, value] of [['EQ', ['2026']], ['EQ', ['2026', '2027']], ['IN', '2026']]) {
        await query(editor, { filters: [{ field: 'year', operator, value }] }, 422)
      }
      for (const [operator, value] of [['EQ', '2026'], ['IN', ['2026', '2027']]]) {
        const page = await query(editor, { search: historicalNumber, filters: [{ field: 'year', operator, value }] })
        assert.equal(page.items.length, 1)
        assert.equal(page.items[0].year, 2026)
      }
    },
  }
  for (const [name, test] of Object.entries(tests)) {
    if (only && !name.includes(only)) continue
    try {
      await test()
      console.log(`PASS ${name}`)
    } catch (error) {
      process.exitCode = 1
      console.error(`FAIL ${name}`, error)
    }
  }
}

const editor = await login('CONTRACT', true)
if (process.argv[2] === '--review') {
  await verifyReview(editor, await login('BUDGET', true), process.argv[3])
  process.exit(process.exitCode ?? 0)
}
const noGrant = await login('CONTRACT')
const restricted = await login('RESTRICTED')
const budget = await login('BUDGET')
const testYear = Number(process.argv[2] ?? 2027)
const year = await yearAction(editor, '', { year: testYear })
assert.equal(year.status, 'OPEN')

assert.equal((await save(noGrant, 2026, contract('NO-GRANT'), { status: 403 })).code, 'EDIT_GRANT_REQUIRED')
await save(budget, 2026, contract('NO-PERMISSION'), { status: 403 })

const historical = contract('HISTORY', {
  payableAmountCents: '90000099', currentYearAccrualCents: '12000001', totalAmountCents: '91000000',
  counterparty: '历史厂商', signedDate: '2026-12-20', expirationDate: '2028-01-01',
})
const legacy = firstItem(await save(editor, 2026, historical, { legacy: true }))
const clause = (ordinal, payable, fields = {}) => ({
  sortOrder: ordinal * 10, taxIncludedAmountCents: '10000', taxExcludedAmountCents: '9000',
  clause: { text: `第 ${ordinal} 期`, payableAmountCents: payable, ...fields },
})
const saveKey = randomUUID()
const createClauses = {
  ...snapshot(legacy, [
    clause(3, '33000003', { accrualStatus: 'ACCRUED', accrualAmountCents: '300', accrualDate: '2027-01-01',
      paymentStatus: 'ACCRUED', paymentDate: '2027-01-02' }),
    clause(1, '10000001', { paymentStatus: 'PAID', paymentDate: '2027-04-03' }),
    { ...clause(4, '44000004'), taxExcludedAmountCents: '10001' },
    clause(2, '22000002', { paymentStatus: 'NOT_REQUIRED' }),
  ]),
  details: {
    vendorGroupName: '厂商集团', projectOwnerName: '项目负责人', handlerName: '经办人', signatoryName: '签署人',
    originalCopyCount: 2, exposureAmountCents: '90100000', executedExposureAmountCents: '10000000',
    requestDepartmentId: allowedDepartment, costDepartmentId: blockedDepartment, remarks: '验收备注',
  },
}
const before = firstItem(await save(editor, 2026, createClauses, { key: saveKey }))
assert.deepEqual(firstItem(await save(editor, 2026, createClauses, { key: saveKey })), before)
assert.deepEqual(await read(editor, historical.contractNumber), before)
assert.deepEqual(before.executionLines.map(line => line.sortOrder), [10, 20, 30, 40])
assert.deepEqual(before.executionLines.map(line => line.clause.payableAmountCents),
  ['10000001', '22000002', '33000003', '44000004'])
assert.equal(new Set(before.executionLines.map(line => line.id)).size, 4)
assert.ok(before.executionLines.every(line => typeof line.version === 'string'))
assert.equal(before.groupSerial, legacy.groupSerial)
assert.equal(before.details.signatoryName, '签署人')
assert.equal(before.executionLines[0].calculatedInputTaxAmountCents, '1000')
assert.equal(before.executionLines[0].paymentAmountCents, '10000')
assert.equal(before.executionLines[2].clause.accrualDate, '2027-01-01')
assert.equal(before.executionLines[2].clause.paymentDate, '2027-01-02')
assert.equal(before.executionLines[3].calculatedInputTaxAmountCents, '-1')
assert.equal(before.legacyFinancialReview.source, 'CONTRACT_ROOT')
assert.equal(before.legacyFinancialReview.status, 'NEEDS_REVIEW')
assert.equal(before.legacyFinancialReview.payableAmountCents, '90000099')

const second = clauseSnapshot(before.executionLines[1])
const editSecond = snapshot(before, [{ ...second, clause: { ...second.clause, payableAmountCents: '24500025' } }])
const after = firstItem(await save(editor, 2026, editSecond))
assert.deepEqual(await read(editor, historical.contractNumber), after)
assert.deepEqual(snapshot(after, []), { ...snapshot(before, []), version: after.version })
assert.deepEqual(after.legacyFinancialReview, before.legacyFinancialReview)
assert.equal(after.payableAmountCents, '90000099')
for (const i of [0, 2, 3]) assert.deepEqual(after.executionLines[i], before.executionLines[i])
assert.equal(after.executionLines[1].id, second.id)
assert.notEqual(after.executionLines[1].version, second.version)
assert.equal(after.executionLines[1].clause.payableAmountCents, '24500025')
assert.equal((await save(editor, 2026, editSecond, { status: 409 })).code, 'OPTIMISTIC_LOCK_CONFLICT')
assert.equal((await save(editor, 2026, snapshot(after, [second]), { status: 409 })).code, 'OPTIMISTIC_LOCK_CONFLICT')
assert.equal((await save(editor, testYear, snapshot(after, []), { status: 422 })).code, 'CONTRACT_NOT_FOUND')
await save(editor, 2026, { ...snapshot(after, []), version: Number(after.version) }, { status: 422 })

const other = firstItem(await save(editor, testYear, contract('OTHER-YEAR', {
  executionLines: [clause(1, '1000')], details: { originalCopyCount: 0, remarks: '跨年回读' },
})))
assert.deepEqual(await read(editor, other.contractNumber), other)
const outside = firstItem(await save(editor, testYear, contract('OUTSIDE-SCOPE', { departmentId: blockedDepartment })))
const inactive = firstItem(await save(editor, testYear, contract('INACTIVE', { active: false })))
const pending = firstItem(await save(editor, testYear, contract('PENDING', { contractStatusCode: 'PENDING' })))
const seen = []
let cursor
do {
  const page = await query(restricted, { search: prefix, limit: 1, cursor })
  seen.push(...page.items.map(row => row.id))
  cursor = page.page.nextCursor
} while (cursor)
assert.deepEqual(seen, [pending.id, inactive.id, other.id, before.id])
assert.ok(!seen.includes(outside.id))
const pageByYear = await query(restricted, { search: '推荐合同 ' + 'OTHER-YEAR', year: testYear })
assert.deepEqual(pageByYear.items.map(row => row.id), [other.id])
const multiYear = await query(restricted, { search: prefix,
  filters: [{ field: 'year', operator: 'IN', value: ['2026', String(testYear), '2099'] }] })
assert.deepEqual(multiYear.items.map(row => row.id), seen)
const columnYear = await query(restricted, { search: prefix,
  filters: [{ field: 'year', operator: 'EQ', value: String(testYear) }] })
assert.deepEqual(columnYear.items.map(row => row.id), [pending.id, inactive.id, other.id])
await query(restricted, { filters: [{ field: 'year', operator: 'IN', value: ['26'] }] }, 422)
assert.deepEqual((await query(restricted, { search: historical.contractNumber.toLowerCase(), year: testYear })).items, [])
await query(budget, {}, 403)
const candidates = (await request(`/contracts/options?search=${prefix}`, { session: restricted })).data
assert.deepEqual(candidates.items.map(row => row.id), [other.id, before.id])
const budgetCandidates = (await request(`/contracts/options?search=${prefix}&year=${testYear}`, { session: budget })).data
assert.deepEqual(budgetCandidates.items.map(row => row.id), [outside.id, other.id])

const invalidPaid = { sortOrder: 1, clause: { paymentStatus: 'PAID', paymentDate: '2026-12-30' } }
const rolledBack = contract('ROLLBACK', { executionLines: [invalidPaid] })
assert.equal((await save(editor, 2026, rolledBack, { status: 422 })).code, 'CONTRACT_PAID_AMOUNT_REQUIRED')
assert.deepEqual((await query(editor, { search: rolledBack.contractNumber })).items, [])
const launches = Array.from({ length: 8 }, (_, i) => save(editor, i % 2 ? testYear : 2026, contract(`CONCURRENT-${i}`)))
const concurrent = (await Promise.all(launches)).map(firstItem)
const serials = concurrent.map(row => row.groupSerial)
assert.ok(serials.every(serial => typeof serial === 'string' && BigInt(serial) > BigInt(pending.groupSerial)))
assert.equal(new Set(serials).size, concurrent.length)
const persisted = await query(editor, { search: prefix + '-CONCURRENT' })
assert.deepEqual(persisted.items.map(row => row.groupSerial),
  Array.from({ length: 8 }, (_, i) => String(BigInt(pending.groupSerial) + BigInt(8 - i))))
const later = firstItem(await save(editor, 2026, contract('AFTER-CONCURRENT')))
assert.equal(BigInt(later.groupSerial), BigInt(persisted.items[0].groupSerial) + 1n)

const closedYear = await yearAction(editor, `/${testYear}/close`, { version: year.version })
assert.equal(closedYear.status, 'CLOSED')
const closed = await save(editor, testYear, snapshot(other, [clauseSnapshot(other.executionLines[0])]), { status: 409 })
assert.equal(closed.code, 'FISCAL_YEAR_NOT_WRITABLE')
assert.equal((await save(editor, testYear, contract('AFTER-CLOSE'), { status: 409 })).code, 'FISCAL_YEAR_NOT_WRITABLE')
assert.deepEqual(await read(editor, other.contractNumber), other)
console.log(JSON.stringify({
  contractId: before.id, groupSerial: before.groupSerial,
  clauseIds: before.executionLines.map(line => line.id), orders: before.executionLines.map(line => line.sortOrder),
  payableBefore: before.executionLines.map(line => line.clause.payableAmountCents),
  payableAfter: after.executionLines.map(line => line.clause.payableAmountCents),
  legacyPayableBefore: before.payableAmountCents, legacyPayableAfter: after.payableAmountCents,
  legacyAccrualBefore: before.currentYearAccrualCents, legacyAccrualAfter: after.currentYearAccrualCents,
  scopedIds: seen, budgetCandidateIds: candidates.items.map(row => row.id),
  concurrentSerials: persisted.items.map(row => row.groupSerial), nextSerial: later.groupSerial,
  concurrentYears: [...new Set(concurrent.map(row => row.year))].sort(),
  closedYear: testYear, closedWriteFailure: closed.code,
}, null, 2))
