import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, expect, it, vi } from 'vitest'

import ImportPreviewDialog from './ImportPreviewDialog.vue'

afterEach(() => { vi.restoreAllMocks() })

it('renders staged columns and validation problems as Chinese business copy', () => {
  const wrapper = mount(ImportPreviewDialog, {
    props: {
      year: 2026,
      preview: {
        rowCount: 1,
        validRowCount: 0,
        errorCount: 1,
        rows: [{ contractNumber: 'HT-001', clausePayableAmount: '100000.01', sourceVersion: '0' }],
        errors: [{ rowNumber: 4, columnName: 'clausePayableAmount', code: 'MONEY_PRECISION_OR_FORMAT_INVALID', message: '金额最多保留两位小数。' }],
      },
    },
  })

  expect(wrapper.text()).toContain('合同编号')
  expect(wrapper.text()).toContain('条款应付金额（元）')
  expect(wrapper.text()).toContain('100,000.01')
  expect(wrapper.text()).toContain('金额最多保留两位小数。')
  expect(wrapper.text()).not.toContain('sourceVersion')
  expect(wrapper.text()).not.toContain('MONEY_PRECISION_OR_FORMAT_INVALID')
})

it('converts staged dictionary and boolean values to Chinese and hides internal contract identity', async () => {
  const labels: Record<string, string> = {
    CAT_1_OPERATIONS: '1-运维费',
    CAT_1_1_INFORMATION_SYSTEM_OPERATIONS: '1.1-信息系统运维',
    PAID: '已支付',
  }
  vi.stubGlobal('fetch', vi.fn(async (path: string) => {
    const code = decodeURIComponent(path.split('/').at(-2) ?? '')
    return new Response(JSON.stringify({ labelRaw: labels[code] }), {
      status: labels[code] ? 200 : 404,
      headers: { 'Content-Type': 'application/json' },
    })
  }))
  const wrapper = mount(ImportPreviewDialog, {
    props: {
      year: 2026,
      preview: {
        rowCount: 1,
        validRowCount: 1,
        errorCount: 0,
        rows: [{
          modelVersion: 'DETAIL', primaryCategoryCode: 'CAT_1_OPERATIONS',
          secondaryCategoryCode: 'CAT_1_1_INFORMATION_SYSTEM_OPERATIONS', paymentStatusCode: 'PAID', clausePayableAmount: '245000.25',
          active: 'true', contractId: 'a2a00000-0000-4000-8000-000000000021', projectName: '经营保障项目',
        }],
        errors: [],
      },
    },
  })
  await flushPromises()

  const text = wrapper.text()
  expect(text).toContain('新版合同明细')
  expect(text).toContain('1-运维费')
  expect(text).toContain('1.1-信息系统运维')
  expect(text).toContain('已支付')
  expect(text).toContain('245,000.25')
  expect(text).toContain('是')
  expect(text).not.toContain('DETAIL')
  expect(text).not.toContain('PAID')
  expect(text).not.toContain('CAT_1_OPERATIONS')
  expect(text).not.toContain('a2a00000-0000-4000-8000-000000000021')
  expect(text).not.toContain('true')
  expect(text).not.toContain('业务字段')
})

it('labels legacy budget quarter amounts in wan while keeping current budget quarter amounts in yuan', () => {
  const legacy = mount(ImportPreviewDialog, {
    props: {
      year: 2026,
      preview: {
        rowCount: 1,
        validRowCount: 1,
        errorCount: 0,
        rows: [{ annualExpectedExpenditure: '12.3456', quarterOneTotal: '3.0000' }],
        errors: [],
      },
    },
  })
  const current = mount(ImportPreviewDialog, {
    props: {
      year: 2026,
      preview: {
        rowCount: 1,
        validRowCount: 1,
        errorCount: 0,
        rows: [{ modelVersion: 'DETAIL', quarterOneTotal: '30000.00' }],
        errors: [],
      },
    },
  })

  expect(legacy.text()).toContain('一季度（万元，历史格式）')
  expect(legacy.text()).not.toContain('一季度（元）')
  expect(current.text()).toContain('一季度（元）')
  expect(current.text()).not.toContain('一季度（万元，历史格式）')
})
