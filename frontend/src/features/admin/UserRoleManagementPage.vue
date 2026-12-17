<script setup lang="ts">
import { computed } from 'vue'

import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
const canManageUsers = computed(() => auth.currentUser?.permissions.includes('IAM_ADMIN') ?? false)
</script>

<template>
  <main v-if="canManageUsers" data-testid="user-role-management-unavailable" class="unavailable-page" aria-labelledby="user-role-title">
    <p class="eyebrow">管理</p>
    <h1 id="user-role-title">用户角色</h1>
    <p role="status">当前版本不可用：服务端尚未提供经过授权的用户与角色管理 API。</p>
    <p>平台不会在浏览器中读取内部 IAM 数据，也不会伪造用户、角色或权限记录。请通过受控部署运维流程完成相关管理。</p>
  </main>
</template>

<style scoped>
.unavailable-page { display: grid; gap: .75rem; max-width: 52rem; margin: 0 auto; padding: 2rem; color: #172033; font-family: Arial, sans-serif; }
.eyebrow, h1, p { margin: 0; }
.eyebrow { color: #4361ee; font-size: .875rem; font-weight: 700; }
[role="status"] { border-left: 4px solid #a26a00; padding-left: .75rem; color: #6d4800; font-weight: 700; }
</style>
