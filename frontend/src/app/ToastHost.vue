<script setup lang="ts">
import { useToast } from '@/app/toast'

const toast = useToast()
</script>

<template>
  <div class="toast-host" aria-live="polite" aria-atomic="false">
    <transition-group name="toast">
      <div v-for="item in toast.items" :key="item.id" class="toast" :class="`toast--${item.kind}`" :role="item.kind === 'error' ? 'alert' : 'status'">
        <span class="toast__icon" aria-hidden="true">
          <svg v-if="item.kind === 'success'" viewBox="0 0 20 20" width="16" height="16" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M4 10.5l3.5 3.5L16 5.5" /></svg>
          <svg v-else-if="item.kind === 'error'" viewBox="0 0 20 20" width="16" height="16" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M10 5v6" /><circle cx="10" cy="14.5" r="0.6" fill="currentColor" /></svg>
          <svg v-else viewBox="0 0 20 20" width="16" height="16" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M10 9v6" /><circle cx="10" cy="5.5" r="0.6" fill="currentColor" /></svg>
        </span>
        <span class="toast__text">{{ item.text }}</span>
        <button type="button" class="toast__close" aria-label="关闭提示" @click="toast.dismiss(item.id)">
          <svg viewBox="0 0 20 20" width="14" height="14" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round"><path d="M5.5 5.5l9 9M14.5 5.5l-9 9" /></svg>
        </button>
      </div>
    </transition-group>
  </div>
</template>

<style scoped>
.toast-host { position: fixed; top: 16px; right: 20px; z-index: 1000; display: flex; flex-direction: column; gap: 10px; align-items: flex-end; pointer-events: none; }
.toast { display: flex; align-items: center; gap: 10px; min-width: 220px; max-width: 420px; padding: 11px 12px 11px 14px; border-radius: var(--platform-radius); background: var(--platform-card); border: 1px solid var(--platform-line); border-left: 4px solid var(--platform-blue); box-shadow: 0 6px 16px rgba(17,37,75,.12), 0 2px 6px rgba(17,37,75,.08); pointer-events: auto; }
.toast__icon { display: inline-grid; place-items: center; flex: 0 0 22px; width: 22px; height: 22px; border-radius: 50%; color: #fff; background: var(--platform-blue); }
.toast__text { flex: 1; font-size: 13.5px; font-weight: 550; color: var(--platform-ink); line-height: 1.4; }
.toast__close { display: inline-grid; place-items: center; flex: 0 0 24px; width: 24px; height: 24px; border: 0; border-radius: 6px; background: transparent; color: var(--platform-muted); cursor: pointer; }
.toast__close:hover { background: #eef2f8; color: var(--platform-ink); }
.toast--success { border-left-color: #17a673; }
.toast--success .toast__icon { background: #17a673; }
.toast--error { border-left-color: var(--platform-danger); }
.toast--error .toast__icon { background: var(--platform-danger); }
.toast--info { border-left-color: var(--platform-blue); }
.toast-enter-active, .toast-leave-active { transition: opacity .22s ease, transform .22s ease; }
.toast-enter-from, .toast-leave-to { opacity: 0; transform: translateX(24px); }
.toast-leave-active { position: absolute; }
@media (max-width: 520px) { .toast-host { left: 12px; right: 12px; align-items: stretch; } .toast { max-width: none; } }
</style>
