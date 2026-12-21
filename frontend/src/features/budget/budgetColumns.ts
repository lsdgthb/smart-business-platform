import type { ColDef, SpanRowsParams, ValueFormatterParams } from 'ag-grid-community'

import MoneyCellEditor from '@/components/business-sheet/MoneyCellEditor.vue'
import DateRangeFilter from '@/components/business-sheet/DateRangeFilter.vue'
import { formatYuanAmount } from '@/utils/money'
import type { BudgetProject } from './budgetApi'
import BudgetCategoryCell from './BudgetCategoryCell.vue'
import BudgetContractCell from './BudgetContractCell.vue'
import BudgetActionCell from './BudgetActionCell.vue'
import type { BudgetGridRow } from './budgetRows'
import type { BudgetDetailGridRow } from './budgetRows'

export type BudgetSheetRow = BudgetProject & {
  /** Display-only fallback: the current OpenAPI contract exposes two category levels only. */
  expenseCategoryCode: string
  /** Allocation-derived, never serialized in a budget project save. */
  actualPaymentCents: string
}

function moneyFormatter(params: ValueFormatterParams<BudgetGridRow, string | null>): string {
  return params.value == null ? '' : formatYuanAmount(params.value)
}

type Column = ColDef<BudgetGridRow>
const categorySpan = (...keys: ('expenseKey' | 'primaryKey' | 'secondaryKey')[]) =>
  ({ nodeA, nodeB }: SpanRowsParams<BudgetGridRow>) =>
    !!nodeA?.data && !!nodeB?.data && keys.every((key) => nodeA.data?.[key] === nodeB.data?.[key])
const projectSpan = ({ nodeA, nodeB }: SpanRowsParams<BudgetGridRow>) =>
  !!nodeA?.data?.sourceId && nodeA.data.sourceId === nodeB?.data?.sourceId

const category: Column = { pinned: 'left', editable: false, filter: 'agTextColumnFilter' }
const project: Column = { spanRows: projectSpan, cellClass: 'sheet-group', filter: 'agTextColumnFilter', editable: true }
const money: Column = { ...project, cellClass: 'sheet-amount', width: 118, cellEditor: MoneyCellEditor, valueFormatter: moneyFormatter }
const label = (colId: string, headerName: string, width = 105): Column => ({ colId, headerName, width, editable: false, spanRows: projectSpan })

