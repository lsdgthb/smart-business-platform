<script setup lang="ts">
defineProps<{
  dirty: boolean
  changedRows: number
  validationCount?: number
  version?: string
  displayCount?: number
  saveConfirmed?: boolean
}>()
</script>

<template>
  <footer data-testid="sheet-status-bar" class="sheet-status-bar" aria-live="polite">
    <span v-if="displayCount !== undefined">显示 {{ displayCount }} 行</span>
    <span data-testid="sheet-dirty">{{ dirty ? `未保存：${changedRows} 条记录有变更` : saveConfirmed ? '已保存' : '没有修改' }}</span>
    <span v-if="validationCount" class="validation">{{ validationCount }} 项待处理校验错误</span>
    <span v-if="version" data-testid="sheet-version" class="visually-hidden" aria-hidden="true">版本 {{ version }}</span>
  </footer>
</template>

<style scoped>
.sheet-status-bar { display: flex; flex-wrap: wrap; gap: 8px 15px; padding: 9px 12px; color: var(--platform-muted); font-size: 11px; }
.validation { color: #755009; font-weight: 700; }
</style>
