import type { ContractOption } from './budgetApi'
import type { BudgetSheetRow } from './budgetColumns'
import type { BudgetContractDetail, BudgetProject } from '@/api/generated/types.gen'

export interface BudgetCategory {
  code: string
  labelRaw: string
}

export interface BudgetCategoryBranch {
  expense: BudgetCategory
  primary: BudgetCategory
  secondary: BudgetCategory | null
}

const FIXED_BUDGET_CATEGORY_BRANCHES: readonly BudgetCategoryBranch[] = [
  {
    expense: { code: 'EXPENSE_OPERATING', labelRaw: '费用性支出' },
    primary: { code: 'CAT_1_OPERATIONS', labelRaw: '1-运维费' },
    secondary: { code: 'CAT_1_1_INFORMATION_SYSTEM_OPERATIONS', labelRaw: '1.1-信息系统运维' },
  },
  {
    expense: { code: 'EXPENSE_OPERATING', labelRaw: '费用性支出' },
    primary: { code: 'CAT_1_OPERATIONS', labelRaw: '1-运维费' },
    secondary: { code: 'CAT_1_2_INFORMATION_SECURITY_OPERATIONS', labelRaw: '1.2-信息安全运维' },
  },
  {
    expense: { code: 'EXPENSE_OPERATING', labelRaw: '费用性支出' },
    primary: { code: 'CAT_1_OPERATIONS', labelRaw: '1-运维费' },
    secondary: { code: 'CAT_1_3_INFRASTRUCTURE_OPERATIONS', labelRaw: '1.3-基础设施运维' },
  },
  {
    expense: { code: 'EXPENSE_OPERATING', labelRaw: '费用性支出' },
    primary: { code: 'CAT_2_COMMUNICATION', labelRaw: '2-通讯费' },
    secondary: { code: 'CAT_2_1_DEDICATED_LINE', labelRaw: '2.1-专线' },
  },
  {
    expense: { code: 'EXPENSE_OPERATING', labelRaw: '费用性支出' },
    primary: { code: 'CAT_2_COMMUNICATION', labelRaw: '2-通讯费' },
    secondary: { code: 'CAT_2_2_LANDLINE_BROADBAND', labelRaw: '2.2-座机、宽带' },
  },
  {
    expense: { code: 'EXPENSE_OPERATING', labelRaw: '费用性支出' },
    primary: { code: 'CAT_2_COMMUNICATION', labelRaw: '2-通讯费' },
    secondary: { code: 'CAT_2_3_MOBILE_OFFICE_DATA', labelRaw: '2.3-移动办公流量费' },
  },
  {
    expense: { code: 'EXPENSE_OPERATING', labelRaw: '费用性支出' },
    primary: { code: 'CAT_3_MISCELLANEOUS', labelRaw: '3-公杂费' },
    secondary: { code: 'CAT_3_1_PRINTING_CONSUMABLES', labelRaw: '3.1-打印耗材' },
  },
  {
    expense: { code: 'EXPENSE_OPERATING', labelRaw: '费用性支出' },
    primary: { code: 'CAT_3_MISCELLANEOUS', labelRaw: '3-公杂费' },
    secondary: { code: 'CAT_3_2_LOW_VALUE_CONSUMABLES', labelRaw: '3.2-低值易耗品' },
  },
  {
    expense: { code: 'EXPENSE_CAPITAL', labelRaw: '资本性支出' },
    primary: { code: 'CAT_4_SYSTEM_CONSTRUCTION', labelRaw: '4-系统建设' },
    secondary: { code: 'CAT_4_1_DEVELOPMENT_TESTING_EXISTING', labelRaw: '4.1-开发测试（存量）' },
  },
  {
    expense: { code: 'EXPENSE_CAPITAL', labelRaw: '资本性支出' },
    primary: { code: 'CAT_4_SYSTEM_CONSTRUCTION', labelRaw: '4-系统建设' },
    secondary: { code: 'CAT_4_2_DEVELOPMENT_TESTING_NEW', labelRaw: '4.2-开发测试（新增）' },
  },
  {
    expense: { code: 'EXPENSE_CAPITAL', labelRaw: '资本性支出' },
    primary: { code: 'CAT_5_INFRASTRUCTURE_INTEGRATION', labelRaw: '5-基础设施集成建设' },
    secondary: null,
  },
  {
    expense: { code: 'EXPENSE_CAPITAL', labelRaw: '资本性支出' },
    primary: { code: 'CAT_6_STANDARD_SOFTWARE', labelRaw: '6-标准化软件' },
    secondary: null,
  },
  {
    expense: { code: 'EXPENSE_CAPITAL', labelRaw: '资本性支出' },
    primary: { code: 'CAT_7_OFFICE_EQUIPMENT', labelRaw: '7-办公设备' },
    secondary: null,
  },
]

