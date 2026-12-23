import type { ColDef, ColGroupDef, ICellRendererParams, SpanRowsParams, ValueFormatterParams } from 'ag-grid-community'

import MoneyCellEditor from '@/components/business-sheet/MoneyCellEditor.vue'
import ContractColumnFilter from './ContractColumnFilter.vue'
import { formatYuanAmount } from '@/utils/money'
import { accrualStates, accrualExcludedCents, editFieldValue, IT_DOMAIN_OPTIONS, paymentStates, taxExcludedCents, TECH_INVESTMENT_OPTIONS, type ContractEditField, type ContractGridRow } from './contractRows'

type Column = ColDef<ContractGridRow>
type ContractColumn = Column | ColGroupDef<ContractGridRow>

function moneyFormatter({ value }: ValueFormatterParams<ContractGridRow, string | null>): string {
  return value == null ? '' : formatYuanAmount(value)
}

const groupSpan = ({ nodeA, nodeB }: SpanRowsParams<ContractGridRow>) =>
  !!nodeA?.data?.sourceId && nodeA.data.sourceId === nodeB?.data?.sourceId
const noQuickFilter = () => ''
export const contractValueFilter = ContractColumnFilter
const businessFilter: Column = { filter: contractValueFilter, sortable: true }
const textFilter: Column = { ...businessFilter, getQuickFilterText: noQuickFilter }
const identity: Column = { ...businessFilter, pinned: 'left', editable: false }
const group: Column = { ...textFilter, spanRows: groupSpan }
const amount: Column = { valueFormatter: moneyFormatter, cellClass: 'sheet-amount', width: 115, comparator: (a, b) => {
  if (a == null || b == null) return a == null ? Number(b != null) * -1 : 1
  const first = BigInt(a)
  const second = BigInt(b)
  return first === second ? 0 : first < second ? -1 : 1
} }
const groupAmount: Column = { ...group, ...amount, cellEditor: MoneyCellEditor }

export const editFields = {
  name: { area: 'root', field: 'name', label: '合同名称', kind: 'text' },
  vendorGroup: { area: 'details', field: 'vendorGroupName', label: '最新厂商名称/集团名称/简称', kind: 'text' },
  ownerName: { area: 'details', field: 'projectOwnerName', label: '项目负责人', kind: 'text' },
  signedDate: { area: 'root', field: 'signedDate', label: '签署日期', kind: 'date' },
  paymentClause: { area: 'clause', field: 'text', label: '支付条款', kind: 'multiline' },
  clausePayableAmount: { area: 'clause', field: 'payableAmountCents', label: '应付金额', kind: 'money' },
  accrualStatus: { area: 'clause', field: 'accrualStatus', label: '已计提状态', kind: 'select', choices: accrualStates },
  accrualDate: { area: 'clause', field: 'accrualDate', label: '计提时间', kind: 'date' },
  accrualAmount: { area: 'clause', field: 'accrualAmountCents', label: '计提金额（含税）', kind: 'money' },
  accrualTax: { area: 'clause', field: 'accrualTaxAmountCents', label: '税额', kind: 'money' },
  paymentState: { area: 'clause', field: 'paymentStatus', label: '支付状态', kind: 'select', choices: paymentStates },
  paymentDate: { area: 'clause', field: 'paymentDate', label: '支付日期', kind: 'date' },
  taxIncluded: { area: 'line', field: 'taxIncludedAmountCents', label: '支付金额（含税）', kind: 'money' },
  taxAmount: { area: 'line', field: 'inputTaxAmountCents', label: '税额', kind: 'money' },
  handler: { area: 'details', field: 'handlerName', label: '经办人', kind: 'text' },
  signatory: { area: 'details', field: 'signatoryName', label: '合同签署人', kind: 'text' },
  autoRenewCode: { area: 'root', field: 'autoRenewCode', label: '是否自动续签', kind: 'select' },
  archiveStatusCode: { area: 'root', field: 'archiveStatusCode', label: '归档状态', kind: 'select' },
  contractStatusCode: { area: 'root', field: 'contractStatusCode', label: '合同状态', kind: 'select' },
  originalCopies: { area: 'details', field: 'originalCopyCount', label: '原件份数', kind: 'count' },
  exposureCode: { area: 'root', field: 'exposureCode', label: '是否敞口', kind: 'select' },
  exposureAmount: { area: 'details', field: 'exposureAmountCents', label: '敞口金额', kind: 'money' },
  executedExposure: { area: 'details', field: 'executedExposureAmountCents', label: '累计执行敞口金额', kind: 'money' },
  requestDepartment: { area: 'details', field: 'requestDepartmentId', label: '请购部门', kind: 'department' },
  costDepartment: { area: 'details', field: 'costDepartmentId', label: '费用归口部门', kind: 'department' },
  remark: { area: 'details', field: 'remarks', label: '备注', kind: 'multiline' },
  itDomainCategory: { area: 'root', field: 'itDomainCategory', label: '领域分类', kind: 'text' },
  techInvestmentType: { area: 'root', field: 'techInvestmentType', label: '信息科技投入', kind: 'text' },
} satisfies Record<string, ContractEditField>
export type ContractColumnKey = keyof typeof editFields

