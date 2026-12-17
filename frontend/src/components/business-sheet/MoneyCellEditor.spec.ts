import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'

import MoneyCellEditor from './MoneyCellEditor.vue'

describe('MoneyCellEditor', () => {
  it('returns the edited yuan amount as a canonical cent string', async () => {
    const wrapper = mount(MoneyCellEditor, { props: { value: '100000' } })
    const editor = wrapper.vm as unknown as { getValue: () => string }

    await wrapper.get('input').setValue('100.00')

    expect(editor.getValue()).toBe('10000')
  })
})
