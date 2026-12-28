import { describe, expect, it } from 'vitest'
import { managementSearchParams } from './management-query'

describe('management search parameter mapping', () => {
  it.each([
    ['roles', 'roleName'],
    ['resources', 'name'],
    ['exchanges', 'name'],
    ['shops', 'shopName'],
  ])('%s uses the backend keyword parameter', (resource, label) => {
    expect(managementSearchParams(resource, label, '  不存在  ')).toEqual({ keyword: '不存在' })
  })

  it('keeps endpoint-specific filters for working management pages', () => {
    expect(managementSearchParams('employees', 'nickName', '  张三 ')).toEqual({ nickName: '张三' })
    expect(managementSearchParams('shop-menus', 'title', '  商品 ')).toEqual({ title: '商品' })
    expect(managementSearchParams('brands', 'name', '  品牌 ')).toEqual({ name: '品牌' })
    expect(managementSearchParams('roles', 'roleName', '  ')).toEqual({})
  })
})
