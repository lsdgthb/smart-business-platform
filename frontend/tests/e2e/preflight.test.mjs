import assert from 'node:assert/strict'
import test from 'node:test'

import { validateE2eEnvironment } from './preflight.mjs'

const complete = {
  CI: 'true',
  SPRING_PROFILES_ACTIVE: 'e2e',
  E2E_LEADER_USERNAME: 'leader',
  E2E_LEADER_PASSWORD: 'leader-password',
  E2E_BUDGET_USERNAME: 'budget',
  E2E_BUDGET_PASSWORD: 'budget-password',
  E2E_CONTRACT_USERNAME: 'contract',
  E2E_CONTRACT_PASSWORD: 'contract-password',
  E2E_CONCURRENCY_USERNAME: 'concurrency',
  E2E_CONCURRENCY_PASSWORD: 'concurrency-password',
  E2E_RESTRICTED_USERNAME: 'restricted',
  E2E_RESTRICTED_PASSWORD: 'restricted-password',
  E2E_MCP_TOKEN: 'sbp_abcdefghijklmnopqrstuvwxyz0123456789ABCDE',
}

test('rejects missing CI fixture material without exposing supplied values', () => {
  const environment = { ...complete, E2E_MCP_TOKEN: '' }

  assert.throws(
    () => validateE2eEnvironment(environment),
    (error) => error instanceof Error
      && error.message.includes('E2E_MCP_TOKEN')
      && !error.message.includes('leader-password'),
  )
})

test('rejects CI acceptance runs outside the e2e Spring profile', () => {
  const environment = { ...complete, SPRING_PROFILES_ACTIVE: 'dev' }

  assert.throws(
    () => validateE2eEnvironment(environment),
    /SPRING_PROFILES_ACTIVE=e2e/,
  )
})

test('rejects an MCP token that the E2E fixture initializer would reject', () => {
  const environment = { ...complete, E2E_MCP_TOKEN: 'synthetic-but-invalid' }

  assert.throws(
    () => validateE2eEnvironment(environment),
    (error) => error instanceof Error
      && error.message.includes('E2E_MCP_TOKEN')
      && !error.message.includes(environment.E2E_MCP_TOKEN),
  )
})

test('accepts complete CI fixture material for the e2e profile', () => {
  assert.doesNotThrow(() => validateE2eEnvironment(complete))
})
