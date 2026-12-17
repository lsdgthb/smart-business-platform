import assert from 'node:assert/strict'
import test from 'node:test'

import { requireBudgetVersion } from './budget-version-barrier.mjs'

const fixtureId = 'a2a00000-0000-4000-8000-000000000013'

test('returns the mutable fixture id and its loaded optimistic-lock version', () => {
  const revision = requireBudgetVersion([
    { id: 'unrelated', version: '9' },
    { id: fixtureId, version: '7' },
  ], fixtureId)

  assert.deepEqual(revision, { id: fixtureId, version: '7' })
})

test('rejects a query response without the mutable fixture root', () => {
  assert.throws(
    () => requireBudgetVersion([{ id: 'unrelated', version: '7' }], fixtureId),
    /mutable budget fixture revision/,
  )
})

test('rejects a mutable fixture root without a string version', () => {
  assert.throws(
    () => requireBudgetVersion([{ id: fixtureId, version: 7 }], fixtureId),
    /mutable budget fixture revision/,
  )
})
