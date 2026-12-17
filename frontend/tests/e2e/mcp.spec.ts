import { expect, test } from '@playwright/test'

import { ALLOWED_INCIDENT_TITLE, OUTSIDE_SCOPE_INCIDENT_TITLE } from './fixtures.mjs'

const token = process.env.E2E_MCP_TOKEN!

function rpc(id: number, method: string, params: object): object {
  return { jsonrpc: '2.0', id, method, params }
}

test('uses a restricted environment-provided service account for MCP initialization, listing, and querying', async ({ request }) => {
  const headers = { Authorization: `Bearer ${token}` }

  const initialize = await request.post('/mcp/v1/business-platform', {
    headers,
    data: rpc(1, 'initialize', { protocolVersion: '2025-06-18', capabilities: {}, clientInfo: { name: 'e2e', version: '1' } }),
  })
  expect(initialize.ok()).toBeTruthy()
  const initializedBody = await initialize.json() as { jsonrpc?: string; id?: number; result?: { serverInfo?: { name?: string } } }
  expect(initializedBody).toMatchObject({ jsonrpc: '2.0', id: 1, result: { serverInfo: { name: 'smart-business-platform' } } })

  const listed = await request.post('/mcp/v1/business-platform', { headers, data: rpc(2, 'tools/list', {}) })
  expect(listed.ok()).toBeTruthy()
  const listedBody = await listed.json() as { result?: { tools?: Array<{ name?: string }> } }
  expect(listedBody.result?.tools?.map((candidate) => candidate.name)).toEqual(['business_records_query'])

  const queried = await request.post('/mcp/v1/business-platform', {
    headers,
    data: rpc(3, 'tools/call', { name: 'business_records_query', arguments: { recordType: 'INCIDENT', year: 2026, limit: 10 } }),
  })
  expect(queried.ok()).toBeTruthy()
  const queryBody = await queried.json() as { result?: { isError?: boolean; content?: Array<{ text?: string }> } }
  expect(queryBody.result?.isError).toBe(false)
  expect(queryBody.result?.content).toHaveLength(1)
  const text = queryBody.result?.content?.[0]?.text ?? ''
  expect(text).toContain(ALLOWED_INCIDENT_TITLE)
  expect(text).not.toContain(OUTSIDE_SCOPE_INCIDENT_TITLE)
})
