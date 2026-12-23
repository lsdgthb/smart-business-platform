import type {
  CreateManagedUserRequestWritable,
  DeletedManagedUser,
  ManagedUser,
  ManagedUserPage,
  ResetManagedUserPasswordRequestWritable,
  UpdateManagedUserRequest,
} from '@/api/generated/types.gen'

interface CsrfToken { token: string; headerName: string }

export class UserManagementApiError extends Error {
  constructor(readonly status: number, readonly code: string | null) {
    super(code ?? '用户操作未完成。')
  }
}

async function jsonOrThrow<T>(response: Response): Promise<T> {
  if (!response.ok) {
    const problem = await response.json().catch(() => null) as { code?: string } | null
    throw new UserManagementApiError(response.status, problem?.code ?? null)
  }
  return response.json() as Promise<T>
}

async function csrf(): Promise<CsrfToken> {
  return jsonOrThrow<CsrfToken>(await fetch('/api/v1/auth/csrf', { credentials: 'same-origin' }))
}

function idempotencyKey(prefix: string): string {
  return globalThis.crypto?.randomUUID?.() ?? `${prefix}-${Date.now()}-${Math.random().toString(36).slice(2)}`
}

async function write<T>(path: string, method: 'POST' | 'PATCH' | 'DELETE', body?: object): Promise<T> {
  const token = await csrf()
  try {
    const response = await fetch(path, {
      method,
      credentials: 'same-origin',
      headers: {
        ...(body ? { 'Content-Type': 'application/json' } : {}),
        'Idempotency-Key': idempotencyKey('user-admin'),
        [token.headerName]: token.token,
      },
      ...(body ? { body: JSON.stringify(body) } : {}),
    })
    return jsonOrThrow<T>(response)
  } finally {
    token.token = ''
  }
}

export async function listUsers(keyword = '', page = 1, pageSize = 20): Promise<ManagedUserPage> {
  const params = new URLSearchParams({ keyword, page: String(page), pageSize: String(pageSize) })
  return jsonOrThrow<ManagedUserPage>(
    await fetch(`/api/v1/admin/users?${params.toString()}`, { credentials: 'same-origin' }),
  )
}

export function createUser(request: CreateManagedUserRequestWritable): Promise<ManagedUser> {
  return write('/api/v1/admin/users', 'POST', request)
}

export function updateUser(id: string, request: UpdateManagedUserRequest): Promise<ManagedUser> {
  return write(`/api/v1/admin/users/${id}`, 'PATCH', request)
}

export function resetUserPassword(id: string, request: ResetManagedUserPasswordRequestWritable): Promise<ManagedUser> {
  return write(`/api/v1/admin/users/${id}/reset-password`, 'POST', request)
}

export function deleteUser(id: string, version: string): Promise<DeletedManagedUser> {
  return write(`/api/v1/admin/users/${id}?version=${encodeURIComponent(version)}`, 'DELETE')
}
