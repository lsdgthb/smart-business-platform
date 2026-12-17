import type { ColDef, ColGroupDef, ICellRendererParams, SpanRowsParams, ValueFormatterParams } from 'ag-grid-community'

import MoneyCellEditor from '@/components/business-sheet/MoneyCellEditor.vue'
import ContractColumnFilter from './ContractColumnFilter.vue'
import { formatYuanAmount } from '@/utils/money'
import { accrualStates, calculateInputTax, editFieldValue, paymentStates, type ContractEditField, type ContractGridRow } from './contractRows'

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
  accrualAmount: { area: 'clause', field: 'accrualAmountCents', label: '计提金额', kind: 'money' },
  paymentState: { area: 'clause', field: 'paymentStatus', label: '支付状态', kind: 'select', choices: paymentStates },
  paymentDate: { area: 'clause', field: 'paymentDate', label: '支付日期', kind: 'date' },
  taxIncluded: { area: 'line', field: 'taxIncludedAmountCents', label: '支付金额（含税）', kind: 'money' },
  taxExcluded: { area: 'line', field: 'taxExcludedAmountCents', label: '不含税价', kind: 'money' },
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
  procurementMajorCode: { area: 'root', field: 'procurementMajorCode', label: '大类', kind: 'select' },
  procurementMinorCode: { area: 'root', field: 'procurementMinorCode', label: '小类', kind: 'select' },
  procurementFiveCode: { area: 'root', field: 'procurementFiveCode', label: '“十四五”分类', kind: 'select' },
  tb1Code: { area: 'root', field: 'tb1Code', label: 'T-B-1（1）', kind: 'select' },
  tb2Code: { area: 'root', field: 'tb2Code', label: 'T-B-1（2）', kind: 'select' },
  tb3Code: { area: 'root', field: 'tb3Code', label: 'T-B-1（3）', kind: 'select' },
} satisfies Record<string, ContractEditField>
export type ContractColumnKey = keyof typeof editFields

type ContractActions = {
  add: (id: string) => void
  removeContract: (id: string) => void
  removeClause: (id: string, clauseId: string) => void
  edit: (row: ContractGridRow, column: ContractColumnKey) => void
  canEdit: () => boolean
  openAllocation: (row: ContractGridRow) => void
  canViewAllocation: () => boolean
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
  if (actions.canViewAllocation() && data.execution?.paymentStatus === 'PAID') {
    button(wrap, '支付分摊', () => actions.openAllocation(data))
  }
  if (!actions.canEdit() || !data.rowEditable) return wrap
  const previous = node.rowIndex == null ? undefined : api.getDisplayedRowAtIndex(node.rowIndex - 1)?.data
  if (previous?.sourceId !== data.sourceId) {
    button(wrap, '＋新增支付条款', () => actions.add(data.sourceId))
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
        if (input.kind === 'department') return value ? '已关联部门' : ''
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
    if (actions && (input.kind === 'multiline' || input.kind === 'department' || input.kind === 'select')) {
      column.cellRenderer = ({ data, value }: ICellRendererParams<ContractGridRow>) => {
        const cell = document.createElement('span')
        cell.className = 'contract-cell-control'
        if (data && (input.kind === 'department' || value || (data.rowEditable && actions.canEdit() && (input.area !== 'clause' || data.execution)))) {
          const label = String(value || (input.kind === 'department' ? '选择部门' : input.kind === 'select' ? '请选择' : '填写'))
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
    fieldColumn('accrualAmount', 115), fieldColumn('paymentState'), fieldColumn('paymentDate'),
    fieldColumn('taxIncluded', 125), fieldColumn('taxExcluded', 115),
    { ...textFilter, ...amount, colId: 'inputTax', headerName: '进项税额', cellClass: 'sheet-amount sheet-formula',
      valueGetter: ({ data }) => calculateInputTax(data?.execution ?? null),
      filterValueGetter: ({ data }) => {
        const value = calculateInputTax(data?.execution ?? null)
        return value == null ? '' : formatYuanAmount(value)
      } },
    { ...group, field: 'expirationDate', headerName: '合同到期时间', width: 125, editable: true, filterParams: { dateRange: true } },
    fieldColumn('handler'), fieldColumn('signatory'), dictionary('autoRenewCode', 105), dictionary('archiveStatusCode', 100),
    dictionary('contractStatusCode', 100), fieldColumn('originalCopies', 85), dictionary('exposureCode', 95),
    fieldColumn('exposureAmount'), fieldColumn('executedExposure', 150),
    fieldColumn('requestDepartment', 125), fieldColumn('costDepartment', 125), fieldColumn('remark', 145),
    { headerName: '采购分类', children: [dictionary('procurementMajorCode', 125), dictionary('procurementMinorCode', 125)] },
    dictionary('procurementFiveCode', 175),
    { headerName: '非现场监管报表', children: [dictionary('tb1Code', 155), dictionary('tb2Code', 150), dictionary('tb3Code', 145)] },
    { colId: 'actions', headerName: '操作', width: 190, cellRenderer: (params: ICellRendererParams<ContractGridRow>) => actionRenderer(params, actions) },
  ]
}

export const contractColumnDefs = buildContractColumnDefs()
