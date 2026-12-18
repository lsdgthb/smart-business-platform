<script setup lang="ts">
import {
  usePaymentAllocationDrawer,
  type PaymentAllocationDrawerProps,
} from './usePaymentAllocationDrawer'

const props = defineProps<PaymentAllocationDrawerProps>()
const emit = defineEmits<{ close: []; requestEdit: []; saved: [] }>()
const {
  closeButton, drawer, loading, error, source, target, targets, sources,
  selectedTargetId, selectedSourceId, allocationAmount, saving, mutationError,
  editing, editAmount, targetQuery, candidateLoading, candidateError,
  money, close, createFromSource, searchTargets, createFromTarget,
  beginSourceCorrection, beginTargetCorrection, sourceEdit, targetEdit,
  saveCorrection, toggleAllocation,
} = usePaymentAllocationDrawer(props, emit)
</script>

<template>
  <div class="allocation-backdrop">
    <aside ref="drawer" class="allocation-drawer" role="dialog" aria-modal="true" aria-labelledby="payment-allocation-title">
      <header class="allocation-header">
        <div>
          <p class="allocation-eyebrow">{{ withdrawOnly ? '历史数据管理' : '真实支付' }}</p>
          <h2 id="payment-allocation-title">{{ withdrawOnly ? '历史支付分摊' : '支付分摊' }}</h2>
        </div>
        <button ref="closeButton" type="button" class="platform-button" @click="close">关闭</button>
      </header>

      <p v-if="loading" class="sheet-message" role="status">正在读取支付分摊。</p>
      <p v-else-if="error" class="sheet-message is-error" role="alert">{{ error }}</p>

      <template v-else-if="source">
        <section data-testid="allocation-source-summary" class="allocation-section" aria-labelledby="source-summary-title">
          <h3 id="source-summary-title">付款来源</h3>
          <p class="allocation-identity">{{ source.contractNumber }} {{ source.contractName }}</p>
          <p class="sheet-message">支付日期 {{ source.actualPaymentDate }} · 付款版本 {{ source.sourceVersion }}</p>
          <dl class="allocation-totals">
            <div><dt>实付</dt><dd data-testid="source-payment-amount">{{ money(source.sourcePaymentAmountCents) }}</dd></div>
            <div><dt>已分摊</dt><dd data-testid="source-allocated-amount">{{ money(source.allocatedAmountCents) }}</dd></div>
            <div><dt>待分摊</dt><dd data-testid="source-remaining-amount">{{ money(source.remainingUnallocatedCents) }}</dd></div>
          </dl>
          <p v-if="source.hasHiddenAllocations" class="sheet-message is-warning" role="status">另有权限范围外分摊，已计入余额但不展示名称。</p>
        </section>

        <section class="allocation-section" aria-labelledby="allocation-list-title">
          <h3 id="allocation-list-title">当前分摊</h3>
          <div v-if="source.allocations.length" data-testid="allocation-list" class="allocation-list">
            <article v-for="item in source.allocations" :key="item.id" class="allocation-row">
              <div><strong>{{ item.targetProjectName }}</strong><p>{{ item.budgetFiscalYear }} 年预算 · {{ item.targetContractNumber }} {{ item.targetContractName }}</p></div>
              <div class="allocation-amount">{{ money(item.allocationAmountCents) }}<small>{{ item.active ? '有效' : '已停用' }} · 版本 {{ item.version }}</small>
                <button v-if="canEdit && !withdrawOnly" type="button" class="allocation-link" :data-testid="`allocation-correct-${item.id}`" @click="beginSourceCorrection(item)">更正</button>
                <button v-if="canEdit && (!withdrawOnly || item.active)" type="button" class="allocation-link"
                  :data-testid="withdrawOnly ? `allocation-withdraw-${item.id}` : `allocation-toggle-${item.id}`"
                  :disabled="saving" @click="toggleAllocation(sourceEdit(item), item.allocationAmountCents)">{{ withdrawOnly ? '撤回' : item.active ? '停用' : '恢复' }}</button>
              </div>
            </article>
          </div>
          <p v-else class="sheet-message" role="status">这笔付款尚未分摊。</p>
          <form v-if="editing && !withdrawOnly" class="allocation-form allocation-edit" @submit.prevent="saveCorrection">
            <strong>更正：{{ editing.label }}</strong>
            <label for="allocation-edit-amount">分摊金额（元）</label>
            <div class="allocation-form-row">
              <input id="allocation-edit-amount" v-model="editAmount" data-testid="allocation-edit-amount" type="text" inputmode="decimal" autocomplete="off" :disabled="saving">
              <button data-testid="allocation-edit-save" type="submit" class="platform-button primary" :disabled="saving" @click="saveCorrection">保存更正</button>
              <button type="button" class="platform-button" :disabled="saving" @click="editing = null">取消</button>
            </div>
            <p v-if="mutationError" class="sheet-message is-error" role="alert">{{ mutationError }}</p>
          </form>
        </section>

        <section v-if="!withdrawOnly" class="allocation-section" aria-labelledby="allocation-candidates-title">
          <h3 id="allocation-candidates-title">选择预算目标</h3>
          <form class="allocation-search" role="search" @submit.prevent="searchTargets">
            <label class="visually-hidden" for="allocation-target-search">搜索项目、合同编号或合同名称</label>
            <input id="allocation-target-search" v-model="targetQuery" data-testid="allocation-target-search" type="search" autocomplete="off" placeholder="搜索项目、合同编号或合同名称" :disabled="candidateLoading">
            <button data-testid="allocation-target-search-submit" type="submit" class="platform-button" :disabled="candidateLoading" @click="searchTargets">{{ candidateLoading ? '正在搜索' : '搜索' }}</button>
          </form>
          <p v-if="candidateError" class="sheet-message is-error" role="alert">{{ candidateError }}</p>
          <div v-if="targets.length" data-testid="allocation-candidates" class="allocation-list">
            <label v-for="option in targets" :key="option.budgetContractDetailId" class="allocation-row is-option">
              <input v-model="selectedTargetId" type="radio" name="allocation-target" :value="option.budgetContractDetailId" :disabled="!canEdit || saving">
              <span><strong>{{ option.projectName }}</strong><small>{{ option.budgetFiscalYear }} 年预算 · {{ option.contractNumber }} {{ option.contractName }}</small></span>
              <span class="allocation-amount">{{ money(option.paymentAmountCents) }}</span>
            </label>
          </div>
          <p v-else class="sheet-message" role="status">没有可分摊的已支付预算明细。</p>
          <form v-if="canEdit" class="allocation-form" @submit.prevent="createFromSource">
            <label for="allocation-amount">本次分摊（元）</label>
            <div class="allocation-form-row">
              <input id="allocation-amount" v-model="allocationAmount" data-testid="allocation-amount" type="text" inputmode="decimal" autocomplete="off" placeholder="0.00" :disabled="saving">
              <button data-testid="allocation-save" type="submit" class="platform-button primary" :disabled="saving" @click="createFromSource">{{ saving ? '正在保存' : '保存分摊' }}</button>
            </div>
            <p v-if="mutationError" class="sheet-message is-error" role="alert">{{ mutationError }}</p>
          </form>
        </section>
      </template>

      <template v-else-if="target">
        <section data-testid="allocation-target-summary" class="allocation-section" aria-labelledby="target-summary-title">
          <h3 id="target-summary-title">预算目标</h3>
          <p class="allocation-identity">{{ target.projectName }}</p>
          <p>{{ target.contractNumber }} {{ target.contractName }}</p>
          <p class="sheet-message">{{ target.budgetFiscalYear }} 年预算 · {{ target.paymentStatusCode === 'PAID' ? '已支付' : '已计提' }}</p>
          <dl class="allocation-totals allocation-totals-two">
            <div><dt>预算明细支付金额</dt><dd data-testid="target-payment-amount">{{ money(target.paymentAmountCents) }}</dd></div>
            <div><dt>收到分摊</dt><dd data-testid="target-received-amount">{{ money(target.receivedAllocatedAmountCents) }}</dd></div>
          </dl>
          <p v-if="target.hasHiddenSources" class="sheet-message is-warning" role="status">另有权限范围外付款来源，已计入收到分摊但不展示名称。</p>
        </section>

        <section class="allocation-section" aria-labelledby="allocation-list-title">
          <h3 id="allocation-list-title">当前分摊</h3>
          <div v-if="target.allocations.length" data-testid="allocation-list" class="allocation-list">
            <article v-for="item in target.allocations" :key="item.id" class="allocation-row">
              <div>
                <strong>{{ item.sourceContractNumber }} {{ item.sourceContractName }}</strong>
                <p>{{ item.actualPaymentDate }} · 支付 {{ money(item.sourcePaymentAmountCents) }} · 待分摊 {{ money(item.sourceRemainingUnallocatedCents) }}</p>
              </div>
              <div class="allocation-amount">{{ money(item.allocationAmountCents) }}<small>{{ item.active ? '有效' : '已停用' }} · 版本 {{ item.version }}</small>
                <button v-if="canEdit && !withdrawOnly" type="button" class="allocation-link" :data-testid="`allocation-correct-${item.id}`" @click="beginTargetCorrection(item)">更正</button>
                <button v-if="canEdit && (!withdrawOnly || item.active)" type="button" class="allocation-link"
                  :data-testid="withdrawOnly ? `allocation-withdraw-${item.id}` : `allocation-toggle-${item.id}`"
                  :disabled="saving" @click="toggleAllocation(targetEdit(item), item.allocationAmountCents)">{{ withdrawOnly ? '撤回' : item.active ? '停用' : '恢复' }}</button>
              </div>
            </article>
          </div>
          <p v-else class="sheet-message" role="status">这条预算明细尚未收到支付分摊。</p>
          <form v-if="editing && !withdrawOnly" class="allocation-form allocation-edit" @submit.prevent="saveCorrection">
            <strong>更正：{{ editing.label }}</strong>
            <label for="allocation-target-edit-amount">分摊金额（元）</label>
            <div class="allocation-form-row">
              <input id="allocation-target-edit-amount" v-model="editAmount" data-testid="allocation-edit-amount" type="text" inputmode="decimal" autocomplete="off" :disabled="saving">
              <button data-testid="allocation-edit-save" type="submit" class="platform-button primary" :disabled="saving" @click="saveCorrection">保存更正</button>
              <button type="button" class="platform-button" :disabled="saving" @click="editing = null">取消</button>
            </div>
            <p v-if="mutationError" class="sheet-message is-error" role="alert">{{ mutationError }}</p>
          </form>
        </section>

        <section v-if="!withdrawOnly && target.paymentStatusCode === 'PAID'" class="allocation-section" aria-labelledby="allocation-candidates-title">
          <h3 id="allocation-candidates-title">选择付款来源</h3>
          <div v-if="sources.length" data-testid="allocation-candidates" class="allocation-list">
            <label v-for="item in sources" :key="item.executionLineId" class="allocation-row is-option">
              <input v-model="selectedSourceId" type="radio" name="allocation-source" :value="item.executionLineId" :disabled="!canEdit || saving">
              <span>
                <strong>{{ item.contractNumber }} {{ item.contractName }}</strong>
                <small>{{ item.actualPaymentDate }} · 支付 {{ money(item.sourcePaymentAmountCents) }} · 已分摊 {{ money(item.allocatedAmountCents) }}</small>
              </span>
              <span class="allocation-amount">待分摊 {{ money(item.remainingUnallocatedCents) }}</span>
            </label>
          </div>
          <p v-else class="sheet-message" role="status">没有可分摊的已支付合同付款。</p>
          <form v-if="canEdit" class="allocation-form" @submit.prevent="createFromTarget">
            <label for="allocation-target-amount">本次分摊（元）</label>
            <div class="allocation-form-row">
              <input id="allocation-target-amount" v-model="allocationAmount" data-testid="allocation-amount" type="text" inputmode="decimal" autocomplete="off" placeholder="0.00" :disabled="saving">
              <button data-testid="allocation-save" type="submit" class="platform-button primary" :disabled="saving" @click="createFromTarget">{{ saving ? '正在保存' : '保存分摊' }}</button>
            </div>
            <p v-if="mutationError" class="sheet-message is-error" role="alert">{{ mutationError }}</p>
          </form>
        </section>
        <section v-else-if="!withdrawOnly" data-testid="allocation-accrued-note" class="allocation-section" aria-labelledby="allocation-accrued-title">
          <h3 id="allocation-accrued-title">不可分摊</h3>
          <p class="sheet-message is-warning" role="status">已计提金额不能作为现金付款进行分摊；登记真实付款后再处理支付分摊。</p>
        </section>
      </template>
    </aside>
  </div>
