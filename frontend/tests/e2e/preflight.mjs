export const requiredE2eInputs = Object.freeze([
  'E2E_LEADER_USERNAME',
  'E2E_LEADER_PASSWORD',
  'E2E_BUDGET_USERNAME',
  'E2E_BUDGET_PASSWORD',
  'E2E_CONTRACT_USERNAME',
  'E2E_CONTRACT_PASSWORD',
  'E2E_CONCURRENCY_USERNAME',
  'E2E_CONCURRENCY_PASSWORD',
  'E2E_RESTRICTED_USERNAME',
  'E2E_RESTRICTED_PASSWORD',
  'E2E_MCP_TOKEN',
])

const e2eMcpTokenPattern = /^sbp_[A-Za-z0-9_-]{32,128}$/

/**
 * CI acceptance cannot silently downgrade to skipped tests. This function deliberately reports
 * variable names only, never their values, because several required inputs are credentials.
 */
export function validateE2eEnvironment(environment = process.env) {
  if (environment.CI !== 'true') return

  if (environment.SPRING_PROFILES_ACTIVE !== 'e2e') {
    throw new Error('CI E2E acceptance requires SPRING_PROFILES_ACTIVE=e2e.')
  }

  const missing = requiredE2eInputs.filter((name) => !environment[name]?.trim())
  if (missing.length > 0) {
    throw new Error(`CI E2E acceptance is missing required fixture input names: ${missing.join(', ')}.`)
  }

  if (!e2eMcpTokenPattern.test(environment.E2E_MCP_TOKEN)) {
    throw new Error('CI E2E acceptance requires E2E_MCP_TOKEN in the accepted synthetic service-token format.')
  }
}

try {
  validateE2eEnvironment()
} catch (error) {
  console.error(error instanceof Error ? error.message : 'CI E2E preflight failed.')
  process.exitCode = 1
}
