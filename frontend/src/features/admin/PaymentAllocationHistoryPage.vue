<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import type { ContractExecutionLine, ContractSheetItem } from '@/api/generated/types.gen'
import { useEditGrant } from '@/app/useEditGrant'
import { fetchContractServerRows } from '@/features/contract/contractApi'
import PaymentAllocationDrawer from '@/features/payment-allocation/PaymentAllocationDrawer.vue'
import type { PaymentAllocationContext } from '@/features/payment-allocation/usePaymentAllocationDrawer'
import { useAuthStore } from '@/stores/auth'
import { formatYuanAmount } from '@/utils/money'

type HistorySource = {
  contract: ContractSheetItem
  line: ContractExecutionLine
}

const emit = defineEmits<{ requestEdit: [] }>()
const auth = useAuthStore()
const { hasActiveGrant } = useEditGrant()
const contracts = ref<ContractSheetItem[]>([])
const query = ref('')
const loading = ref(false)
const error = ref('')
const message = ref('')
const allocationContext = ref<PaymentAllocationContext | null>(null)

const permissions = computed(() => new Set(auth.currentUser?.permissions ?? []))
const canQuery = computed(() => permissions.value.has('IAM_ADMIN')
  && permissions.value.has('CONTRACT_VIEW') && permissions.value.has('BUDGET_VIEW'))
const canWithdraw = computed(() => canQuery.value && permissions.value.has('BUDGET_EDIT'))
const sources = computed<HistorySource[]>(() => contracts.value.flatMap((contract) => contract.executionLines
  .filter((line) => line.active && line.paymentStatus === 'PAID')
  .map((line) => ({ contract, line })))
  .sort((left, right) => right.contract.year - left.contract.year
    || left.contract.contractNumber.localeCompare(right.contract.contractNumber)
    || left.line.sortOrder - right.line.sortOrder))
const filteredSources = computed(() => {
  const term = query.value.trim().toLocaleLowerCase()
  if (!term) return sources.value
  return sources.value.filter(({ contract, line }) => [
    contract.contractNumber, contract.name, String(contract.year), line.actualPaymentDate ?? '',
  ].some((value) => value.toLocaleLowerCase().includes(term)))
})

function money(cents: string | null | undefined): string {
  return cents == null ? '—' : `${formatYuanAmount(cents)} 元`
}

function openHistory(source: HistorySource): void {
  allocationContext.value = {
    side: 'source', contractYear: source.contract.year, executionLineId: source.line.id,
  }
}

async function load(): Promise<void> {
  if (!canQuery.value) return
  loading.value = true
  error.value = ''
  try {
    contracts.value = await fetchContractServerRows()
  } catch {
    error.value = '历史支付分摊暂时无法读取，请稍后重试。'
  } finally {
    loading.value = false
  }
}

onMounted(() => { void load() })
</script>

<template>
  <main data-testid="payment-allocation-history" class="history-page" aria-labelledby="payment-allocation-history-title">
    <header>
      <div>
        <p class="eyebrow">管理</p>
        <h1 id="payment-allocation-history-title">历史支付分摊</h1>
        <p>查询存量支付分摊并撤回仍然有效的历史记录。撤回保留版本和审计记录。</p>
      </div>
    </header>

    <p v-if="!canQuery" class="sheet-message is-warning" role="status">当前管理账号还需要合同和预算查看权限，才能读取历史支付分摊。</p>
    <template v-else>
      <p v-if="!canWithdraw" class="sheet-message is-warning" role="status">当前账号仅可查询。撤回还需要预算编辑权限和有效编辑授权。</p>
      <p v-if="loading" class="sheet-message" role="status">正在读取历史支付分摊。</p>
      <p v-if="error" class="sheet-message is-error" role="alert">{{ error }}</p>
      <p v-if="message" class="sheet-message" role="status">{{ message }}</p>
      <label class="history-search">搜索历史支付分摊
        <input v-model="query" type="search" aria-label="搜索历史支付分摊" placeholder="合同编号或名称">
      </label>
      <div class="history-table-wrap">
        <table>
          <thead><tr><th scope="col">合同年度</th><th scope="col">合同编号</th><th scope="col">合同名称</th><th scope="col">支付日期</th><th scope="col">实际支付</th><th scope="col">操作</th></tr></thead>
          <tbody>
            <tr v-for="source in filteredSources" :key="source.line.id">
              <td>{{ source.contract.year }}</td><td>{{ source.contract.contractNumber }}</td><td>{{ source.contract.name }}</td>
              <td>{{ source.line.actualPaymentDate ?? '—' }}</td><td class="money">{{ money(source.line.paymentAmountCents) }}</td>
              <td><button type="button" class="platform-button" :data-testid="`history-allocation-open-${source.line.id}`" @click="openHistory(source)">查看／撤回</button></td>
            </tr>
          </tbody>
        </table>
      </div>
      <p v-if="!loading && !filteredSources.length" class="sheet-message" role="status">没有匹配的已支付条款。</p>
    </template>

    <PaymentAllocationDrawer v-if="allocationContext" :context="allocationContext" withdraw-only
      :can-edit="canWithdraw" :has-active-grant="hasActiveGrant"
      @close="allocationContext = null" @request-edit="emit('requestEdit')"
      @saved="message = '历史支付分摊已撤回。'" />
  </main>
</template>

<style scoped>
.history-page { display: grid; gap: 1rem; padding: 2rem; color: var(--platform-ink); }
.history-page header h1, .history-page header p { margin: 0; }
.history-page header div { display: grid; gap: .35rem; }
.eyebrow { color: var(--platform-blue); font-size: .75rem; font-weight: 700; }
.history-search { display: grid; gap: .35rem; max-width: 24rem; font-weight: 700; }
.history-search input { padding: .55rem .7rem; border: 1px solid var(--platform-line); border-radius: .35rem; font: inherit; }
.history-table-wrap { overflow-x: auto; border: 1px solid var(--platform-table-line); }
table { width: 100%; min-width: 48rem; border-collapse: collapse; background: #fff; }
th, td { padding: .65rem .75rem; border: 1px solid var(--platform-table-line); text-align: left; }
th { background: #f8fafc; }
.money { text-align: right; font-variant-numeric: tabular-nums; }
@media (max-width: 640px) { .history-page { padding: 1rem; } }
</style>
