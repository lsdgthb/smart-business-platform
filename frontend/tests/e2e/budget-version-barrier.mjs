export function requireBudgetVersion(items, projectId) {
  const project = Array.isArray(items) ? items.find((candidate) => candidate?.id === projectId) : undefined
  if (!project || typeof project.version !== 'string' || !project.version.trim()) {
    throw new Error('E2E could not read the mutable budget fixture revision.')
  }
  return { id: project.id, version: project.version }
}