const categoryKey = (primary: string, secondary: string | null | undefined) =>
  JSON.stringify([primary, secondary ?? null])
const fixedBranchByKey = new Map(FIXED_BUDGET_CATEGORY_BRANCHES.map((branch) => [
  categoryKey(branch.primary.code, branch.secondary?.code), branch,
]))
const fixedBranchBySecondary = new Map(FIXED_BUDGET_CATEGORY_BRANCHES.flatMap((branch) =>
  branch.secondary ? [[branch.secondary.code, branch] as const] : []))

function cloneBranch(branch: BudgetCategoryBranch): BudgetCategoryBranch {
  return {
    expense: { ...branch.expense },
    primary: { ...branch.primary },
    secondary: branch.secondary ? { ...branch.secondary } : null,
  }
}

/** V21 defines this directory as fixed product data, not an extensible business dictionary. */
export function fixedBudgetCategoryBranches(): BudgetCategoryBranch[] {
  return FIXED_BUDGET_CATEGORY_BRANCHES.map(cloneBranch)
}

function fixedRequestedBranches(branches: readonly BudgetCategoryBranch[]): BudgetCategoryBranch[] {
  const requested = new Set(branches.map((branch) => categoryKey(branch.primary.code, branch.secondary?.code)))
  return FIXED_BUDGET_CATEGORY_BRANCHES.filter((branch) => requested.has(categoryKey(branch.primary.code, branch.secondary?.code)))
    .map(cloneBranch)
}

export function normalizeBudgetProjectCategories<
  T extends { primaryCategoryCode: string; secondaryCategoryCode?: string | null },
>(projects: readonly T[]): T[] {
  return projects.flatMap((project) => {
    const exact = fixedBranchByKey.get(categoryKey(project.primaryCategoryCode, project.secondaryCategoryCode))
    if (exact) return [{ ...project }]

    // Some early isolated fixtures stored a secondary code in the primary field. The code itself
    // identifies one unambiguous V21 branch, so it can be displayed and saved under that branch.
    const misplaced = project.secondaryCategoryCode == null
      ? fixedBranchBySecondary.get(project.primaryCategoryCode)
      : undefined
    if (!misplaced?.secondary) return []
    return [{
      ...project,
      primaryCategoryCode: misplaced.primary.code,
      secondaryCategoryCode: misplaced.secondary.code,
    }]
  })
}

export type BudgetGridRow = Partial<BudgetSheetRow> & {
  id: string
  version: string
  sourceId: string | null
  expenseKey: string
  primaryKey: string
  secondaryKey: string
  expenseLabel: string
  primaryLabel: string
  secondaryLabel: string
  addAt?: 'primary' | 'secondary'
  contractNumber?: string
  contractName?: string
}

type PlaceholderMoneyField =
  | 'annualExpectedExpenditureCents'
  | 'quarterOneTotalCents'
  | 'quarterTwoTotalCents'
  | 'quarterThreeTotalCents'
  | 'quarterFourTotalCents'
  | 'actualPaymentSummary'

export type BudgetDetailGridRow = Omit<
  BudgetProject,
  'contractDetails' | 'monthlyDetails' | 'legacyMonthlyDetails' | PlaceholderMoneyField
