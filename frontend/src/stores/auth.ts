import { defineStore } from 'pinia'

export interface DataScopeSummary {
  kind: 'ALL' | 'DEPARTMENT' | 'BUSINESS_GROUP' | 'OWNER' | 'NONE'
  departmentIds: string[]
  businessGroupIds: string[]
  ownerIds: string[]
}

export interface CurrentUser {
  userId: string
  displayName: string
  roles: string[]
  permissions: string[]
  dataScope: DataScopeSummary
  editGrantExpiresAt: string | null
  /** CODE = 管理员已生成验证码式编辑密码；LOGIN = 用登录密码二次校验。 */
  editGrantMode?: 'LOGIN' | 'CODE'
}

interface CsrfToken {
  token: string
  headerName: string
}

async function requestCsrf(): Promise<CsrfToken> {
  const response = await fetch('/api/v1/auth/csrf', { credentials: 'same-origin' })
  if (!response.ok) {
    throw new Error('无法建立安全请求。')
  }
  return (await response.json()) as CsrfToken
}

async function problemMessage(response: Response, fallback: string): Promise<string> {
  const body = (await response.json().catch(() => null)) as { code?: string } | null
  return body?.code === 'AUTH_REQUIRED' ? '账号或密码不正确。' : fallback
}

const editGrantMessages = {
  csrf: '无法建立安全请求。',
  forbidden: '当前密码验证未通过，请重试。',
  rateLimited: '操作过于频繁，请稍后再试。',
  deadlinePassed: '管理员设置的授权截止时间已过，请联系管理员调整。',
  network: '网络连接异常，请检查网络后重试。',
  invalidResponse: '授权响应无效，请稍后重试。',
  unavailable: '暂时无法启用编辑，请稍后再试。',
} as const

const safeEditGrantMessages = new Set<string>(Object.values(editGrantMessages))

/** Converts only known-safe grant failures to UI copy, never an arbitrary Error message. */
export function editGrantUserMessage(reason: unknown): string {
  return reason instanceof Error && safeEditGrantMessages.has(reason.message)
    ? reason.message
    : editGrantMessages.unavailable
}

/**
 * This store retains only non-sensitive current-session display and authorization data in memory.
 * It intentionally has no persistence plugin and never stores passwords, CSRF values, or tokens.
 */
export const useAuthStore = defineStore('auth', {
  state: () => ({
    currentUser: null as CurrentUser | null,
    loading: false,
  }),
  getters: {
    isAuthenticated: (state) => state.currentUser !== null,
  },
  actions: {
    async loadCurrentUser(): Promise<void> {
      this.loading = true
      try {
        const response = await fetch('/api/v1/auth/me', { credentials: 'same-origin' })
        this.currentUser = response.ok ? ((await response.json()) as CurrentUser) : null
      } finally {
        this.loading = false
      }
    },
    async login(username: string, password: string): Promise<void> {
      const csrf = await requestCsrf()
      try {
        const response = await fetch('/api/v1/auth/login', {
          method: 'POST',
          credentials: 'same-origin',
          headers: {
            'Content-Type': 'application/json',
            [csrf.headerName]: csrf.token,
          },
          body: JSON.stringify({ username, password }),
        })
        if (!response.ok) {
          throw new Error(await problemMessage(response, '登录暂时不可用。'))
        }
        this.currentUser = (await response.json()) as CurrentUser
      } finally {
        // Keep the CSRF value only in this function-local variable for one request.
        csrf.token = ''
      }
    },
    async logout(): Promise<void> {
      const csrf = await requestCsrf()
      try {
        const response = await fetch('/api/v1/auth/logout', {
          method: 'POST',
          credentials: 'same-origin',
          headers: { [csrf.headerName]: csrf.token },
        })
        if (!response.ok) {
          throw new Error(await problemMessage(response, '退出登录失败。'))
        }
        this.currentUser = null
      } finally {
        csrf.token = ''
      }
    },
    async grantEdit(password: string): Promise<void> {
      let csrf: CsrfToken | null = null
      let submittedPassword = password
      password = ''
      try {
        csrf = await requestCsrf()
        let response: Response
        try {
          response = await fetch('/api/v1/auth/edit-grant', {
            method: 'POST',
            credentials: 'same-origin',
            headers: {
              'Content-Type': 'application/json',
              [csrf.headerName]: csrf.token,
            },
            body: JSON.stringify({ password: submittedPassword }),
          })
        } catch {
          throw new Error(editGrantMessages.network)
        }
        if (!response.ok) {
          if (response.status === 403) throw new Error(editGrantMessages.forbidden)
          if (response.status === 429) throw new Error(editGrantMessages.rateLimited)
          if (response.status === 422) throw new Error(editGrantMessages.deadlinePassed)
          throw new Error(editGrantMessages.unavailable)
        }
        const payload = (await response.json().catch(() => null)) as { expiresAt?: unknown } | null
        if (typeof payload?.expiresAt !== 'string' || payload.expiresAt.length === 0) {
          throw new Error(editGrantMessages.invalidResponse)
        }
        if (this.currentUser) this.currentUser.editGrantExpiresAt = payload.expiresAt
      } catch (reason) {
        throw new Error(editGrantUserMessage(reason))
      } finally {
        submittedPassword = ''
        if (csrf) csrf.token = ''
      }
    },
  },
})
