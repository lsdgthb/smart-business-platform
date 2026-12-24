<script setup lang="ts">
import { onBeforeUnmount, onMounted, watch } from 'vue'

import AppLayout from '@/app/AppLayout.vue'
import ConfirmDialog from '@/app/ConfirmDialog.vue'
import ToastHost from '@/app/ToastHost.vue'
import { createApplicationRouter } from '@/app/router'
import { landingRoute } from '@/app/permission'
import LoginPage from '@/features/auth/LoginPage.vue'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
const router = createApplicationRouter()

onMounted(() => {
  void auth.loadCurrentUser()
})

watch(() => auth.currentUser?.userId, (userId) => {
  if (userId && router.currentRoute.value.id === 'home') {
    router.replace(landingRoute(auth.currentUser?.permissions ?? []))
  }
}, { immediate: true })

onBeforeUnmount(router.destroy)
</script>

<template>
  <ToastHost />
  <ConfirmDialog />
  <LoginPage v-if="!auth.isAuthenticated" />
  <AppLayout v-else :router="router" />
</template>
