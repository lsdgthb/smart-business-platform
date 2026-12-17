import type { DataScopeSummary } from '@/stores/auth'

export type OwnershipChoice = {
  field: 'departmentId' | 'businessGroupId' | 'ownerId'
  id: string
  key: string
  label: string
}

/** Turns the authenticated DataScope into explicit choices for creating a scoped aggregate. */
export function ownershipChoices(scope?: DataScopeSummary): OwnershipChoice[] {
  if (!scope || scope.kind === 'ALL') return []
  return ([
    ['departmentId', '部门', scope.departmentIds],
    ['businessGroupId', '业务组', scope.businessGroupIds],
    ['ownerId', '负责人', scope.ownerIds],
  ] as const).flatMap(([field, label, ids]) => [...ids].sort().map((id) => {
    const suffix = id.slice(-8)
    const unique = ids.every((other) => other === id || !other.endsWith(suffix))
    return { field, id, key: `${field}:${id}`, label: `授权${label} · ${unique ? suffix : id}` }
  }))
}