export const budgetColumnDefs: Column[] = [
  { colId: 'displayRow', headerName: '行序号', pinned: 'left', width: 65, cellClass: 'sheet-sequence', valueGetter: ({ node }) => (node?.rowIndex ?? -1) + 1 },
  { ...category, field: 'expenseKey', colId: 'expenseCategoryCode', headerName: '费用大类', width: 118, valueGetter: ({ data }) => data?.expenseLabel, spanRows: categorySpan('expenseKey'), cellClass: 'sheet-group sheet-expense' },
  { ...category, field: 'primaryCategoryCode', headerName: '项目一级分类', width: 130, valueGetter: ({ data }) => data?.primaryLabel, spanRows: categorySpan('expenseKey', 'primaryKey'), cellClass: 'sheet-group sheet-primary', cellRenderer: BudgetCategoryCell, cellRendererParams: { level: 'primary' } },
  { ...category, field: 'secondaryCategoryCode', headerName: '项目二级分类', width: 135, valueGetter: ({ data }) => data?.secondaryLabel, spanRows: categorySpan('expenseKey', 'primaryKey', 'secondaryKey'), cellClass: 'sheet-group sheet-secondary', cellRenderer: BudgetCategoryCell, cellRendererParams: { level: 'secondary' } },
  { ...project, field: 'projectName', headerName: '项目/事项名称', pinned: 'left', width: 156, cellClass: 'sheet-group sheet-project' },
  label('groupName', '组别'),
  label('ownerName', '负责人'),
  label('stock', '存量/新增'),
  label('previousExecution', '上一年度已执行金额', 125),
  { ...label('projectAmount', '项目金额'), headerTooltip: '独立项目金额待接入', valueGetter: ({ data }) => data?.sourceId ? '待接入' : '' },
  label('approvalAmount', '立项金额'),
  { ...money, field: 'annualExpectedExpenditureCents', headerName: '本年度预计支出', editable: false, width: 130, cellClass: 'sheet-amount sheet-formula' },
  { ...money, field: 'quarterOneTotalCents', headerName: '一季度', width: 105 },
  { ...money, field: 'quarterTwoTotalCents', headerName: '二季度', width: 105 },
  { ...money, field: 'quarterThreeTotalCents', headerName: '三季度', width: 105 },
  { ...money, field: 'quarterFourTotalCents', headerName: '四季度', width: 105 },
  label('budgetDescription', '预算金额说明', 145),
  label('fixedAssetsBudget', '固定资产预算金额（不含税）', 156),
  label('fixedAssetsDescription', '固定资产预算说明', 145),
  label('fixedAssetsExecution', '固定资产金额执行金额', 145),
  label('projectRemark', '备注'),
  { field: 'contractNumber', headerName: '合同编号', filter: 'agTextColumnFilter', width: 165 },
  { field: 'contractName', headerName: '合同名称', filter: 'agTextColumnFilter', width: 165 },
  { colId: 'paymentStatus', headerName: '支付状态' },
  { colId: 'paymentDate', headerName: '支付日期' },
  { colId: 'paymentAmount', headerName: '支付金额' },
  { colId: 'yearlyBudgetAmount', headerName: '纳入当年预算金额', width: 145, cellClass: 'sheet-formula' },
  { colId: 'writeoffAmount', headerName: '核销金额' },
  { colId: 'writeoffDate', headerName: '核销时间' },
  { colId: 'budgetRemark', headerName: '预算执行备注', width: 160 },
]

type DetailColumn = ColDef<BudgetDetailGridRow>

function detailMoneyFormatter(params: ValueFormatterParams<BudgetDetailGridRow, string | null | undefined>): string {
  return params.value == null ? '' : formatYuanAmount(params.value)
}

export const IT_CATEGORY_LABELS: Record<string, string> = {
  IT_XINCHUANG_REPLACEMENT: '信创替代建设',
  IT_INFRASTRUCTURE_OPERATIONS: '基础设施运维',
  IT_POSTAL_AND_MISCELLANEOUS: '（邮电、公杂）',
  IT_INFORMATION_SECURITY: '信息安全',
  IT_SYSTEM_OPERATIONS_AND_TOOLS: '系统运维与工具',
  IT_GOVERNANCE: 'IT治理',
  IT_DATA_CAPABILITY_BUILDING: '数据能力建设',
}
export const STOCK_STATUS_LABELS: Record<string, string> = { STOCK_EXISTING: '存量', STOCK_NEW: '新增' }
export const BUSINESS_GROUP_NAMES = ['数字租赁组', 'AI应用组', '数据组', '应用运维组', 'pmo组', '保障组']
export const PAYMENT_STATUS_LABELS: Record<string, string> = { PAID: '已支付', ACCRUED: '已计提' }
/** 信息科技投入分类（直接存文本，与监管口径一致）。 */
export const TECH_INVESTMENT_OPTIONS = [
  '1-本年度基础设施建设投入',
  '2-本年度电子设备采购投入',
  '3-本年度软件采购投入',
  '4-本年度系统开发项目投入',
  '5-本年度系统运维投入',
  '6-本年度信息科技咨询投入',
  '7-本年度信息科技人力资源费用',
  '8-本年度其他投入',
] as const
export const enumOptions = (labels: Record<string, string>) =>
  Object.entries(labels).map(([value, label]) => ({ value, label }))
const dictionaryLabel = (labels: Record<string, string>) =>
  ({ value }: ValueFormatterParams<BudgetDetailGridRow, string | null | undefined>) => value ? labels[value] ?? '未识别选项' : ''

function centsComparator(left: string | null | undefined, right: string | null | undefined): number {
  const leftValue = BigInt(left || '0')
  const rightValue = BigInt(right || '0')
  return leftValue < rightValue ? -1 : leftValue > rightValue ? 1 : 0
}

