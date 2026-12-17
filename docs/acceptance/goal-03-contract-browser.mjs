import assert from 'node:assert/strict'
import { mkdir, readFile } from 'node:fs/promises'
import { createRequire } from 'node:module'
import { join } from 'node:path'

const require = createRequire(new URL('../../frontend/package.json', import.meta.url))
const { chromium } = createRequire(require.resolve('@playwright/test/package.json'))('playwright')
const [mode, envFile, output, contractNumber = 'G03-2026-001'] = process.argv.slice(2)
assert.ok(['main', 'reference', 'review', 'sorting', 'conflict'].includes(mode) && envFile && output)
const env = Object.fromEntries((await readFile(envFile, 'utf8')).split(/\r?\n/).filter(line => line.includes('=')).map(line => {
  const equals = line.indexOf('=')
  return [line.slice(0, equals), line.slice(equals + 1)]
}))
const contractName = '基础设施运维服务合同'
const baseURL = process.env.GOAL03_BASE_URL ?? 'http://127.0.0.1:15023'
const viewport = { width: 1440, height: 900 }
await mkdir(output, { recursive: true })
const browser = await chromium.launch({ channel: 'msedge', headless: true })
let page = await browser.newPage({ viewport, baseURL })
page.setDefaultTimeout(7000)
page.on('pageerror', error => console.error('页面异常', error.message))
const shot = (name, target = page) => target.screenshot({ path: join(output, name), animations: 'disabled' })
const byText = (name, target = page) => target.getByText(name, { exact: true })
const button = name => page.getByRole('button', { name, exact: true })
const dialog = () => page.getByRole('dialog')
const center = () => page.locator('.ag-center-cols-container')
const hScroll = () => page.locator('.ag-center-cols-viewport')
const storedOffsets = new Map()

async function scrollHorizontal(x) {
  await hScroll().evaluate((element, value) => { element.scrollLeft = value }, x)
  await page.evaluate(() => new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve))))
}

async function showColumn(column) {
  const header = page.locator(`.ag-header-cell[col-id="${column}"]`)
  async function fullyShown() {
    if (!(await header.count())) return false
    return header.evaluate(element => {
      const viewport = element.closest('.ag-header-viewport')?.getBoundingClientRect()
      const cell = element.getBoundingClientRect()
      return viewport && cell.left >= viewport.left - 1 && cell.right <= viewport.right + 1
    })
  }
  if (storedOffsets.has(column)) await scrollHorizontal(storedOffsets.get(column))
  if (await fullyShown()) return header
  await page.waitForFunction(() => {
    const bar = document.querySelector('.ag-center-cols-viewport')
    return !!bar && bar.scrollWidth > bar.clientWidth
  })
  const width = await hScroll().evaluate(element => element.scrollWidth - element.clientWidth)
  for (let x = 0; x <= width + 300; x += 300) {
    await scrollHorizontal(x)
    if (await fullyShown()) {
      storedOffsets.set(column, await hScroll().evaluate(element => element.scrollLeft))
      return header
    }
  }
  throw new Error(`未找到合同列 ${column}（滚动范围 ${width}）`)
}

const rowIds = async () => center().locator('[role="row"]').evaluateAll(rows => rows
  .sort((a, b) => Number(a.getAttribute('row-index')) - Number(b.getAttribute('row-index')))
  .map(row => row.getAttribute('row-id')))
