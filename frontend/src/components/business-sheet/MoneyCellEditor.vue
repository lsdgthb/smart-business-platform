<script setup lang="ts">
import { nextTick, ref } from 'vue'

import { formatCents, parseToCents } from '@/utils/money'

const props = defineProps<{
  value?: string | null
  params?: { value?: string | null }
}>()

const input = ref<HTMLInputElement | null>(null)
const cents = props.value ?? props.params?.value
const text = ref(cents == null ? '' : formatCents(BigInt(cents), 'yuan'))

function getValue(): string {
  const value = text.value.trim()
  return value === '' ? '' : parseToCents(value, 'yuan').toString()
}

function afterGuiAttached(): void {
  void nextTick(() => input.value?.focus())
}

defineExpose({ getValue, afterGuiAttached })
</script>

<template>
  <input ref="input" v-model="text" class="money-editor" inputmode="decimal" aria-label="金额（元）">
</template>

<style scoped>
.money-editor { width: 100%; height: 100%; box-sizing: border-box; border: 0; padding: 0 .5rem; background: #fff; color: var(--platform-ink); font: inherit; }
.money-editor:focus { outline: 2px solid #2c6eaa; outline-offset: -2px; }
</style>
