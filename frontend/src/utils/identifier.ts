/**
 * 生成 UUID。
 *
 * `crypto.randomUUID()` 只在安全上下文（HTTPS 或 localhost）暴露，用 `http://内网IP:端口`
 * 访问时它是 undefined，直接调用会让「确认写入」等按钮整段失败，因此这里优先用它，
 * 不可用时退到同样可用的 `crypto.getRandomValues` 自行拼 UUID v4。
 */
export function uuid(): string {
  const crypto = globalThis.crypto
  if (typeof crypto?.randomUUID === 'function') return crypto.randomUUID()
  const bytes = crypto?.getRandomValues?.(new Uint8Array(16))
  if (!bytes) return `${Date.now().toString(16)}${Math.random().toString(16).slice(2, 10)}`
  bytes[6] = (bytes[6] & 0x0f) | 0x40
  bytes[8] = (bytes[8] & 0x3f) | 0x80
  const hex = Array.from(bytes, byte => byte.toString(16).padStart(2, '0'))
  return [hex.slice(0, 4), hex.slice(4, 6), hex.slice(6, 8), hex.slice(8, 10), hex.slice(10, 16)]
    .map(part => part.join('')).join('-')
}