const cell = (column, rowId) => center().locator(`[row-id="${rowId}"] [col-id="${column}"]`)
async function edit(column, rowId, value, kind = 'input') {
  await showColumn(column)
  await cell(column, rowId).dblclick()
  await applyEditor(value, kind)
}
async function applyEditor(value, kind) {
  await dialog().locator(kind)[kind === 'select' ? 'selectOption' : 'fill'](value)
  await button('确定').click()
  await dialog().waitFor({ state: 'hidden' })
}
async function openFilter(column) {
  const pinned = page.locator(`.ag-pinned-left-header [col-id="${column}"]`)
  const header = await pinned.count() ? pinned : await showColumn(column)
  await header.hover()
  await header.locator('.ag-header-cell-filter-button').click()
}
async function filterClause(text) {
  await openFilter('paymentClause')
  await page.getByRole('searchbox', { name: '搜索候选值' }).fill(text)
  await button('仅显示匹配项').click()
  await page.keyboard.press('Escape')
  await center().locator('[role="row"]').nth(1).waitFor({ state: 'hidden' })
}
async function save() {
  const completed = page.waitForResponse(response => response.url().endsWith('/sheet/clause-batch-save'))
  await page.getByTestId('sheet-save').click()
  const response = await completed
  assert.equal(response.status(), 200, JSON.stringify(await response.json()))
  await page.getByTestId('sheet-save').and(page.locator(':disabled')).waitFor()
  return (await response.json()).items[0]
}
async function login(role = 'CONTRACT') {
  await page.goto('/contract')
  await page.getByLabel('账号').fill(env[`E2E_${role}_USERNAME`])
  await page.getByLabel('密码').fill(env[`E2E_${role}_PASSWORD`])
  await button('登录').click()
  const nav = page.getByTestId('contract-sheet-navigation')
  await nav.waitFor()
  if (!page.url().endsWith('/contract')) await nav.click()
  await page.getByTestId('business-sheet').waitFor()
  await page.getByTestId('edit-grant-open').click()
  await page.getByTestId('edit-grant-password').fill(env[`E2E_${role}_PASSWORD`])
  await page.getByTestId('edit-grant-submit').click()
  await page.getByTestId('edit-grant-dialog').waitFor({ state: 'hidden' })
  await byText('编辑权限有效').waitFor()
}

async function verifyConflict(rowId, winningInput, winningCents, winningLabel) {
  const scoped = page
  await edit('clausePayableAmount', rowId, '245000.25')
  const other = await browser.newPage({ viewport, baseURL })
  page = other
  await login()
  await page.getByRole('searchbox', { name: '搜索当前整表' }).fill(contractNumber)
  await center().locator(`[row-id="${rowId}"]`).waitFor()
  await edit('clausePayableAmount', rowId, winningInput)
  const winner = await save()
  assert.equal(winner.executionLines.find(line => `${winner.id}:${line.id}` === rowId).clause.payableAmountCents, winningCents)
  page = scoped
  const conflictResponse = page.waitForResponse(response => response.url().endsWith('/sheet/clause-batch-save'))
  await page.getByTestId('sheet-save').click()
  assert.equal((await conflictResponse).status(), 409)
  const conflict = page.getByTestId('conflict-drawer').getByRole('row').filter({ hasText: '第二期 · 签收测试' })
  await conflict.getByText(winningLabel, { exact: true }).waitFor()
  await conflict.getByText('245,000.25 元', { exact: true }).waitFor()
  const box = await conflict.boundingBox()
  assert.ok(box && box.y >= 0 && box.y + box.height <= viewport.height, '冲突金额应自动滚动到可见区域')
  await shot('06-clause-conflict.png')
  console.log('PASS 两个真实会话冲突，自动定位并按同一条款显示两方金额')
}