/** 文本型下拉字段的可选项（由叠加编辑器渲染为 <select>，存中文文本）。 */
export const contractTextDropdownOptions: Partial<Record<ContractColumnKey, readonly string[]>> = {
  itDomainCategory: IT_DOMAIN_OPTIONS,
  techInvestmentType: TECH_INVESTMENT_OPTIONS,
}

type ContractActions = {
  add: (id: string) => void
  removeContract: (id: string) => void
  removeClause: (id: string, clauseId: string) => void
  edit: (row: ContractGridRow, column: ContractColumnKey) => void
  canShowActions: () => boolean
}

function button(container: HTMLElement, label: string, action: () => void, className = 'contract-cell-link'): void {
  const node = document.createElement('button')
  node.type = 'button'
  node.textContent = label
  node.className = className
  node.title = label
  node.addEventListener('click', (event) => { event.stopPropagation(); action() })
  container.append(node)
}

function actionRenderer({ data, node, api }: ICellRendererParams<ContractGridRow>, actions?: ContractActions): HTMLElement {
  const wrap = document.createElement('div')
  wrap.className = 'contract-row-actions'
  if (!data || !actions) return wrap
  if (!actions.canShowActions()) return wrap
  const previous = node.rowIndex == null ? undefined : api.getDisplayedRowAtIndex(node.rowIndex - 1)?.data
  if (previous?.sourceId !== data.sourceId) {
    button(wrap, '＋新增支付条款', () => actions.add(data.sourceId), 'contract-cell-link is-add')
    button(wrap, '删除合同', () => actions.removeContract(data.sourceId), 'contract-cell-link is-danger')
  }
  if (data.execution) button(wrap, '删除本条款', () => actions.removeClause(data.sourceId, data.execution!.id))
  return wrap
}

