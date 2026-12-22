import { afterEach, describe, expect, it } from 'vitest'

import { uuid } from './identifier'

const original = Object.getOwnPropertyDescriptor(globalThis, 'crypto')

function stubCrypto(descriptor: PropertyDescriptor) {
  Object.defineProperty(globalThis, 'crypto', descriptor)
}

afterEach(() => {
  if (original) Object.defineProperty(globalThis, 'crypto', original)
  else delete (globalThis as { crypto?: Crypto }).crypto
})

describe('uuid', () => {
  it('优先使用随机 UUID 接口', () => {
    stubCrypto({ value: { randomUUID: () => 'aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee' } as unknown as Crypto, configurable: true })
    expect(uuid()).toBe('aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee')
  })

  // HTTP 内网访问（如 http://172.20.10.10:8088）时 randomUUID 不存在，确认写入不能再依赖它。
  it('非安全上下文退化为 getRandomValues 并生成合法 UUID 形状', () => {
    stubCrypto({
      value: { getRandomValues: (buffer: Uint8Array) => buffer.fill(0xab) } as unknown as Crypto,
      configurable: true,
    })
    const value = uuid()
    expect(value).toMatch(/^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/)
    // 后端幂等键要求首字符为字母数字，其余限 [A-Za-z0-9._-]。
    expect(value).toMatch(/^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$/)
  })

  it('连随机接口都没有时仍返回可用标识', () => {
    stubCrypto({ value: {} as Crypto, configurable: true })
    const first = uuid()
    const second = uuid()
    expect(first).toMatch(/^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$/)
    expect(first).not.toBe(second)
  })
})