async function review() {
  const departmentB = 'b2b00000-0000-4000-8000-000000000002'
  await page.getByText('暂无合同记录，开启编辑后点击').waitFor()
  await button('＋ 新增合同').click()
  await dialog().getByLabel('合同编号').fill(contractNumber)
  await dialog().getByLabel('合同名称').fill(contractName)
  await dialog().getByLabel('首条支付条款').fill('第一期 · 首条支付条款')
  const ownership = dialog().getByLabel('数据归属')
  assert.deepEqual((await ownership.locator('option').evaluateAll(options => options.map(option => option.value))).filter(Boolean), [
    'departmentId:a2a00000-0000-4000-8000-000000000001', `departmentId:${departmentB}`,
  ])
  await ownership.selectOption(`departmentId:${departmentB}`)
  await shot('01-scope-b.png')
  await button('添加到整表').click()
  const root = await save()
  assert.equal(root.departmentId, departmentB)
  assert.equal(root.businessGroupId, null)
  assert.equal(root.ownerId, null)
  assert.equal(root.details.requestDepartmentId, null)
  assert.equal(root.details.costDepartmentId, null)
  assert.equal(root.executionLines.length, 1)
  await page.reload()
  await page.getByText(contractNumber, { exact: true }).waitFor()
  await showColumn('actions')
  await button('删除本条款').click()
  await page.getByRole('alert').filter({ hasText: '至少保留一条支付条款' }).waitFor()
  await shot('02-last-clause.png')
  console.log('PASS A/B 部门真实账号选择 B，首次保存含首条条款，刷新后可见且末条受保护')

  await filterClause('第一期')
  await showColumn('actions')
  await button('＋新增支付条款').click()
  await dialog().getByRole('textbox', { name: '支付条款' }).waitFor()
  await page.getByText('已清除筛选并定位到新增支付条款。').waitFor()
  await center().locator('[role="row"]').nth(1).waitFor()
  const [fresh] = await rowIds()
  assert.notEqual(fresh, `${root.id}:${root.executionLines[0].id}`)
  await shot('03-filtered-add.png')
  await applyEditor('第二期 · 签收测试', 'textarea')
  await edit('taxIncluded', fresh, '100.00')
  await edit('taxExcluded', fresh, '90.00')
  const initialTax = await save()
  const second = initialTax.executionLines[0]
  assert.equal(initialTax.executionLines.length, 2)
  assert.equal(second.calculatedInputTaxAmountCents, '1000')
  const rowId = `${root.id}:${second.id}`
  await edit('taxIncluded', rowId, '')
  await edit('taxExcluded', rowId, '')
  await showColumn('inputTax')
  assert.equal((await cell('inputTax', rowId).innerText()).trim(), '')
  const cleared = await save()
  assert.equal(cleared.executionLines[0].inputTaxAmountCents, null)
  await page.reload()
  await center().locator('[role="row"]').nth(1).waitFor()
  await showColumn('inputTax')
  assert.equal((await cell('inputTax', rowId).innerText()).trim(), '')
  await shot('04-tax-cleared.png')
  console.log('PASS 筛选新增一次仅多一条，清税基后草稿、保存及刷新均无进项税')

  await edit('paymentDate', rowId, '2026-06-15')
  await edit('paymentDate', `${root.id}:${root.executionLines[0].id}`, '2026-03-01')
  const dated = await save()
  assert.equal(dated.departmentId, departmentB)
  await openFilter('paymentDate')
  await page.getByLabel('起始日期').fill('2026-06-01')
  await page.getByLabel('结束日期').fill('2026-06-30')
  await button('降序').click()
  await center().locator('[role="row"]').nth(1).waitFor({ state: 'hidden' })
  assert.deepEqual(await rowIds(), [rowId])
  await shot('05-date-interval.png')
  await page.keyboard.press('Escape')
  await button('清除').click()
  await center().locator('[role="row"]').nth(1).waitFor()
  assert.deepEqual(await rowIds(), dated.executionLines.map(line => `${root.id}:${line.id}`))
  console.log('PASS 日期区间、候选值与排序交互保留合同组和条款顺序')

  await verifyConflict(rowId, '255000.35', '25500035', '255,000.35 元')
}

