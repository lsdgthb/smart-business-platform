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
.login-page { display: grid; min-height: 100vh; place-items: center; padding: 1.5rem; background: #f5f7fa; color: #172033; font-family: Arial, sans-serif; }
.login-card { display: grid; width: min(100%, 24rem); gap: 1rem; padding: 2rem; border: 1px solid #d9dee8; border-radius: 0.75rem; background: #fff; box-shadow: 0 0.5rem 1.5rem rgb(23 32 51 / 8%); }
.eyebrow, h1, .hint { margin: 0; }
.eyebrow { color: #4361ee; font-size: 0.875rem; font-weight: 700; }
.hint { color: #526070; font-size: 0.9rem; }
label { display: grid; gap: 0.4rem; font-weight: 600; }
input { box-sizing: border-box; width: 100%; padding: 0.65rem; border: 1px solid #aeb8c8; border-radius: 0.35rem; font: inherit; }
button { border: 0; border-radius: 0.35rem; padding: 0.7rem 1rem; background: #2749c9; color: #fff; cursor: pointer; font: inherit; font-weight: 700; }
button:disabled { cursor: wait; opacity: 0.7; }
.error { margin: 0; color: #b42318; }
</style>
