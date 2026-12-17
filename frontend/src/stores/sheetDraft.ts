import { computed, ref, shallowRef } from 'vue'

export interface SheetRow {
  id: string
  version: string
}

export interface DraftValidationError {
  field: string
  message: string
  rowId?: string
}

export interface SheetConflictComparison<T extends SheetRow> {
  local: T
  server: T | null
  detailDifferences?: readonly SheetConflictDetail[]
}

export interface SheetConflictDetail {
  id: string
  label: string
  server: string
  local: string
}

export interface SheetConflict<T extends SheetRow> {
  code: string
  message: string
  comparisons: SheetConflictComparison<T>[]
}

export interface SheetChangeResult {
  applied: boolean
  retryInvalidated: boolean
  limitExceeded: boolean
}

export const MAX_SHEET_CHANGED_ROWS = 100
export const changedRowLimitMessage = `一次最多保存 ${MAX_SHEET_CHANGED_ROWS} 个聚合根。请撤销部分修改、放弃草稿，或先保存当前 ${MAX_SHEET_CHANGED_ROWS} 行后再继续。`

function clone<T>(value: T): T {
  if (typeof structuredClone === 'function') return structuredClone(value)
  return JSON.parse(JSON.stringify(value)) as T
}

function equalValue(left: unknown, right: unknown): boolean {
  return JSON.stringify(left) === JSON.stringify(right)
}

function newIdempotencyKey(): string {
  return globalThis.crypto?.randomUUID?.() ?? `sheet-${Date.now()}-${Math.random().toString(36).slice(2)}`
}

/**
 * An intentionally in-memory sheet draft. It keeps the server baseline and changes separately;
 * no browser storage, Pinia persistence, credential, or CSRF value is used here.
 */
