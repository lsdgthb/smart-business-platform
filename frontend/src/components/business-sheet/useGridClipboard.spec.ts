import { describe, expect, it } from 'vitest'

import { parseAndValidateTsv, type SheetClipboardColumn } from './useGridClipboard'

interface Row {
  id: string
  name: string
  amountCents: string
  startDate: string | null
  category: string
  contractId: string | null
  mergedNote: string
  actualPaymentCents: string
}

const rows: Row[] = [{
  id: 'project-1', name: '原项目', amountCents: '100', startDate: null, category: 'OPERATING',
  contractId: null, mergedNote: '合并字段', actualPaymentCents: '0',
}, {
  id: 'project-2', name: '第二项目', amountCents: '200', startDate: null, category: 'OPERATING',
  contractId: null, mergedNote: '合并字段', actualPaymentCents: '0',
}]

const columns: SheetClipboardColumn<Row>[] = [
  { field: 'name', label: '项目名称', kind: 'text' },
  { field: 'amountCents', label: '年度预计支出（元）', kind: 'money' },
  { field: 'startDate', label: '启动日期', kind: 'date', nullable: true },
  { field: 'category', label: '费用大类', kind: 'dictionary', dictionaryValues: ['OPERATING', 'CAPEX'] },
  { field: 'contractId', label: '关联合同', kind: 'contract', nullable: true },
  { field: 'mergedNote', label: '合并备注', kind: 'text', isEditable: (_row, rowIndex) => rowIndex === 0 },
  { field: 'actualPaymentCents', label: '实际支付（元）', kind: 'money', readOnly: true },
]

describe('parseAndValidateTsv', () => {
  it('把单个空白日期输入作为清空请求保留', () => {
    const result = parseAndValidateTsv({ text: '', rows, columns, startRowIndex: 0, startColumnIndex: 2, year: 2026 })

    expect(result).toEqual({ errors: [], updates: [{ rowId: 'project-1', field: 'startDate', value: null }] })
  })

  it('拒绝超过恰好 5,000 个单元格的粘贴', () => {
    const tsv = Array.from({ length: 5_001 }, () => '项目').join('\t')

    const result = parseAndValidateTsv({ text: tsv, rows, columns, startRowIndex: 0, startColumnIndex: 0, year: 2026 })

    expect(result.errors).toContainEqual(expect.objectContaining({ code: 'CELL_LIMIT', excelRow: 1, excelColumn: 5001 }))
    expect(result.updates).toEqual([])
  })

  it('接受恰好 5,000 个单元格', () => {
    const tsv = Array.from({ length: 5_000 }, () => '项目').join('\t')
    type WideRow = Record<string, string> & { id: string }
    const manyColumns: SheetClipboardColumn<WideRow>[] = Array.from({ length: 5_000 }, (_, index) => ({
      field: `field${index}`, label: `字段${index}`, kind: 'text',
    }))
    const wideRow = Object.fromEntries(manyColumns.map((column) => [column.field, ''])) as unknown as WideRow

    const result = parseAndValidateTsv({ text: tsv, rows: [wideRow], columns: manyColumns, startRowIndex: 0, startColumnIndex: 0, year: 2026 })

    expect(result.errors).toEqual([])
    expect(result.updates).toHaveLength(5_000)
  })

  it('收集只读、非法金额、日期、字典和纵向合并非首行错误，且预算允许跨年度合同', () => {
    const result = parseAndValidateTsv({
      text: '负数\t2026-02-30\tUNKNOWN\tcontract-2027\t不能写\t99',
      rows,
      columns: columns.slice(1),
      startRowIndex: 1,
      startColumnIndex: 0,
      year: 2026,
      contractOptions: [{ id: 'contract-2027', year: 2027, contractNumber: 'CN-2027-1', name: '跨年合同', active: true, version: '1' }],
    })

    expect(result.errors).toEqual(expect.arrayContaining([
      expect.objectContaining({ code: 'INVALID_MONEY', excelRow: 1, excelColumn: 1, field: 'amountCents' }),
      expect.objectContaining({ code: 'INVALID_DATE', excelRow: 1, excelColumn: 2, field: 'startDate' }),
      expect.objectContaining({ code: 'INVALID_DICTIONARY', excelRow: 1, excelColumn: 3, field: 'category' }),
      expect.objectContaining({ code: 'MERGED_NON_ROOT', excelRow: 1, excelColumn: 5, field: 'mergedNote' }),
      expect.objectContaining({ code: 'READ_ONLY', excelRow: 1, excelColumn: 6, field: 'actualPaymentCents' }),
    ]))
    expect(result.errors).not.toContainEqual(expect.objectContaining({ code: 'CROSS_YEAR_CONTRACT' }))
    expect(result.updates).toEqual([])
  })

  it('将中文支付状态映射为机器码，并接受跨年度合同编号', () => {
    const result = parseAndValidateTsv({
      text: '已计提\tHT-2027-1',
      rows,
      columns: [
        {
          field: 'category', label: '支付状态', kind: 'dictionary',
          dictionaryValues: ['PAID', 'ACCRUED'], dictionaryLabels: { 已支付: 'PAID', 已计提: 'ACCRUED' },
        },
        { field: 'contractId', label: '关联合同', kind: 'contract', nullable: true },
      ],
      startRowIndex: 0,
      startColumnIndex: 0,
      year: 2026,
      contractOptions: [{
        id: 'contract-2027', year: 2027, contractNumber: 'HT-2027-1', name: '跨年合同', active: true, version: '1',
      }],
    })

    expect(result).toEqual({ errors: [], updates: [
      { rowId: 'project-1', field: 'category', value: 'ACCRUED' },
      { rowId: 'project-1', field: 'contractId', value: 'contract-2027' },
    ] })
  })

  it('先完成全部转换再原子返回可应用的更新', () => {
    const result = parseAndValidateTsv({
      text: '12.34\t2026-02-28\tCAPEX', rows, columns, startRowIndex: 0, startColumnIndex: 1, year: 2026,
    })

    expect(result.errors).toEqual([])
    expect(result.updates).toEqual([
      { rowId: 'project-1', field: 'amountCents', value: '1234' },
      { rowId: 'project-1', field: 'startDate', value: '2026-02-28' },
      { rowId: 'project-1', field: 'category', value: 'CAPEX' },
    ])
  })
})
