import { expect, it } from 'vitest'

import { businessSheetLocaleText } from './businessSheetLocale'

it('将日期区间筛选运算符完整转换为中文', () => {
  expect(businessSheetLocaleText).toMatchObject({
    before: '早于',
    after: '晚于',
    inRange: '介于',
  })
})
