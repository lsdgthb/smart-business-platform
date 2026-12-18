import { parseToCents } from '@/utils/money'

export type SheetCellKind = 'text' | 'money' | 'date' | 'dictionary' | 'contract' | 'count'

export interface SheetClipboardColumn<T extends { id: string }> {
  field: Extract<keyof T, string>
  label: string
  kind: SheetCellKind
  nullable?: boolean
  readOnly?: boolean
  dictionaryValues?: readonly string[]
  /** Exact display-label to code aliases accepted from pasted business text. */
  dictionaryLabels?: Readonly<Record<string, string>>
  /** When present, the merged editor renders a dropdown instead of a free-text input. */
  enumOptions?: readonly { label: string; value: string }[]
  /** Project-level cells are editable only once per vertically merged aggregate group. */
  projectScoped?: boolean
  isEditable?: (row: T, rowIndex: number) => boolean
  /** Long text cells keep their line breaks when edited in place with a textarea. */
  multiline?: boolean
  /**
   * Opts this column into the kind-matched in-place control (date picker / dropdown / long text).
   * Columns that leave it unset keep the plain single-line text box.
   */
  inPlaceControl?: boolean
  /** Reads the raw current value, required for nested or derived columns. */
  getValue?: (row: T) => unknown
  /** Options (code → label) for a cell edited with an inline select control. */
  getOptions?: (row: T) => Record<string, string>
}

export interface ContractClipboardOption {
  id: string
  year: number
  contractNumber: string
  name: string
  active: boolean
  version: string
}

export interface PasteValidationError {
  code: 'CELL_LIMIT' | 'OUT_OF_RANGE' | 'READ_ONLY' | 'MERGED_NON_ROOT' | 'INVALID_MONEY' | 'INVALID_DATE' | 'INVALID_COUNT' | 'INVALID_DICTIONARY' | 'INVALID_CONTRACT' | 'CROSS_YEAR_CONTRACT'
  message: string
  excelRow: number
  excelColumn: number
  field: string
}

export interface SheetCellUpdate<T extends { id: string }> {
  rowId: string
  field: Extract<keyof T, string>
  value: unknown
}

export interface ParseTsvInput<T extends { id: string }> {
  text: string
  rows: readonly T[]
  columns: readonly SheetClipboardColumn<T>[]
  startRowIndex: number
  startColumnIndex: number
  year: number
  contractOptions?: readonly ContractClipboardOption[]
}

export interface ParseTsvResult<T extends { id: string }> {
  errors: PasteValidationError[]
  updates: SheetCellUpdate<T>[]
}

const MAX_PASTE_CELLS = 5_000
const DATE_PATTERN = /^\d{4}-\d{2}-\d{2}$/
const MAX_COUNT = 2_147_483_647

function parseDate(value: string): string | null {
  if (!DATE_PATTERN.test(value)) return null
  const [year, month, day] = value.split('-').map(Number)
  const date = new Date(Date.UTC(year, month - 1, day))
  return date.getUTCFullYear() === year && date.getUTCMonth() === month - 1 && date.getUTCDate() === day ? value : null
}

function pasteError(
  code: PasteValidationError['code'], rowOffset: number, columnOffset: number, field: string, message: string,
): PasteValidationError {
  return {
    code,
    message,
    // Coordinates deliberately stay relative to the pasted Excel/TSV matrix, not the grid location.
    excelRow: rowOffset + 1,
    excelColumn: columnOffset + 1,
    field,
  }
}

