<script setup lang="ts">
import { computed } from 'vue'

import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
const canViewAudit = computed(() => auth.currentUser?.permissions.includes('IAM_ADMIN') ?? false)
</script>

<template>
  <main v-if="canViewAudit" data-testid="audit-page-unavailable" class="unavailable-page" aria-labelledby="audit-page-title">
    <p class="eyebrow">管理</p>
    <h1 id="audit-page-title">审计</h1>
    <p role="status">当前版本不可用：服务端尚未提供经过授权和脱敏的审计查询 API。</p>
    <p>审计事件继续仅由服务端写入；平台不会向浏览器暴露内部审计数据，也不会显示伪造事件。</p>
  </main>
</template>

<style scoped>
.unavailable-page { display: grid; gap: .75rem; max-width: 52rem; margin: 0 auto; padding: 2rem; color: #172033; font-family: Arial, sans-serif; }
.eyebrow, h1, p { margin: 0; }
.eyebrow { color: #4361ee; font-size: .875rem; font-weight: 700; }
[role="status"] { border-left: 4px solid #a26a00; padding-left: .75rem; color: #6d4800; font-weight: 700; }
</style>