const detailProjectSpan = ({ nodeA, nodeB }: SpanRowsParams<BudgetDetailGridRow>) =>
  !!nodeA?.data?.sourceId && nodeA.data.sourceId === nodeB?.data?.sourceId

const detailCategorySpan = (...keys: ('expenseKey' | 'primaryKey' | 'secondaryKey')[]) =>
  ({ nodeA, nodeB }: SpanRowsParams<BudgetDetailGridRow>) =>
    !!nodeA?.data && !!nodeB?.data && keys.every((key) => nodeA.data?.[key] === nodeB.data?.[key])

const readonlyCategory: DetailColumn = {
  pinned: 'left', editable: false, filter: 'agTextColumnFilter', sortable: false,
}
const editableProject: DetailColumn = {
  editable: true, spanRows: detailProjectSpan, filter: 'agTextColumnFilter', cellClass: 'sheet-group',
}
const projectMoney = (field: keyof BudgetDetailGridRow, headerName: string, width = 118): DetailColumn => ({
  ...editableProject,
  field: field as DetailColumn['field'],
  headerName,
  width,
  sortable: true,
  comparator: centsComparator,
  cellEditor: MoneyCellEditor,
  valueFormatter: detailMoneyFormatter,
  cellClass: 'sheet-amount sheet-group',
})
const readonlyProjectMoney = (field: keyof BudgetDetailGridRow, headerName: string, width = 130): DetailColumn => ({
  field: field as DetailColumn['field'],
  headerName,
  width,
  editable: false,
  sortable: true,
  comparator: centsComparator,
  spanRows: detailProjectSpan,
  valueFormatter: detailMoneyFormatter,
  cellClass: 'sheet-amount sheet-group sheet-formula',
})
const detailEditable = ({ data }: { data?: BudgetDetailGridRow }) => !!data?.detailId
const detailMoney = (field: keyof BudgetDetailGridRow, headerName: string, readonly = false, width = 118): DetailColumn => ({
  field: field as DetailColumn['field'],
  headerName,
  width,
  editable: readonly ? false : detailEditable,
  sortable: true,
  comparator: centsComparator,
  cellEditor: readonly ? undefined : MoneyCellEditor,
  valueFormatter: detailMoneyFormatter,
  cellClass: readonly ? 'sheet-amount sheet-formula' : 'sheet-amount',
})