function convertCell<T extends { id: string }>(
  rawValue: string, column: SheetClipboardColumn<T>, contractOptions: readonly ContractClipboardOption[] | undefined,
  rowOffset = 0, columnOffset = 0,
): { value?: unknown; error?: PasteValidationError } {
  // Long text cells keep their internal line breaks; every other kind trims the clipboard noise.
  const value = column.multiline ? rawValue : rawValue.trim()
  if (value === '' && column.nullable) return { value: null }
  if (value === '' && column.kind === 'text') return { value: '' }

  if (column.kind === 'money') {
    // Tolerate thousands separators / stray spaces a manager may type or paste, e.g. "1,000.50".
    const cleaned = value.replace(/[,，\s]/g, '')
    try {
      return { value: parseToCents(cleaned, 'yuan').toString() }
    } catch {
      return { error: pasteError('INVALID_MONEY', rowOffset, columnOffset, column.field, `${column.label}必须是非负、最多两位小数的金额。`) }
    }
  }
  if (column.kind === 'date') {
    const parsed = parseDate(value)
    return parsed
      ? { value: parsed }
      : { error: pasteError('INVALID_DATE', rowOffset, columnOffset, column.field, `${column.label}必须是有效的 YYYY-MM-DD 日期。`) }
  }
  if (column.kind === 'count') {
    const parsed = Number(value)
    return Number.isInteger(parsed) && parsed >= 0 && parsed <= MAX_COUNT
      ? { value: parsed }
      : { error: pasteError('INVALID_COUNT', rowOffset, columnOffset, column.field, `${column.label}必须是非负整数。`) }
  }
  if (column.kind === 'dictionary') {
    const code = column.dictionaryLabels?.[value] ?? value
    return column.dictionaryValues?.includes(code)
      ? { value: code }
      : { error: pasteError('INVALID_DICTIONARY', rowOffset, columnOffset, column.field, `${column.label}不是当前年度可用的字典值。`) }
  }
  if (column.kind === 'contract') {
    const contract = contractOptions?.find((option) =>
      option.id === value || option.contractNumber === value || option.name === value)
    if (!contract || !contract.active) {
      return { error: pasteError('INVALID_CONTRACT', rowOffset, columnOffset, column.field, `${column.label}不在当前可选合同中。`) }
    }
    return { value: contract.id }
  }
  return { value }
}

/**
 * Parses and validates every pasted cell before returning any mutation. Callers must apply the
 * returned updates as one draft action only when `errors` is empty.
 */
export function parseAndValidateTsv<T extends { id: string }>(input: ParseTsvInput<T>): ParseTsvResult<T> {
  const matrix = input.text.replace(/\r\n/g, '\n').replace(/\r/g, '\n').split('\n')
  if (matrix.length > 1 && matrix.at(-1) === '') matrix.pop()
  const cells = matrix.flatMap((line) => line.split('\t'))
  if (cells.length > MAX_PASTE_CELLS) {
    const overflowIndex = MAX_PASTE_CELLS
    const width = matrix[0]?.split('\t').length || 1
    return {
      updates: [],
      errors: [pasteError('CELL_LIMIT', Math.floor(overflowIndex / width), overflowIndex % width, '', `一次最多粘贴 ${MAX_PASTE_CELLS} 个单元格。`)],
    }
  }

  const errors: PasteValidationError[] = []
  const updates: SheetCellUpdate<T>[] = []
  matrix.forEach((line, rowOffset) => {
    line.split('\t').forEach((rawValue, columnOffset) => {
      const rowIndex = input.startRowIndex + rowOffset
      const columnIndex = input.startColumnIndex + columnOffset
      const row = input.rows[rowIndex]
      const column = input.columns[columnIndex]
      if (!row || !column) {
        errors.push(pasteError('OUT_OF_RANGE', rowOffset, columnOffset, column?.field ?? '', '粘贴区域超出当前表格范围。'))
        return
      }
      if (column.readOnly) {
        errors.push(pasteError('READ_ONLY', rowOffset, columnOffset, column.field, `${column.label}为只读字段。`))
        return
      }
      if (column.isEditable && !column.isEditable(row, rowIndex)) {
        errors.push(pasteError('MERGED_NON_ROOT', rowOffset, columnOffset, column.field, `${column.label}仅可在纵向合并单元格的首行编辑。`))
        return
      }
      const converted = convertCell(rawValue, column, input.contractOptions, rowOffset, columnOffset)
      if (converted.error) {
        errors.push(converted.error)
        return
      }
      updates.push({ rowId: row.id, field: column.field, value: converted.value })
    })
  })

  return { errors, updates: errors.length === 0 ? updates : [] }
}
