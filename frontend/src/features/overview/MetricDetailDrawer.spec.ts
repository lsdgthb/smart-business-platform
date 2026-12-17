import { mount } from '@vue/test-utils'
import { isVNode, type VNode } from 'vue'
import { describe, expect, it } from 'vitest'

import MetricDetailDrawer from './MetricDetailDrawer.vue'
import type { MetricDetailResponse } from './overviewApi'

const quarterlyDetails: MetricDetailResponse = {
  metricId: 'BUDGET_QUARTER_PLANNED',
  unit: 'CNY_CENTS',
  calculation: '季度计划',
  sources: ['budget_project'],
  definitionVersion: 'v1',
  asOf: '2026-12-09',
  scope: { kind: 'ALL', departmentIds: [], businessGroupIds: [], ownerIds: [] },
  appliedQuery: { year: 2026, groupBy: 'QUARTER', filters: [], limit: 50 },
  hasNext: false,
  nextCursor: null,
  rows: ['Q1', 'Q2', 'Q3', 'Q4'].map((period, index) => ({
    id: 'project-1', subjectId: 'project-1', subjectLabel: '可见预算', period, amountCents: String((index + 1) * 100), isEstimated: true,
  })),
  selectedTotalCents: '1000',
  dataState: 'READY',
}

function descendants(vnode: VNode, tag: string): VNode[] {
  const matches = vnode.type === tag ? [vnode] : []
  if (Array.isArray(vnode.children)) {
    for (const child of vnode.children) {
      if (isVNode(child)) matches.push(...descendants(child, tag))
    }
  }
  return matches
}

describe('MetricDetailDrawer', () => {
  it('uses a distinct stable row key for each period of the same quarterly project', () => {
    const wrapper = mount(MetricDetailDrawer, {
      props: { open: true, detail: quarterlyDetails, loading: false, error: '' },
    })

    const tbody = descendants(wrapper.vm.$.subTree, 'tbody')[0]
    const keys = descendants(tbody, 'tr').map((row) => row.key)

    expect(keys).toEqual(['project-1-Q1', 'project-1-Q2', 'project-1-Q3', 'project-1-Q4'])
  })
})
