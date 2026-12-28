import { describe, expect, it } from 'vitest'
import {
  hotSearchFilterParams,
  hotSearchFiltersFromQuery,
  hotSearchRouteQuery,
  pageSizeFromQuery,
} from './hot-search-query'

describe('hot-search query mapping', () => {
  it('uses ten rows by default and retains supported explicit page sizes', () => {
    expect(pageSizeFromQuery({})).toBe(10)
    expect(pageSizeFromQuery({ pageSize: '20' })).toBe(20)
    expect(pageSizeFromQuery({ size: '50' })).toBe(50)
    expect(pageSizeFromQuery({ pageSize: '15' })).toBe(10)
  })

  it('maps the old keyword to content only when content is omitted', () => {
    expect(hotSearchFiltersFromQuery({ keyword: '旧热词' })).toEqual({
      title: '',
      content: '旧热词',
      status: '',
    })
    expect(hotSearchFiltersFromQuery({ keyword: '旧热词', content: '新热词' }).content).toBe(
      '新热词',
    )
  })

  it('sends title, content, and status independently and keeps them when paging', () => {
    const filters = hotSearchFiltersFromQuery({ title: ' 标题 ', content: ' 内容 ', status: '0' })

    expect(hotSearchFilterParams(filters)).toEqual({ title: '标题', content: '内容', status: 0 })
    expect(hotSearchRouteQuery(filters, 2, 20)).toEqual({
      pageNum: 2,
      pageSize: 20,
      title: '标题',
      content: '内容',
      status: '0',
    })
  })

  it('drops empty filters when reset returns to the first page', () => {
    expect(hotSearchRouteQuery({ title: '', content: '', status: '' }, 1, 50)).toEqual({
      pageNum: undefined,
      pageSize: 50,
      title: undefined,
      content: undefined,
      status: undefined,
    })
  })
})