/** V21/DETAIL sheet. Formula and reference fields are intentionally not writable columns. */
export const budgetDetailColumnDefs: DetailColumn[] = [
  {
    colId: 'displayRow', headerName: '行序号', pinned: 'left', width: 65, editable: false,
    valueGetter: ({ node }) => (node?.rowIndex ?? -1) + 1,
    cellClass: 'sheet-sequence',
  },
  {
    ...readonlyCategory, colId: 'expenseCategoryCode', headerName: '费用大类', width: 118,
    valueGetter: ({ data }) => data?.expenseLabel,
    spanRows: detailCategorySpan('expenseKey'), cellClass: 'sheet-group sheet-expense',
  },
  {
    ...readonlyCategory, field: 'primaryCategoryCode', headerName: '项目一级分类', width: 130,
    valueGetter: ({ data }) => data?.primaryLabel,
    spanRows: detailCategorySpan('expenseKey', 'primaryKey'), cellClass: 'sheet-group sheet-primary',
    cellRenderer: BudgetCategoryCell, cellRendererParams: { level: 'primary' },
  },
  {
    ...readonlyCategory, field: 'secondaryCategoryCode', headerName: '项目二级分类', width: 135,
    valueGetter: ({ data }) => data?.secondaryLabel,
    spanRows: detailCategorySpan('expenseKey', 'primaryKey', 'secondaryKey'), cellClass: 'sheet-group sheet-secondary',
    cellRenderer: BudgetCategoryCell, cellRendererParams: { level: 'secondary' },
  },
  {
    ...editableProject, field: 'projectName', headerName: '项目/事项名称', pinned: 'left', width: 156,
    cellClass: 'sheet-group sheet-project',
  },
  { ...editableProject, field: 'projectContent', headerName: '项目内容', width: 170 },
  {
    ...editableProject, field: 'techInvestmentType', headerName: '信息科技投入', width: 190,
    cellEditor: 'agSelectCellEditor', cellEditorParams: { values: TECH_INVESTMENT_OPTIONS },
  },
  {
    ...editableProject, field: 'businessGroupName', headerName: '组别', width: 118,
    cellEditor: 'agSelectCellEditor', cellEditorParams: { values: BUSINESS_GROUP_NAMES },
  },
  { ...editableProject, field: 'ownerName', headerName: '负责人', width: 115 },
  {
    ...editableProject, field: 'stockStatusCode', headerName: '存量/新增', width: 105,
    cellEditor: 'agSelectCellEditor', cellEditorParams: { values: Object.keys(STOCK_STATUS_LABELS) },
    valueFormatter: dictionaryLabel(STOCK_STATUS_LABELS),
  },
  projectMoney('previousYearExecutedCents', '上一年度已执行金额', 135),
  projectMoney('projectAmountCents', '项目金额'),
  projectMoney('approvalAmountCents', '立项金额'),
  readonlyProjectMoney('annualExpectedExpenditureCents', '本年度预计支出'),
  projectMoney('quarterOneTotalCents', '一季度', 105),
  projectMoney('quarterTwoTotalCents', '二季度', 105),
  projectMoney('quarterThreeTotalCents', '三季度', 105),
  projectMoney('quarterFourTotalCents', '四季度', 105),
  { ...editableProject, field: 'budgetAmountDescription', headerName: '预算金额说明', width: 145 },
  {
    ...editableProject, field: 'itCategoryCode', headerName: '领域分类', width: 145,
    cellEditor: 'agSelectCellEditor', cellEditorParams: { values: Object.keys(IT_CATEGORY_LABELS) },
    valueFormatter: dictionaryLabel(IT_CATEGORY_LABELS),
  },
  projectMoney('fixedAssetBudgetExcludingTaxCents', '固定资产预算金额（不含税）', 165),
  { ...editableProject, field: 'fixedAssetBudgetDescription', headerName: '固定资产预算说明', width: 150 },
  projectMoney('fixedAssetExecutedCents', '固定资产执行金额', 145),
  { ...editableProject, field: 'remarks', headerName: '备注', width: 135 },
  { field: 'contractNumber', headerName: '合同编号', width: 170, editable: false, filter: 'agTextColumnFilter', cellRenderer: BudgetContractCell },
  { field: 'contractName', headerName: '合同名称', width: 180, editable: false, filter: 'agTextColumnFilter' },
  {
    field: 'paymentStatusCode', headerName: '支付状态', width: 105, editable: detailEditable,
    filter: 'agTextColumnFilter',
    valueFormatter: ({ value }) => value === 'PAID' ? '已支付' : value === 'ACCRUED' ? '已计提' : '',
  },
  {
    field: 'paymentDate', headerName: '支付日期', width: 120, editable: detailEditable, sortable: true,
    filter: DateRangeFilter,
  },
  detailMoney('paymentAmountCents', '支付金额（含税）', false, 135),
  detailMoney('taxAmountCents', '税额', false, 105),
  detailMoney('paymentAmountExcludingTaxCents', '支付金额（不含税）', true, 145),
  detailMoney('writeOffAmountCents', '核销金额'),
  {
    field: 'writeOffDate', headerName: '核销时间', width: 120, editable: detailEditable, sortable: true,
    filter: DateRangeFilter,
  },
  detailMoney('includedInAnnualBudgetCents', '纳入当年预算金额', true, 145),
  { field: 'executionRemarks', headerName: '预算执行备注', width: 170, editable: detailEditable, filter: 'agTextColumnFilter' },
  { colId: 'actions', headerName: '操作', width: 110, editable: false, sortable: false, filter: false, cellRenderer: BudgetActionCell },
]
