<script setup lang="ts">
import type { PasteValidationError } from './useGridClipboard'

defineProps<{ errors: readonly PasteValidationError[] }>()
defineEmits<{ close: [] }>()
</script>

<template>
  <aside v-if="errors.length" data-testid="paste-validation-drawer" class="drawer" role="dialog" aria-modal="false" aria-labelledby="paste-errors-title">
    <header><h2 id="paste-errors-title">未应用粘贴内容</h2><button type="button" aria-label="关闭粘贴错误" @click="$emit('close')">关闭</button></header>
    <p>发现 {{ errors.length }} 项错误。为防止部分修改，草稿没有写入任何单元格。</p>
    <ol>
      <li v-for="error in errors" :key="`${error.excelRow}-${error.excelColumn}-${error.code}`">
        Excel 第 {{ error.excelRow }} 行、第 {{ error.excelColumn }} 列：{{ error.message }}
      </li>
    </ol>
  </aside>
</template>

<style scoped>
.drawer { border: 2px solid #b45309; padding: 1rem; background: #fff7e6; color: #442100; }
header { display: flex; align-items: center; justify-content: space-between; gap: 1rem; }
h2, p { margin: 0; } p { margin-top: .5rem; } ol { max-height: 14rem; overflow: auto; margin-bottom: 0; padding-left: 1.3rem; }
button { border: 1px solid #8a4b08; border-radius: .2rem; padding: .35rem .6rem; background: #fff; color: #442100; font: inherit; cursor: pointer; }
button:focus-visible { outline: 3px solid var(--platform-ink); outline-offset: 2px; }
</style>
