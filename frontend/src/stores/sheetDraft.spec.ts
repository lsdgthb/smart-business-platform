import { watch } from 'vue'
import { describe, expect, it } from 'vitest'

import { useSheetDraft, type SheetRow } from './sheetDraft'

interface Row extends SheetRow {
  name: string
  amountCents: string
}

const initialRows: Row[] = [
  { id: 'one', version: '1', name: '原值', amountCents: '100' },
  { id: 'two', version: '2', name: '第二行', amountCents: '200' },
]

describe('useSheetDraft', () => {
  it('新增草稿置顶，按临时标识接回保存结果并保留仍待保存的记录', () => {
    const draft = useSheetDraft<Row>()
    draft.setBaseline(initialRows)
    expect(draft.insertRow({ id: 'local-a', version: '', name: '新增 A', amountCents: '0' })).toBe(true)
    expect(draft.insertRow({ id: 'local-b', version: '', name: '新增 B', amountCents: '0' })).toBe(true)
    expect(draft.rows.value.map((row) => row.id)).toEqual(['local-b', 'local-a', 'one', 'two'])
    draft.updateCell('local-a', 'amountCents', '500')
    draft.acceptSaved([{ id: 'server-a', version: '0', name: '新增 A', amountCents: '500' }],
      new Map([['local-a', 'server-a']]))
    expect(draft.rows.value.map((row) => row.id)).toEqual(['local-b', 'server-a', 'one', 'two'])
    expect(draft.changedRows.value.map((row) => row.id)).toEqual(['local-b'])
    draft.discard()
    expect(draft.rows.value).toContainEqual({ id: 'server-a', version: '0', name: '新增 A', amountCents: '500' })
  })

  it('将预检通过的多单元格粘贴作为一次草稿事务应用', () => {
    const draft = useSheetDraft<Row>()
    draft.setBaseline(initialRows)
    let rowAssignments = 0
    watch(draft.rows, () => { rowAssignments += 1 }, { flush: 'sync' })

    draft.applyChanges([
      { rowId: 'one', field: 'name', value: '新名称' },
      { rowId: 'one', field: 'amountCents', value: '1234' },
    ])

    expect(rowAssignments).toBe(1)
    expect(draft.rows.value[0]).toMatchObject({ name: '新名称', amountCents: '1234' })
    expect([...draft.changes.value.get('one') ?? []]).toEqual(['name', 'amountCents'])
    expect(draft.isDirty.value).toBe(true)
  })

  it('仅对不确定的传输失败保留内存幂等键', () => {
    const draft = useSheetDraft<Row>()
    draft.setBaseline(initialRows)
    const first = draft.startSave()
    draft.finishSave('unknown')

    expect(draft.startSave()).toBe(first)
    draft.finishSave('success')
    expect(draft.idempotencyKey.value).toBeNull()
  })

  it('未知传输结果后真实草稿变更会作废重试键并生成新键', () => {
    const draft = useSheetDraft<Row>()
    draft.setBaseline(initialRows)
    draft.updateCell('one', 'name', '第一次编辑')
    const first = draft.startSave()
    draft.finishSave('unknown')

    const result = draft.updateCell('one', 'name', '第二次编辑')

    expect(result).toMatchObject({ applied: true, retryInvalidated: true })
    expect(draft.idempotencyKey.value).toBeNull()
    expect(draft.startSave()).not.toBe(first)
  })

  it('拒绝会使脏聚合根超过 100 的整笔更新，不部分写入草稿', () => {
    const rows = Array.from({ length: 101 }, (_, index) => ({
      id: `row-${index + 1}`,
      version: '1',
      name: `原值 ${index + 1}`,
      amountCents: '100',
    }))
    const draft = useSheetDraft<Row>()
    draft.setBaseline(rows)
    draft.applyChanges(rows.slice(0, 99).map((row) => ({ rowId: row.id, field: 'name', value: `${row.name}（已改）` })))

    const result = draft.applyChanges(rows.slice(99).map((row) => ({ rowId: row.id, field: 'name', value: `${row.name}（不应写入）` })))

    expect(result).toMatchObject({ applied: false, limitExceeded: true })
    expect(draft.changedRows.value).toHaveLength(99)
    expect(draft.rows.value.slice(99).map((row) => row.name)).toEqual(['原值 100', '原值 101'])
    expect(draft.changedRowLimitError.value).toContain('最多保存 100 个聚合根')
  })

  it('把既有超过 100 个脏聚合根的草稿标记为不可保存', () => {
    const rows = Array.from({ length: 101 }, (_, index) => ({
      id: `row-${index + 1}`,
      version: '1',
      name: `原值 ${index + 1}`,
      amountCents: '100',
    }))
    const draft = useSheetDraft<Row>()
    draft.setBaseline(rows)
    const overLimitChanges = new Map<string, Set<Extract<keyof Row, string>>>()
    for (const row of rows) overLimitChanges.set(row.id, new Set<Extract<keyof Row, string>>(['name']))
    draft.changes.value = overLimitChanges

    expect(draft.canSave.value).toBe(false)
  })

  it('以服务端返回的 ID 和版本替换基线并清除草稿', () => {
    const draft = useSheetDraft<Row>()
    draft.setBaseline(initialRows)
    draft.updateCell('one', 'name', '本地名称')

    draft.acceptSaved([{ id: 'one', version: '3', name: '本地名称', amountCents: '100' }])

    expect(draft.rows.value[0]).toMatchObject({ id: 'one', version: '3', name: '本地名称' })
    expect(draft.expectedVersions.value.get('one')).toBe('3')
    expect(draft.isDirty.value).toBe(false)
  })

  it('保留尚未保存的年度记录和同一次重试键', () => {
    const draft = useSheetDraft<Row>()
    draft.setBaseline(initialRows)
    draft.updateCell('one', 'name', '已保存年度')
    draft.updateCell('two', 'name', '仍待保存年度')
    const key = draft.startSave()

    draft.acceptSaved([{ id: 'one', version: '3', name: '已保存年度', amountCents: '100' }])
    draft.finishSave('unknown')

    expect(draft.changedRows.value).toEqual([expect.objectContaining({ id: 'two', name: '仍待保存年度' })])
    expect(draft.expectedVersions.value.get('one')).toBe('3')
    expect(draft.startSave()).toBe(key)
  })
})