> &
  Partial<Pick<BudgetProject, PlaceholderMoneyField>> &
  Partial<Omit<BudgetContractDetail, 'id' | 'version' | 'active'>> & {
    id: string
    sourceId: string | null
    detailId: string | null
    detailVersion: string | null
    detailActive: boolean | null
    expenseKey: string
    primaryKey: string
    secondaryKey: string
    expenseLabel: string
    primaryLabel: string
    secondaryLabel: string
    addProject?: boolean
    addProjectAt?: 'primary' | 'secondary'
    addDetail?: boolean
    rowEditable: boolean
  }

export async function listBudgetCategoryBranches(_year: number, signal: AbortSignal): Promise<BudgetCategoryBranch[]> {
  if (signal.aborted) throw new Error('预算分类目录读取已取消。')
  return fixedBudgetCategoryBranches()
}

export function buildBudgetGridRows(
  branches: readonly BudgetCategoryBranch[],
  projects: readonly BudgetSheetRow[],
  options: readonly ContractOption[],
): BudgetGridRow[] {
  const rows: BudgetGridRow[] = []
  const byCategory = new Map<string, BudgetSheetRow[]>()
  const contracts = new Map(options.map((option) => [option.id, option]))
  for (const project of normalizeBudgetProjectCategories(projects)) {
    const key = categoryKey(project.primaryCategoryCode, project.secondaryCategoryCode)
    const group = byCategory.get(key) ?? []
    group.push(project)
    byCategory.set(key, group)
  }

  function append(branch: BudgetCategoryBranch, group: readonly BudgetSheetRow[], showAdd: boolean): void {
    const addAt = showAdd ? branch.secondary ? 'secondary' : 'primary' : undefined
    const category = {
      expenseKey: branch.expense.code, primaryKey: branch.primary.code, secondaryKey: branch.secondary?.code ?? '',
      expenseLabel: branch.expense.labelRaw, primaryLabel: branch.primary.labelRaw, secondaryLabel: branch.secondary?.labelRaw ?? '—',
    }
    for (const project of group) {
      const details = project.monthlyDetails.filter((detail) => detail.active)
      for (const detail of details.length ? details : [null]) {
        const contract = detail && contracts.get(detail.contractId)
        rows.push({
          ...project, ...category, id: detail ? `${project.id}:${detail.id}` : project.id, sourceId: project.id, addAt,
          contractNumber: contract?.contractNumber || (detail?.contractId ? '已关联（信息暂不可用）' : undefined),
          contractName: contract ? contract.name : undefined,
        })
      }
    }
    if (!group.length) {
      rows.push({
        ...category, id: `category:${branch.primary.code}:${branch.secondary?.code ?? ''}`,
        sourceId: null, version: '', projectName: '待新增项目', addAt,
      })
    }
  }

  for (const branch of fixedRequestedBranches(branches)) {
    const group = byCategory.get(categoryKey(branch.primary.code, branch.secondary?.code ?? null)) ?? []
    append(branch, group, true)
  }
  return rows
}

/**
 * Turns DETAIL aggregates into one grid row per active contract detail. Project-only rows are
 * retained as insertion anchors; fixed category branches are retained even when an entire year is
 * empty. The row id deliberately remains the detail id so edits can never alias sibling details.
 */
function centsValue(value: string | null | undefined): bigint {
  if (value == null || value === '') return 0n
  try { return BigInt(value) } catch { return 0n }
}

/** 本年度预计支出 = 一季度 + 二季度 + 三季度 + 四季度（本地实时计算，保存后仍以服务器公式为准）。 */
function quarterSumCents(...quarters: Array<string | null | undefined>): string {
  return quarters.reduce((sum, value) => sum + centsValue(value), 0n).toString()
}

/** 纳入当年预算金额 = 支付金额（含税） − 核销金额（本地实时计算，保存后仍以服务器公式为准）。 */
function includedCents(payment: string | null | undefined, writeOff: string | null | undefined): string {
  return (centsValue(payment) - centsValue(writeOff)).toString()
}

/** 支付金额（不含税） = 支付金额（含税） − 税额；无含税金额时留空。 */
function excludingTaxCents(payment: string | null | undefined, tax: string | null | undefined): string | null {
  if (payment == null || payment === '') return null
  const value = centsValue(payment) - centsValue(tax)
  return (value < 0n ? 0n : value).toString()
}