export function useSheetDraft<T extends SheetRow>() {
  const baseline = shallowRef<T[]>([])
  const rows = shallowRef<T[]>([])
  const changes = shallowRef(new Map<string, Set<Extract<keyof T, string>>>())
  const validationErrors = shallowRef<DraftValidationError[]>([])
  const expectedVersions = shallowRef(new Map<string, string>())
  const conflict = shallowRef<SheetConflict<T> | null>(null)
  const idempotencyKey = ref<string | null>(null)
  const idempotencyRevision = ref<number | null>(null)
  const draftRevision = ref(0)
  const changedRowLimitError = ref<string | null>(null)

  const isDirty = computed(() => changes.value.size > 0)
  const changedRows = computed(() => rows.value.filter((row) => changes.value.has(row.id)))
  const canSave = computed(() => changedRows.value.length <= MAX_SHEET_CHANGED_ROWS)

  function resetSaveIdentity(): void {
    idempotencyKey.value = null
    idempotencyRevision.value = null
  }

  function setBaseline(serverRows: readonly T[]): void {
    const copied = clone([...serverRows])
    baseline.value = copied
    rows.value = clone(copied)
    changes.value = new Map()
    validationErrors.value = []
    expectedVersions.value = new Map(copied.map((row) => [row.id, row.version]))
    conflict.value = null
    changedRowLimitError.value = null
    draftRevision.value = 0
    resetSaveIdentity()
  }

  function updateCell(rowId: string, field: Extract<keyof T, string>, value: unknown): SheetChangeResult {
    return applyChanges([{ rowId, field, value }])
  }

  function insertRow(row: T): boolean {
    if (changes.value.size >= MAX_SHEET_CHANGED_ROWS || rows.value.some((item) => item.id === row.id)) {
      changedRowLimitError.value = changedRowLimitMessage
      return false
    }
    rows.value = [clone(row), ...rows.value]
    changes.value = new Map(changes.value).set(row.id, new Set())
    draftRevision.value += 1
    resetSaveIdentity()
    return true
  }

  function removeInsertedRow(id: string): void {
    if (baseline.value.some((row) => row.id === id) || !changes.value.has(id)) return
    rows.value = rows.value.filter((row) => row.id !== id)
    changes.value = new Map([...changes.value].filter(([key]) => key !== id))
    changedRowLimitError.value = null
    draftRevision.value += 1
    resetSaveIdentity()
  }

  /** Applies a fully preflighted paste as one reactive draft transaction. */
  function applyChanges(updates: readonly { rowId: string; field: Extract<keyof T, string>; value: unknown }[]): SheetChangeResult {
    if (updates.length === 0) return { applied: false, retryInvalidated: false, limitExceeded: false }
    const updateByRow = new Map<string, Map<Extract<keyof T, string>, unknown>>()
    let hasValueChange = false
    for (const update of updates) {
      const row = rows.value.find((candidate) => candidate.id === update.rowId)
      if (row && !equalValue(row[update.field], update.value)) hasValueChange = true
      const fields = updateByRow.get(update.rowId) ?? new Map<Extract<keyof T, string>, unknown>()
      fields.set(update.field, update.value)
      updateByRow.set(update.rowId, fields)
    }

    const nextRows = rows.value.map((row) => {
      const rowUpdates = updateByRow.get(row.id)
      return rowUpdates ? { ...row, ...Object.fromEntries(rowUpdates) } as T : row
    })
    const nextChanges = new Map(changes.value)
    for (const [rowId, fields] of updateByRow) {
      const original = baseline.value.find((row) => row.id === rowId)
      const nextRow = nextRows.find((row) => row.id === rowId)
      if (!original || !nextRow) continue
      const rowChanges = new Set(nextChanges.get(rowId) ?? [])
      for (const field of fields.keys()) {
        if (equalValue(nextRow[field], original[field])) rowChanges.delete(field)
        else rowChanges.add(field)
      }
      if (rowChanges.size === 0) nextChanges.delete(rowId)
      else nextChanges.set(rowId, rowChanges)
    }

    if (nextChanges.size > MAX_SHEET_CHANGED_ROWS) {
      changedRowLimitError.value = changedRowLimitMessage
      return { applied: false, retryInvalidated: false, limitExceeded: true }
    }

    if (!hasValueChange) return { applied: false, retryInvalidated: false, limitExceeded: false }
    const retryInvalidated = idempotencyKey.value !== null
    if (retryInvalidated) resetSaveIdentity()
    draftRevision.value += 1
    rows.value = nextRows
    changes.value = nextChanges
    changedRowLimitError.value = null
    return { applied: true, retryInvalidated, limitExceeded: false }
  }

  function setValidationErrors(errors: DraftValidationError[]): void {
    validationErrors.value = errors
  }

  function discard(): void {
    rows.value = clone(baseline.value)
    changes.value = new Map()
    validationErrors.value = []
    conflict.value = null
    changedRowLimitError.value = null
    draftRevision.value = 0
    resetSaveIdentity()
  }

  function startSave(): string {
    if (!idempotencyKey.value || idempotencyRevision.value !== draftRevision.value) {
      idempotencyKey.value = newIdempotencyKey()
      idempotencyRevision.value = draftRevision.value
    }
    return idempotencyKey.value
  }

  /** Keeps a key only for an unmodified, uncertain transport retry. */
  function finishSave(outcome: 'success' | 'conflict' | 'rejected' | 'unknown'): void {
    if (outcome !== 'unknown') resetSaveIdentity()
  }

  function acceptSaved(savedRows: readonly T[], replacedIds: ReadonlyMap<string, string> = new Map()): void {
    const savedById = new Map(clone([...savedRows]).map((row) => [row.id, row]))
    for (const [draftId, savedId] of replacedIds) {
      const saved = savedById.get(savedId)
      if (saved) {
        savedById.delete(savedId)
        savedById.set(draftId, saved)
      }
    }
    const inserted = [...replacedIds.keys()].flatMap((id) => savedById.has(id) ? [savedById.get(id)!] : [])
    baseline.value = baseline.value.map((row) => savedById.get(row.id) ?? row)
    baseline.value = [...inserted, ...baseline.value]
    rows.value = rows.value.map((row) => savedById.has(row.id) ? clone(savedById.get(row.id)!) : row)
    changes.value = new Map([...changes.value].filter(([id]) => !savedById.has(id)))
    expectedVersions.value = new Map(baseline.value.map((row) => [row.id, row.version]))
    validationErrors.value = validationErrors.value.filter((error) => !error.rowId || !savedById.has(error.rowId))
    conflict.value = null
    changedRowLimitError.value = null
  }

  function setConflict(nextConflict: SheetConflict<T>): void {
    conflict.value = nextConflict
  }

  return {
    baseline,
    rows,
    changes,
    validationErrors,
    expectedVersions,
    conflict,
    idempotencyKey,
    changedRowLimitError,
    isDirty,
    changedRows,
    canSave,
    setBaseline,
    insertRow,
    removeInsertedRow,
    updateCell,
    applyChanges,
    setValidationErrors,
    discard,
    startSave,
    finishSave,
    acceptSaved,
    setConflict,
  }
}
