<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'

import { editGrantUserMessage, useAuthStore } from '@/stores/auth'

const emit = defineEmits<{ close: [] }>()

const auth = useAuthStore()
const password = ref('')
const error = ref('')
const submitting = ref(false)
const passwordInput = ref<HTMLInputElement>()
let submittedPassword = ''

const codeMode = computed(() => auth.currentUser?.editGrantMode === 'CODE')

function clearPasswordInput(): void {
  password.value = ''
  if (passwordInput.value) passwordInput.value.value = ''
}

function clearPassword(): void {
  clearPasswordInput()
  submittedPassword = ''
}

function close(): void {
  if (submitting.value) return
  clearPassword()
  error.value = ''
  emit('close')
}

async function submit(): Promise<void> {
  if (submitting.value) return
  error.value = ''
  submittedPassword = password.value
  clearPasswordInput()
  if (!submittedPassword) {
    error.value = codeMode.value ? '请输入编辑授权码后继续。' : '请输入当前密码后继续。'
    return
  }

  submitting.value = true
  try {
    await auth.grantEdit(submittedPassword)
    submitting.value = false
    close()
  } catch (reason) {
    error.value = editGrantUserMessage(reason)
  } finally {
    clearPassword()
    submitting.value = false
  }
}

onMounted(() => {
  void nextTick(() => passwordInput.value?.focus())
})
onBeforeUnmount(clearPassword)
</script>

<template>
  <section
    data-testid="edit-grant-dialog"
    class="edit-grant-dialog"
    role="dialog"
    aria-modal="true"
    aria-labelledby="edit-grant-title"
    @keydown.esc="close"
  >
    <form class="edit-grant-card" @submit.prevent="submit">
      <h2 id="edit-grant-title">启用编辑</h2>
      <p v-if="codeMode">为保护业务数据，请输入管理员生成的编辑授权码。授权有效期由管理员设置。</p>
      <p v-else>为保护业务数据，请再次输入当前密码。授权仅在本次会话中短暂有效。</p>
      <label>
        {{ codeMode ? '编辑授权码' : '当前密码' }}
        <input
          ref="passwordInput"
          v-model="password"
          data-testid="edit-grant-password"
          name="edit-grant-password"
          :type="codeMode ? 'text' : 'password'"
          :autocomplete="codeMode ? 'off' : 'current-password'"
          required
          maxlength="1024"
          :disabled="submitting"
        />
      </label>
      <p data-testid="edit-grant-status" class="edit-grant-status" :role="error ? 'alert' : 'status'" aria-live="polite">{{ submitting ? '正在验证编辑授权，请勿关闭窗口。' : error }}</p>
      <div class="edit-grant-actions">
        <button type="button" :disabled="submitting" @click="close">取消</button>
        <button data-testid="edit-grant-submit" type="submit" :disabled="submitting">{{ submitting ? '正在验证…' : '启用编辑' }}</button>
      </div>
    </form>
  </section>
</template>

<style scoped>
.edit-grant-dialog { position: fixed; z-index: 100; inset: 0; display: grid; place-items: center; padding: 1.5rem; background: rgb(23 32 51 / 45%); }
.edit-grant-card { display: grid; width: min(100%, 27rem); gap: 1rem; padding: 1.5rem; border: 1px solid var(--platform-line); border-radius: .5rem; background: #fff; box-shadow: 0 .75rem 2rem rgb(23 32 51 / 25%); }
.edit-grant-card h2, .edit-grant-card p { margin: 0; }
.edit-grant-card > p { color: var(--platform-muted); }
label { display: grid; gap: .4rem; font-weight: 700; }
input { box-sizing: border-box; width: 100%; padding: .65rem; border: 1px solid var(--platform-line); border-radius: .35rem; font: inherit; }
.edit-grant-status { min-height: 1.25rem; color: var(--platform-danger); }
.edit-grant-actions { display: flex; justify-content: flex-end; gap: .5rem; }
button { border: 0; border-radius: .35rem; padding: .6rem .8rem; color: #fff; background: var(--platform-blue); font: inherit; font-weight: 700; cursor: pointer; }
button[type="button"] { color: var(--platform-ink); background: #e9edf3; }
button:disabled { cursor: wait; opacity: .7; }
button:focus-visible, input:focus-visible { outline: 3px solid #f1bd3e; outline-offset: 2px; }
</style>
