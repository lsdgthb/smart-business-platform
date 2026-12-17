import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'

import BudgetProjectCreateDialog from './BudgetProjectCreateDialog.vue'

describe('BudgetProjectCreateDialog', () => {
  it('固定展示所选分类，并为资本项目校验名称、归属和日期', async () => {
    const wrapper = mount(BudgetProjectCreateDialog, {
      props: {
        expenseLabel: '资本性支出', primaryLabel: '4. 信息化建设', secondaryLabel: null,
        capital: true, editable: true, ownershipRequired: true,
        ownershipOptions: [
          { key: 'departmentId:dept-a', field: 'departmentId', id: 'dept-a', label: '部门 A' },
          { key: 'departmentId:dept-b', field: 'departmentId', id: 'dept-b', label: '部门 B' },
        ],
      },
    })

    expect(wrapper.text()).toContain('资本性支出 / 4. 信息化建设')
    await wrapper.get('form').trigger('submit')
    expect(wrapper.get('[role="alert"]').text()).toContain('项目名称')

    await wrapper.get('[data-testid="budget-project-name"]').setValue('新建资本项目')
    await wrapper.get('[data-testid="budget-project-ownership"]').setValue('departmentId:dept-b')
    await wrapper.get('[data-testid="budget-project-start"]').setValue('2026-03-01')
    await wrapper.get('[data-testid="budget-project-acceptance"]').setValue('2026-11-30')
    await wrapper.get('form').trigger('submit')

    expect(wrapper.emitted('create')).toEqual([[
      expect.objectContaining({
        projectName: '新建资本项目', ownershipKey: 'departmentId:dept-b',
        projectStartDate: '2026-03-01', expectedAcceptanceDate: '2026-11-30',
      }),
    ]])
  })

  it('授权到期时保留输入并提供续期入口', async () => {
    const wrapper = mount(BudgetProjectCreateDialog, {
      props: {
        expenseLabel: '费用性支出', primaryLabel: '1. 人工成本', secondaryLabel: '工资',
        capital: false, editable: true, renew: false, ownershipOptions: [], ownershipRequired: false,
      },
    })
    await wrapper.get('[data-testid="budget-project-name"]').setValue('尚未确认的项目')
    await wrapper.setProps({ editable: false, renew: true })

    expect((wrapper.get('[data-testid="budget-project-name"]').element as HTMLInputElement).value).toBe('尚未确认的项目')
    expect(wrapper.text()).toContain('输入已保留')
    await wrapper.get('[data-testid="budget-project-renew"]').trigger('click')
    expect(wrapper.emitted('requestEdit')).toHaveLength(1)
  })
})
