const keywordParams = new Set(['roles', 'resources', 'exchanges', 'shops'])

export function managementSearchParams(resource: string, label: string, keyword: string) {
  const value = keyword.trim()
  if (!value) return {}
  return keywordParams.has(resource) ? { keyword: value } : { [label]: value }
}
