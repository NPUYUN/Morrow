export const managedPageSizes = [10, 20, 50] as const

export interface HotSearchFilters {
  title: string
  content: string
  status: '' | '0' | '1'
}

type Query = Record<string, unknown>

function scalar(value: unknown): string {
  return typeof value === 'string' ? value : ''
}

export function pageSizeFromQuery(query: Query): (typeof managedPageSizes)[number] {
  const size = Number(query.pageSize ?? query.size)
  return managedPageSizes.includes(size as (typeof managedPageSizes)[number])
    ? (size as (typeof managedPageSizes)[number])
    : 10
}

export function hotSearchFiltersFromQuery(query: Query): HotSearchFilters {
  const content = scalar(query.content)
  const legacyKeyword = scalar(query.keyword)
  const status = scalar(query.status)
  return {
    title: scalar(query.title).trim().slice(0, 100),
    content: (content || legacyKeyword).trim().slice(0, 100),
    status: status === '0' || status === '1' ? status : '',
  }
}

export function hotSearchFilterParams(filters: HotSearchFilters) {
  return {
    ...(filters.title.trim() ? { title: filters.title.trim() } : {}),
    ...(filters.content.trim() ? { content: filters.content.trim() } : {}),
    ...(filters.status !== '' ? { status: Number(filters.status) } : {}),
  }
}

export function hotSearchRouteQuery(
  filters: HotSearchFilters,
  pageNum: number,
  pageSize: (typeof managedPageSizes)[number],
) {
  return {
    pageNum: pageNum === 1 ? undefined : pageNum,
    pageSize,
    title: filters.title.trim() || undefined,
    content: filters.content.trim() || undefined,
    status: filters.status || undefined,
  }
}