try {
  await login(['review', 'sorting', 'conflict'].includes(mode) ? 'RESTRICTED' : process.env.GOAL03_MANAGER_ROLE ?? 'CONTRACT')
  if (mode === 'review') {
    await review()
  } else if (mode === 'conflict') {
    await page.getByRole('searchbox', { name: '搜索当前整表' }).fill(contractNumber)
    await filterClause('第二期')
    const [rowId] = await rowIds()
    assert.ok(rowId)
    await verifyConflict(rowId, '265000.45', '26500045', '265,000.45 元')
  } else if (mode === 'sorting') {
    await page.getByText(contractNumber, { exact: true }).first().waitFor()
    let before = await rowIds()
    let secondRootRow
    if (await page.getByText(`${contractNumber}-Z`, { exact: true }).count()) {
      assert.equal(before.length, 3)
      ;[secondRootRow, ...before] = before
    } else {
      assert.equal(before.length, 2)
      await button('＋ 新增合同').click()
      await dialog().getByLabel('合同编号').fill(`${contractNumber}-Z`)
      await dialog().getByLabel('合同名称').fill('排序验收合同')
      await dialog().getByLabel('数据归属').selectOption('departmentId:a2a00000-0000-4000-8000-000000000001')
      await button('添加到整表').click()
      const secondRoot = await save()
      secondRootRow = `${secondRoot.id}:${secondRoot.executionLines[0].id}`
    }
    await center().locator(`[row-id="${secondRootRow}"]`).waitFor()
    assert.deepEqual(await rowIds(), [secondRootRow, ...before])
    await openFilter('contractNumber')
    await button('升序').click()
    await page.waitForFunction((id) =>
      document.querySelector('.ag-center-cols-container [row-index="0"]')?.getAttribute('row-id') === id, before[0])
    assert.deepEqual(await rowIds(), [...before, secondRootRow])
    await shot('07-group-sort.png')
    await button('默认顺序').click()
    await page.waitForFunction((id) =>
      document.querySelector('.ag-center-cols-container [row-index="0"]')?.getAttribute('row-id') === id, secondRootRow)
    assert.deepEqual(await rowIds(), [secondRootRow, ...before])
    console.log('PASS 默认组序号倒序；合同号升序重排合同组且保留组内次序；默认顺序可恢复')
  } else if (mode === 'reference') {
    await page.getByRole('searchbox', { name: '搜索当前整表' }).fill(contractNumber)
    await showColumn('actions')
    await button('删除合同').click()
    await page.getByRole('alert').filter({ hasText: '预算明细（1）引用，无法删除' }).waitFor()
    await shot('07-reference-blocked.png')
    console.log('PASS 预算引用阻断删除')
    const yearHeader = await showColumn('year')
    await yearHeader.hover()
    await yearHeader.locator('.ag-header-cell-filter-button').click()
    const year = page.getByRole('checkbox', { name: '2026 年' })
    await year.uncheck()
    await center().locator('[role="row"]').first().waitFor({ state: 'hidden' })
    await year.check()
    await center().locator('[role="row"]').nth(3).waitFor()
    await page.keyboard.press('Escape')
    console.log('PASS 合同年度筛选及清除后回读四条')
  } else {
    await page.getByText('暂无合同记录，开启编辑后点击').waitFor()
    await shot('01-empty.png')
    await button('＋ 新增合同').click()
    await dialog().getByLabel('合同编号').fill(contractNumber)
    await dialog().getByLabel('合同名称').fill(contractName)
    await dialog().getByLabel('首条支付条款').fill('第 1 期 · 验收后支付')
    await shot('02-create.png')
    await button('添加到整表').click()
    const empty = await save()
    assert.equal(empty.contractNumber, contractNumber)
    assert.equal(empty.executionLines.length, 1)
    console.log('PASS 从空表新增并保存合同')
    for (let index = 2; index <= 4; index++) {
      await showColumn('actions')
      const before = await rowIds()
      await button('＋新增支付条款').click()
      await center().locator('[role="row"]').nth(index - 1).waitFor()
      const [first, ...others] = await rowIds()
      assert.ok(!before.includes(first))
      assert.deepEqual(others, before)
      const text = index === 2 ? '第二期 · 有服务范围说明\n签收后十个工作日付款，详见合同附件。' : `第 ${index} 期 · 验收后支付`
      await applyEditor(text, 'textarea')
      if (index === 2) {
        await edit('clausePayableAmount', first, '220000.02')
        await edit('taxIncluded', first, '100000.00')
        await edit('taxExcluded', first, '94339.62')
        await edit('paymentState', first, 'PAID', 'select')
        await edit('paymentDate', first, '2026-12-15')
        await edit('accrualStatus', first, 'ACCRUED', 'select')
      }
    }
    await showColumn('paymentClause')
    await shot('03-insert-top.png')
    const saved = await save()
    assert.equal(saved.executionLines.length, 4)
    console.log('PASS 首条加三次组首新增，保存四个稳定条款标识')
    const second = saved.executionLines.find(line => line.clause.text.startsWith('第二期'))
    assert.equal(second.calculatedInputTaxAmountCents, '566038')
    await showColumn('inputTax')
    await cell('inputTax', `${saved.id}:${second.id}`).getByText('5,660.38', { exact: true }).waitFor()
    for (const key of ['serial', 'contractNumber', 'name']) {
      await page.locator(`.ag-pinned-left-header [col-id="${key}"]`).waitFor()
    }
    await shot('04-frozen-tax.png')

    await filterClause('第二期')
    assert.deepEqual(await rowIds(), [`${saved.id}:${second.id}`])
    await edit('clausePayableAmount', `${saved.id}:${second.id}`, '245000.25')
    const updated = await save()
    const changed = updated.executionLines.find(line => line.id === second.id)
    assert.equal(changed.clause.payableAmountCents, '24500025')
    assert.deepEqual(updated.executionLines.filter(line => line.id !== second.id), saved.executionLines.filter(line => line.id !== second.id))
    console.log('PASS 筛选后只改第二期，其他条款和版本保持原值')
    await shot('05-filtered-edit.png')
    await page.reload()
    await page.getByTestId('business-sheet').waitFor()
    await center().locator('[role="row"]').nth(3).waitFor()
    assert.deepEqual(await rowIds(), updated.executionLines.map(line => `${saved.id}:${line.id}`))
    await showColumn('clausePayableAmount')
    await cell('clausePayableAmount', `${saved.id}:${second.id}`).getByText('245,000.25', { exact: true }).waitFor()
    await showColumn('paymentClause')
    await cell('paymentClause', `${saved.id}:${second.id}`).getByRole('button').click()
    assert.match(await dialog().locator('textarea').inputValue(), /签收后十个工作日付款，详见合同附件。/)
    await shot('08-clause-full-text.png')
    await button('取消').click()
    await showColumn('requestDepartment')
    await page.locator('.ag-cell[col-id="requestDepartment"]').getByRole('button', { name: '选择部门' }).click()
    await dialog().getByText('暂无可选部门。', { exact: false }).waitFor()
    await shot('06-department-empty.png')
    await button('关闭').click()
    await showColumn('costDepartment')
    await page.locator('.ag-cell[col-id="costDepartment"]').getByRole('button', { name: '选择部门' }).click()
    await dialog().getByRole('heading', { name: '费用归口部门' }).waitFor()
    await dialog().getByText('暂无可选部门。', { exact: false }).waitFor()
    await button('关闭').click()
    await scrollHorizontal(0)
    await shot('implementation-1440x900.png')
    const prototype = await browser.newPage({ viewport })
    await prototype.goto(new URL('../../doc/数据录入原型.html', import.meta.url).href)
    await prototype.locator('#navC').click()
    await shot('v21-1440x900.png', prototype)
    await showColumn('actions')
    await button('＋新增支付条款').click()
    await center().locator('[role="row"]').nth(4).waitFor()
    const [temporary] = await rowIds()
    await applyEditor('验证筛选后精确删除', 'textarea')
    const withExtra = await save()
    const extra = withExtra.executionLines.find(line => line.clause.text === '验证筛选后精确删除')
    assert.ok(extra)
    await filterClause('验证筛选后精确删除')
    assert.deepEqual(await rowIds(), [`${saved.id}:${extra.id}`])
    await showColumn('actions')
    await button('删除本条款').click()
    const removed = await save()
    assert.deepEqual(removed.executionLines, updated.executionLines)
    await page.reload()
    await center().locator('[role="row"]').nth(3).waitFor()
    assert.deepEqual(await rowIds(), updated.executionLines.map(line => `${saved.id}:${line.id}`))
    console.log('PASS 筛选后仅停用第五条测试条款，保留原四条及版本')
    console.log(JSON.stringify({ contractId: saved.id, clauseIds: updated.executionLines.map(line => line.id), modifiedClauseId: second.id }))
  }
} catch (error) {
  await shot(`failure-${mode}.png`).catch(() => undefined)
  throw error
} finally {
  await browser.close()
}
