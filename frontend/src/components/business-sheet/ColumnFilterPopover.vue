<script setup lang="ts">
import { ref } from 'vue'

const filterText = ref('')
defineEmits<{ change: [value: string] }>()
</script>

<template>
  <label class="column-filter">
    <span class="visually-hidden">筛选当前整表</span>
    <input v-model="filterText" type="search" placeholder="筛选当前表格" @input="$emit('change', filterText)" />
  </label>
</template>

<style scoped>
.column-filter input { width: min(18rem, 100%); min-height: 2.25rem; box-sizing: border-box; border: 1px solid var(--platform-muted); border-radius: .2rem; padding: .35rem .6rem; background: #0f1722; color: #f1f5f9; font: inherit; }
.column-filter input:focus-visible { outline: 3px solid #f4c95d; outline-offset: 2px; }
.visually-hidden { position: absolute; width: 1px; height: 1px; overflow: hidden; clip: rect(0 0 0 0); white-space: nowrap; }
</style>
