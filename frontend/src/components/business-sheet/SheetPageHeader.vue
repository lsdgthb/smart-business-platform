<script setup lang="ts">
import type { EditGrantState } from '@/app/useEditGrant'

defineProps<{
  title: string
  description: string
  grantState: EditGrantState
  canRequestEdit: boolean
  editable: boolean
  dirty: boolean
  pendingEdit?: boolean
  saving: boolean
  saveDisabled: boolean
}>()

defineEmits<{ requestEdit: []; save: []; discard: [] }>()
</script>

<template>
  <header class="sheet-heading">
    <div>
      <h1>{{ title }}</h1>
      <p>{{ description }}</p>
    </div>
    <div class="sheet-actions">
      <span data-testid="sheet-edit-state" class="edit-state" :class="{ active: editable, expired: canRequestEdit && grantState === 'expired' }" role="status">
        {{ editable ? '编辑权限有效' : canRequestEdit && grantState === 'expired' ? '编辑授权已到期' : '只读模式' }}
      </span>
      <button v-if="canRequestEdit" type="button" data-testid="edit-grant-open" class="platform-button primary" @click="$emit('requestEdit')">
        {{ grantState === 'active' ? '续期编辑' : '开启编辑' }}
      </button>
      <slot />
      <button type="button" class="platform-button primary" data-testid="sheet-save" :disabled="!dirty || saving || saveDisabled" @click="$emit('save')">
        {{ saving ? '正在保存' : dirty ? '保存 *' : '保存' }}
      </button>
      <button v-if="dirty || pendingEdit" type="button" class="platform-button" :disabled="saving" @click="$emit('discard')">放弃草稿</button>
    </div>
  </header>
</template>

<style scoped>
.sheet-heading { display: flex; justify-content: space-between; align-items: flex-start; gap: 12px; }
.sheet-heading h1 { margin: 0 0 5px; font-size: 22px; line-height: 1.3; font-weight: 650; letter-spacing: .01em; }
.sheet-heading p { max-width: 65ch; color: var(--platform-muted); font-size: 13px; line-height: 1.6; }
.sheet-actions { display: flex; flex-wrap: wrap; gap: 9px; align-items: center; }
.edit-state { border-radius: var(--platform-radius-sm); padding: 7px 11px; background: var(--platform-tint); color: var(--platform-muted); font-size: 12px; font-weight: 550; white-space: nowrap; }
.edit-state.active { background: #e6f7ee; color: #0c6e40; }
.edit-state.expired { background: #fff8e8; color: var(--platform-gold); }
@media (max-width: 850px) { .sheet-heading { flex-direction: column; gap: 8px; } }
</style>
