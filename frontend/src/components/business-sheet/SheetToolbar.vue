<script setup lang="ts">
defineProps<{
  dirty: boolean
  saving?: boolean
  saveDisabled?: boolean
}>()

defineEmits<{ save: []; discard: [] }>()
</script>

<template>
  <div data-testid="sheet-toolbar" class="sheet-toolbar" role="toolbar" aria-label="整表操作">
    <slot name="leading" />
    <div class="actions">
      <button type="button" data-testid="sheet-save" :disabled="!dirty || saving || saveDisabled" @click="$emit('save')">
        {{ saving ? '正在保存' : '保存变更' }}
      </button>
      <button type="button" class="secondary" :disabled="!dirty || saving" @click="$emit('discard')">放弃草稿</button>
    </div>
  </div>
</template>

<style scoped>
.sheet-toolbar { display: flex; align-items: center; justify-content: space-between; gap: .75rem; min-height: 2.75rem; padding: .5rem .75rem; border: 1px solid #334155; background: #182333; color: #e5edf6; }
.actions { display: flex; gap: .5rem; margin-left: auto; }
button { min-height: 2.25rem; border: 1px solid #6ea8d8; border-radius: .2rem; padding: .35rem .7rem; background: #2c6eaa; color: #fff; font: inherit; font-weight: 700; cursor: pointer; }
button.secondary { border-color: var(--platform-muted); background: transparent; color: #d8e1eb; }
button:disabled { cursor: not-allowed; opacity: .55; }
button:focus-visible { outline: 3px solid #f4c95d; outline-offset: 2px; }
@media (max-width: 640px) { .sheet-toolbar { align-items: stretch; flex-direction: column; } .actions { margin-left: 0; } }
</style>
