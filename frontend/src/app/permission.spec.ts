import { expect, it } from 'vitest'

import { canUseRoute, routeForId, visibleNavigation } from './permission'

it('requires the independent overview permission for the overview route', () => {
  expect(canUseRoute(routeForId('overview'), ['BUDGET_VIEW'])).toBe(false)
  expect(canUseRoute(routeForId('overview'), ['OVERVIEW_VIEW'])).toBe(true)
})

it('does not expose any management destination to an ordinary report user', () => {
  const navigation = visibleNavigation(['BUDGET_VIEW', 'BUDGET_EDIT', 'OVERVIEW_VIEW'])

  expect(navigation.primary.map((item) => item.id)).toEqual(['overview', 'budget'])
  expect(navigation.management).toEqual([])
})
