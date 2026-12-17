import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import test from 'node:test'

import * as fixtures from './fixtures.mjs'

test('uses a dedicated mutable budget record without changing scope-control fixtures', () => {
  assert.equal(typeof fixtures.MUTABLE_BUDGET_PROJECT_ID, 'string')
  assert.equal(typeof fixtures.DETAIL_BUDGET_PROJECT_ID, 'string')
  assert.notEqual(fixtures.MUTABLE_BUDGET_PROJECT_ID, fixtures.BUDGET_PROJECT_ID)
  assert.match(fixtures.projectNameCellSelector, new RegExp(fixtures.MUTABLE_BUDGET_PROJECT_ID))
  assert.match(fixtures.detailProjectNameCellSelector, new RegExp(fixtures.DETAIL_BUDGET_PROJECT_ID))
})

test('declares utf8mb4 before applying Chinese acceptance fixture literals', async () => {
  const sql = await readFile(new URL('../../../docs/acceptance/goal-04-budget-fixtures.sql', import.meta.url), 'utf8')
  const firstStatement = sql.split(/;\s*/u).find((statement) => !statement.trimStart().startsWith('--')) ?? sql

  assert.match(sql, /SET NAMES utf8mb4 COLLATE utf8mb4_0900_ai_ci;/u)
  assert.ok(sql.indexOf('SET NAMES utf8mb4') < sql.indexOf("'Goal 04 待转换历史预算'"))
  assert.doesNotMatch(firstStatement, /�/u)
})