</template>

<style scoped>
.allocation-backdrop { position: fixed; inset: 0; z-index: 60; display: flex; justify-content: flex-end; background: rgb(23 32 51 / 28%); }
.allocation-drawer { width: min(620px, 100%); height: 100%; overflow: auto; padding: 18px; border-left: 1px solid var(--platform-line); background: #fff; box-shadow: -8px 0 24px rgb(23 32 51 / 12%); }
.allocation-header { position: sticky; top: -18px; z-index: 1; display: flex; align-items: center; justify-content: space-between; gap: 12px; margin: -18px -18px 0; padding: 16px 18px; border-bottom: 1px solid var(--platform-line); background: #fff; }
.allocation-eyebrow { color: var(--platform-blue); font-size: 11px; font-weight: 700; letter-spacing: .08em; }
h2, h3, p, dl { margin: 0; } h2 { margin-top: 2px; font-size: 18px; } h3 { font-size: 14px; }
.allocation-section { display: grid; gap: 9px; padding: 16px 0; border-bottom: 1px solid var(--platform-line); }
.allocation-identity { font-size: 14px; font-weight: 700; }
.allocation-totals { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 8px; }
.allocation-totals-two { grid-template-columns: repeat(2, minmax(0, 1fr)); }
.allocation-totals div { padding: 9px; border: 1px solid var(--platform-line); border-radius: 6px; background: var(--platform-bg); }
.allocation-totals dt { color: var(--platform-muted); font-size: 11px; }.allocation-totals dd { margin: 4px 0 0; font-weight: 700; }
.allocation-list { display: grid; gap: 7px; }.allocation-row { display: flex; align-items: center; justify-content: space-between; gap: 12px; padding: 10px; border: 1px solid var(--platform-line); border-radius: 6px; }
.allocation-row p, .allocation-row small { display: block; margin-top: 3px; color: var(--platform-muted); font-size: 11px; }.allocation-row.is-option { justify-content: flex-start; cursor: pointer; }.allocation-row.is-option .allocation-amount { margin-left: auto; }
.allocation-amount { flex: none; text-align: right; font-variant-numeric: tabular-nums; }.allocation-amount small { display: block; }
.allocation-form { display: grid; gap: 6px; margin-top: 4px; }.allocation-form label { font-weight: 700; }.allocation-form-row { display: flex; gap: 8px; }.allocation-form input[type="text"] { min-width: 0; flex: 1; padding: 7px 9px; border: 1px solid #bcc8d8; border-radius: 6px; }
.allocation-search { display: flex; gap: 8px; }.allocation-search input { min-width: 0; flex: 1; padding: 7px 9px; border: 1px solid #bcc8d8; border-radius: 6px; }
.allocation-edit { padding: 10px; border: 1px solid #a8bee5; border-radius: 6px; background: #f5f8ff; }.allocation-link { display: block; margin: 4px 0 0 auto; padding: 0; border: 0; background: transparent; color: #254e89; font: inherit; cursor: pointer; }.allocation-link:hover { text-decoration: underline; }
@media (max-width: 480px) { .allocation-totals { grid-template-columns: 1fr; }.allocation-row { align-items: flex-start; flex-wrap: wrap; } }
</style>