export function buildBudgetDetailGridRows(
  branches: readonly BudgetCategoryBranch[],
  projects: readonly BudgetProject[],
): BudgetDetailGridRow[] {
  const rows: BudgetDetailGridRow[] = []
  const byCategory = new Map<string, BudgetProject[]>()

  for (const project of normalizeBudgetProjectCategories(projects)) {
    if (!project.active) continue
    const key = categoryKey(project.primaryCategoryCode, project.secondaryCategoryCode)
    const group = byCategory.get(key) ?? []
    group.push(project)
    byCategory.set(key, group)
  }

  function append(branch: BudgetCategoryBranch, group: readonly BudgetProject[], allowInsert: boolean): void {
    const branchStart = rows.length
    const category = {
      expenseKey: branch.expense.code,
      primaryKey: branch.primary.code,
      secondaryKey: branch.secondary?.code ?? '',
      expenseLabel: branch.expense.labelRaw,
      primaryLabel: branch.primary.labelRaw,
      secondaryLabel: branch.secondary?.labelRaw ?? '—',
    }

    for (const project of group) {
      const details = project.contractDetails.filter((detail) => detail.active)
      const isDetailModel = project.modelVersion === 'DETAIL'
      const annualExpected = isDetailModel
        ? quarterSumCents(project.quarterOneTotalCents, project.quarterTwoTotalCents,
            project.quarterThreeTotalCents, project.quarterFourTotalCents)
        : project.annualExpectedExpenditureCents
      if (details.length === 0) {
        rows.push({
          ...project,
          ...category,
          id: `project:${project.id}`,
          sourceId: project.id,
          detailId: null,
          detailVersion: null,
          detailActive: null,
          annualExpectedExpenditureCents: annualExpected,
          addDetail: allowInsert && project.modelVersion === 'DETAIL',
          rowEditable: project.modelVersion === 'DETAIL',
        })
        continue
      }
      for (const [detailIndex, detail] of details.entries()) {
        const unavailable = detail.contractDisplayStatus === 'LINKED_BUT_UNAVAILABLE'
        rows.push({
          ...project,
          ...detail,
          ...category,
          id: detail.id,
          sourceId: project.id,
          detailId: detail.id,
          detailVersion: detail.version,
          detailActive: detail.active,
          contractNumber: unavailable ? '已关联（信息暂不可用）' : detail.contractNumber,
          contractName: unavailable ? '已关联（信息暂不可用）' : detail.contractName,
          annualExpectedExpenditureCents: annualExpected,
          includedInAnnualBudgetCents: includedCents(detail.paymentAmountCents, detail.writeOffAmountCents),
          paymentAmountExcludingTaxCents: excludingTaxCents(detail.paymentAmountCents, detail.taxAmountCents),
          addDetail: allowInsert && project.modelVersion === 'DETAIL' && detailIndex === 0,
          rowEditable: project.modelVersion === 'DETAIL',
        })
      }
    }

    if (group.length === 0) {
      rows.push({
        ...category,
        id: `category:${branch.primary.code}:${branch.secondary?.code ?? ''}`,
        sourceId: null,
        detailId: null,
        detailVersion: null,
        detailActive: null,
        addProject: allowInsert,
        addProjectAt: branch.secondary ? 'secondary' : 'primary',
        rowEditable: false,
        year: 0,
        modelVersion: 'DETAIL',
        projectName: '待新增项目',
        primaryCategoryCode: branch.primary.code,
        secondaryCategoryCode: branch.secondary?.code ?? null,
        active: true,
        version: '',
      })
    } else if (allowInsert && rows[branchStart]) {
      rows[branchStart].addProject = true
      rows[branchStart].addProjectAt = branch.secondary ? 'secondary' : 'primary'
    }
  }

  for (const branch of fixedRequestedBranches(branches)) {
    append(branch, byCategory.get(categoryKey(branch.primary.code, branch.secondary?.code)) ?? [], true)
  }
  return rows
}
