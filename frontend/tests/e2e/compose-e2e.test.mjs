import assert from 'node:assert/strict'
import { execFileSync } from 'node:child_process'
import { fileURLToPath } from 'node:url'
import path from 'node:path'
import test from 'node:test'

const repositoryRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../../..')
const e2eComposeFile = path.join(repositoryRoot, 'compose.e2e.yaml')

const composeContractEnvironment = {
  MYSQL_DATABASE: 'compose_contract_database',
  MYSQL_USER: 'compose_contract_user',
  MYSQL_PASSWORD: 'compose-contract-test-value',
  MYSQL_ROOT_PASSWORD: 'compose-contract-test-value',
  IAM_SESSION_DEVELOPMENT_ALLOW_INSECURE_COOKIE: 'true',
  IAM_BOOTSTRAP_USERNAME: 'compose-contract-bootstrap-user',
  IAM_BOOTSTRAP_PASSWORD: 'compose-contract-test-value',
  IAM_BOOTSTRAP_DISPLAY_NAME: 'Compose Contract Bootstrap User',
  E2E_MYSQL_PASSWORD: 'compose-contract-test-value',
  E2E_MYSQL_ROOT_PASSWORD: 'compose-contract-test-value',
  E2E_LEADER_USERNAME: 'compose-contract-e2e-user',
  E2E_LEADER_PASSWORD: 'compose-contract-test-value',
  E2E_BUDGET_USERNAME: 'compose-contract-e2e-user',
  E2E_BUDGET_PASSWORD: 'compose-contract-test-value',
  E2E_CONTRACT_USERNAME: 'compose-contract-e2e-user',
  E2E_CONTRACT_PASSWORD: 'compose-contract-test-value',
  E2E_CONCURRENCY_USERNAME: 'compose-contract-e2e-user',
  E2E_CONCURRENCY_PASSWORD: 'compose-contract-test-value',
  E2E_RESTRICTED_USERNAME: 'compose-contract-e2e-user',
  E2E_RESTRICTED_PASSWORD: 'compose-contract-test-value',
  E2E_MCP_TOKEN: 'compose-contract-test-value',
}

function renderedConfig(composeArguments, environment = {}) {
  const commandEnvironment = { ...process.env }
  delete commandEnvironment.COMPOSE_ENV_FILES
  delete commandEnvironment.COMPOSE_FILE
  delete commandEnvironment.COMPOSE_PROFILES
  delete commandEnvironment.COMPOSE_PROJECT_NAME

  return JSON.parse(execFileSync('docker', [
    'compose', ...composeArguments, 'config', '--format', 'json',
  ], {
    cwd: repositoryRoot,
    encoding: 'utf8',
    env: {
      ...commandEnvironment,
      COMPOSE_DISABLE_ENV_FILE: '1',
      ...composeContractEnvironment,
      ...environment,
    },
  }))
}

function renderedE2eConfig() {
  return renderedConfig(['-f', e2eComposeFile, '--profile', 'e2e'])
}

function renderedDevelopmentConfig(environment = {}) {
  return renderedConfig(['--profile', 'e2e'], environment)
}

test('renders an E2E stack that cannot use development data or host ports', () => {
  const config = renderedE2eConfig()

  assert.equal(config.name, 'smart-business-platform-e2e')
  assert.deepEqual(config.services['mysql-e2e'].volumes, [{
    type: 'volume', source: 'mysql-e2e-data', target: '/var/lib/mysql', volume: {},
  }])
  assert.equal(config.volumes['mysql-data'], undefined)
  assert.deepEqual(config.services.backend.ports ?? [], [])
  assert.deepEqual(config.services.frontend.ports ?? [], [])
  assert.equal(config.services.backend.environment.SPRING_PROFILES_ACTIVE, 'e2e')
  assert.equal(
    config.services.backend.environment.IAM_SESSION_DEVELOPMENTALLOWINSECURECOOKIE,
    'true',
  )
  assert.ok(!Object.hasOwn(
    config.services.backend.environment,
    'IAM_SESSION_DEVELOPMENT_ALLOW_INSECURE_COOKIE',
  ))
  assert.equal(config.services.e2e.environment.SPRING_PROFILES_ACTIVE, 'e2e')
  assert.deepEqual(config.services.e2e.profiles, ['e2e'])

  const e2eVolumes = config.services.e2e.volumes
  assert.deepEqual(e2eVolumes.find((volume) => volume.target === '/source'), {
    type: 'bind',
    source: repositoryRoot,
    target: '/source',
    read_only: true,
    bind: {},
  })
  assert.deepEqual(e2eVolumes.find((volume) => volume.target === '/work/frontend'), {
    type: 'volume',
    source: 'frontend-e2e-workspace',
    target: '/work/frontend',
    volume: {},
  })
  assert.deepEqual(e2eVolumes.find((volume) => volume.target === '/work/frontend/node_modules'), {
    type: 'volume',
    source: 'frontend-e2e-node-modules',
    target: '/work/frontend/node_modules',
    volume: {},
  })
})

test('renders the development stack without a fixture runner', () => {
  const config = renderedDevelopmentConfig()

  assert.equal(config.services.e2e, undefined)
  assert.equal(config.services.backend.environment.SPRING_PROFILES_ACTIVE, 'dev')
  assert.ok(config.volumes['mysql-data'])
})

test('maps host-readable bootstrap values to canonical Spring Boot environment keys', () => {
  const config = renderedDevelopmentConfig({
    IAM_SESSION_DEVELOPMENT_ALLOW_INSECURE_COOKIE: 'false',
    IAM_BOOTSTRAP_DISPLAY_NAME: 'Compose Contract Display Name',
  })
  const backendEnvironment = config.services.backend.environment

  assert.equal(backendEnvironment.IAM_SESSION_DEVELOPMENTALLOWINSECURECOOKIE, 'false')
  assert.equal(backendEnvironment.IAM_BOOTSTRAP_DISPLAYNAME, 'Compose Contract Display Name')
  assert.ok(!Object.hasOwn(
    backendEnvironment,
    'IAM_SESSION_DEVELOPMENT_ALLOW_INSECURE_COOKIE',
  ))
  assert.ok(!Object.hasOwn(backendEnvironment, 'IAM_BOOTSTRAP_DISPLAY_NAME'))
})

test('keeps the development stack on dev even if an E2E profile is supplied', () => {
  const config = renderedDevelopmentConfig({ SPRING_PROFILES_ACTIVE: 'e2e' })

  assert.equal(config.services.backend.environment.SPRING_PROFILES_ACTIVE, 'dev')
})