export function buildContractColumnDefs(actions?: ContractActions): ContractColumn[] {
  const fieldColumn = (key: ContractColumnKey, width = 110): Column => {
    const input: ContractEditField = editFields[key]
    const column: Column = {
      ...(input.area === 'clause' || input.area === 'line' ? textFilter : group),
      colId: key, headerName: input.label, width,
      ...(input.kind === 'money' ? amount : {}),
      ...(input.kind === 'date' ? { filterParams: { dateRange: true } } : {}),
      valueGetter: ({ data }) => {
        if (!data) return null
        const value = editFieldValue(data, input)
        if (input.kind === 'select') return input.choices?.[String(value)] ?? data.labels[key]
        if (input.kind === 'department') return value ? data.labels[key] : ''
        return value
      },
    }
    if (input.kind === 'money') {
      column.width = width
      column.filterValueGetter = ({ data }) => {
        const value = data ? editFieldValue(data, input) : null
        return value == null ? '' : formatYuanAmount(String(value))
      }
    }
    if (actions && input.kind === 'department') {
      column.cellRenderer = ({ data, value }: ICellRendererParams<ContractGridRow>) => {
        const cell = document.createElement('span')
        cell.className = 'contract-cell-control'
        if (data) {
          const label = String(value || '选择部门')
          button(cell, label, () => actions.edit(data, key))
        }
        return cell
      }
    }
    return column
  }
  const dictionary = (key: ContractColumnKey, width: number): Column => ({ ...fieldColumn(key, width), field: key as Column['field'] })
  return [
    { ...identity, field: 'serial', headerName: '序号', width: 55, filter: false, sortable: false, getQuickFilterText: noQuickFilter,
      spanRows: groupSpan, cellClass: 'sheet-group sheet-sequence' },
    { ...identity, field: 'contractNumber', headerName: '合同编号', width: 125 },
    { ...identity, field: 'name', headerName: '合同名称', width: 115 },
    { ...group, field: 'year', headerName: '合同年度', width: 120,
      valueFormatter: ({ value, data }) => value == null ? '' : data?.rowEditable ? String(value) : `${value} 已关闭` },
    { ...group, field: 'counterparty', headerName: '厂商', width: 150, editable: true },
    fieldColumn('vendorGroup', 170), fieldColumn('ownerName'), fieldColumn('signedDate'),
    { ...groupAmount, field: 'totalAmountCents', headerName: '合同总价款', width: 135, editable: true,
      filterValueGetter: ({ data }) => data?.totalAmountCents == null ? '' : formatYuanAmount(data.totalAmountCents) },
    { headerName: '合同付款约定', children: [fieldColumn('paymentClause', 220)] },
    fieldColumn('clausePayableAmount', 115), fieldColumn('accrualStatus', 115), fieldColumn('accrualDate', 105),
    fieldColumn('accrualAmount', 135), fieldColumn('accrualTax', 105),
    { ...textFilter, ...amount, colId: 'accrualExcluded', headerName: '计提金额（不含税）', width: 145,
      cellClass: 'sheet-amount sheet-formula', valueGetter: ({ data }) => accrualExcludedCents(data?.execution ?? null),
      filterValueGetter: ({ data }) => {
        const value = accrualExcludedCents(data?.execution ?? null)
        return value == null ? '' : formatYuanAmount(value)
      } },
    fieldColumn('paymentState'), fieldColumn('paymentDate'),
    fieldColumn('taxIncluded', 135), fieldColumn('taxAmount', 105),
    { ...textFilter, ...amount, colId: 'taxExcludedComputed', headerName: '支付金额（不含税）', width: 145,
      cellClass: 'sheet-amount sheet-formula', valueGetter: ({ data }) => taxExcludedCents(data?.execution ?? null),
      filterValueGetter: ({ data }) => {
        const value = taxExcludedCents(data?.execution ?? null)
        return value == null ? '' : formatYuanAmount(value)
      } },
    { ...group, field: 'expirationDate', headerName: '合同到期时间', width: 125, editable: true, filterParams: { dateRange: true } },
    fieldColumn('handler'), fieldColumn('signatory'), dictionary('autoRenewCode', 105), dictionary('archiveStatusCode', 100),
    dictionary('contractStatusCode', 100), fieldColumn('originalCopies', 85), dictionary('exposureCode', 95),
    fieldColumn('exposureAmount'), fieldColumn('executedExposure', 150),
    fieldColumn('requestDepartment', 125), fieldColumn('costDepartment', 125), fieldColumn('remark', 145),
    fieldColumn('itDomainCategory', 145), fieldColumn('techInvestmentType', 190),
    { colId: 'actions', headerName: '操作', width: 170, cellRenderer: (params: ICellRendererParams<ContractGridRow>) => actionRenderer(params, actions) },
  ]
}

export const contractColumnDefs = buildContractColumnDefs()
