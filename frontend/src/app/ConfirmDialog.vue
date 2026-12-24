<script setup lang="ts">
import { onBeforeUnmount, onMounted } from 'vue'

import { useConfirm } from '@/app/confirm'

const confirm = useConfirm()

function onKeydown(event: KeyboardEvent): void {
  if (!confirm.state.open) return
  if (event.key === 'Escape') confirm.respond(false)
  else if (event.key === 'Enter') confirm.respond(true)
}

onMounted(() => window.addEventListener('keydown', onKeydown))
onBeforeUnmount(() => window.removeEventListener('keydown', onKeydown))
</script>

<template>
  <div v-if="confirm.state.open" class="confirm-mask" role="presentation" @click.self="confirm.respond(false)">
    <section class="confirm-dialog" role="alertdialog" aria-modal="true" aria-labelledby="confirm-title" aria-describedby="confirm-message">
      <h2 id="confirm-title">{{ confirm.state.title }}</h2>
      <p id="confirm-message">{{ confirm.state.message }}</p>
      <div class="confirm-actions">
        <button type="button" class="confirm-cancel" @click="confirm.respond(false)">{{ confirm.state.cancelText }}</button>
        <button type="button" :class="['confirm-ok', confirm.state.tone === 'danger' ? 'is-danger' : '']" @click="confirm.respond(true)">{{ confirm.state.confirmText }}</button>
      </div>
    </section>
  </div>
</template>

<style scoped>
.confirm-mask { position: fixed; inset: 0; z-index: 1100; display: grid; place-items: center; padding: 20px; background: rgb(14 24 42 / 44%); }
.confirm-dialog { display: grid; gap: 12px; width: min(420px, 94vw); padding: 22px 24px; border: 1px solid var(--platform-line); border-radius: var(--platform-radius); background: var(--platform-card); box-shadow: 0 16px 44px rgba(14,24,42,.24); }
.confirm-dialog h2 { margin: 0; font-size: 17px; font-weight: 700; color: var(--platform-ink); }
.confirm-dialog p { margin: 0; font-size: 14px; line-height: 1.6; color: #43536b; }
.confirm-actions { display: flex; justify-content: flex-end; gap: 10px; margin-top: 4px; }
.confirm-actions button { min-height: 38px; padding: 7px 18px; border-radius: var(--platform-radius-sm); font: inherit; font-weight: 600; cursor: pointer; }
.confirm-cancel { border: 1px solid var(--platform-line); background: #fff; color: #344d6e; }
.confirm-cancel:hover { background: #f2f5fa; }
.confirm-ok { border: 1px solid var(--platform-blue); background: var(--platform-blue); color: #fff; }
.confirm-ok:hover { background: #1a4daa; }
.confirm-ok.is-danger { border-color: var(--platform-danger); background: var(--platform-danger); }
.confirm-ok.is-danger:hover { background: #9c2c24; }
</style>
