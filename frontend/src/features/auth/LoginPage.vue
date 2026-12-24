<script setup lang="ts">
import { ref } from 'vue'

import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
const username = ref('')
const password = ref('')
const error = ref('')
const submitting = ref(false)

async function submit() {
  if (submitting.value) return
  error.value = ''
  submitting.value = true
  try {
    await auth.login(username.value, password.value)
  } catch (reason) {
    error.value = reason instanceof Error ? reason.message : '登录暂时不可用。'
  } finally {
    password.value = ''
    submitting.value = false
  }
}
</script>

<template>
  <main class="login-page" aria-labelledby="login-title">
    <form class="login-card" @submit.prevent="submit">
      <p class="eyebrow">数智经营平台</p>
      <h1 id="login-title" data-testid="login-title">登录</h1>
      <p class="hint">使用组织分配的本地账号继续。</p>
      <label>
        账号
        <input v-model="username" name="username" autocomplete="username" required maxlength="128" />
      </label>
      <label>
        密码
        <input v-model="password" name="password" type="password" autocomplete="current-password" required maxlength="1024" />
      </label>
      <p v-if="error" class="error" role="alert">{{ error }}</p>
      <button type="submit" :disabled="submitting">{{ submitting ? '正在验证…' : '登录' }}</button>
    </form>
  </main>
</template>

<style scoped>
.login-page { display: grid; min-height: 100vh; place-items: center; padding: 1.5rem; background: linear-gradient(135deg, #edf2f9, #e3ebf5); color: var(--platform-ink); }
.login-card {
  position: relative; overflow: hidden; display: grid; gap: 1rem;
  width: min(100%, 42rem); padding: 2.5rem 2.5rem 2.5rem 17rem;
  border: 1px solid var(--platform-line); border-radius: 14px; background: #fff;
  box-shadow: 0 8px 30px rgba(23,45,84,.12);
}
.login-card::before {
  content: ''; position: absolute; inset: 0 auto 0 0; width: 14rem;
  background: linear-gradient(180deg, #1a3a6b, #0d2240) center / 72px no-repeat;
  /* 用 SVG logo 做矢量建筑插图 */
  background-image: url("data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 32 34'%3E%3Cpath fill='%23336ce1' d='M1 7L16 0l15 7-15 7Z'/%3E%3Cpath fill='%2319aac9' d='M1 11l15 7 15-7v6l-15 7-15-7z'/%3E%3Cpath fill='%2367b8e0' d='M1 21l15 7 15-7v5l-15 7-15-7z'/%3E%3C/svg%3E"), linear-gradient(180deg, #1a3a6b, #0d2240);
  background-size: 72px, cover;
  border-radius: 14px 0 0 14px;
}
.eyebrow, h1, .hint { margin: 0; }
.eyebrow { color: var(--platform-blue); font-size: .875rem; font-weight: 700; }
h1 { font-size: 1.5rem; font-weight: 700; }
.hint { color: var(--platform-muted); font-size: .9rem; }
label { display: grid; gap: .4rem; font-weight: 600; font-size: .9rem; }
input { box-sizing: border-box; width: 100%; min-height: 44px; padding: .55rem .9rem; border: 1px solid #cbd5e1; border-radius: 8px; font: inherit; transition: border .12s, box-shadow .12s; }
input:focus { border-color: #3b82f6; box-shadow: 0 0 0 3px rgba(59,130,246,.15); outline: none; }
button { border: 0; border-radius: 8px; min-height: 44px; padding: .65rem 1rem; background: var(--platform-blue); color: #fff; cursor: pointer; font: inherit; font-weight: 600; transition: background .12s; }
button:hover:not(:disabled) { background: #1a4daa; }
button:disabled { cursor: wait; opacity: .6; }
.error { margin: 0; color: var(--platform-danger); }
@media (max-width: 640px) { .login-card { padding: 1.5rem; } .login-card::before { display: none; } }
</style>
