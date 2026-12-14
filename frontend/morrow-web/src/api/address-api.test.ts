import { beforeEach, describe, expect, it, vi } from 'vitest'
import { request } from './client'
import { tradeApi, type AddressWriteInput } from './trade'

vi.mock('./client', async () => {
  const actual = await vi.importActual<typeof import('./client')>('./client')
  return { ...actual, request: vi.fn() }
})

const address = {
  addrId: '9223372036854775807',
  consignee: '林同学',
  mobile: '13800000000',
  province: '陕西省',
  city: '西安市',
  area: '长安区',
  addr: '大学路 1 号',
  provinceId: '610000',
  cityId: '610100',
  areaId: '610116',
  postCode: '',
  isDefault: 1,
  version: 8,
  unavailableReason: null,
}
const input: AddressWriteInput = {
  consignee: '林同学',
  mobile: '13800000000',
  province: '陕西省',
  city: '西安市',
  area: '长安区',
  provinceId: '610000',
  cityId: '610100',
  areaId: '610116',
  addr: '大学路 1 号',
  postCode: '',
  isDefault: 0,
}

describe('consumer address API', () => {
  beforeEach(() => vi.mocked(request).mockReset())

  it('uses server IDs and versions in address writes and deletion', async () => {
    vi.mocked(request).mockResolvedValue({ ...address, version: 1 })
    await tradeApi.createAddress(input)
    expect(request).toHaveBeenLastCalledWith('POST', '/mall4cloud_user/user_addr', { data: input })

    vi.mocked(request).mockResolvedValue({ ...address, version: 9, isDefault: 0 })
    await tradeApi.updateAddress({ ...input, addrId: address.addrId, version: address.version })
    expect(request).toHaveBeenLastCalledWith('PUT', '/mall4cloud_user/user_addr', {
      data: { ...input, addrId: address.addrId, version: 8 },
    })

    vi.mocked(request).mockResolvedValue(undefined)
    await tradeApi.deleteAddress(address.addrId, 8)
    expect(request).toHaveBeenLastCalledWith('DELETE', '/mall4cloud_user/user_addr', {
      params: { addrId: address.addrId, version: 8 },
    })
  })

  it('loads one region level using the selected parent ID', async () => {
    vi.mocked(request).mockResolvedValue([
      { areaId: '610100', parentId: '610000', name: '西安市', level: 1 },
    ])
    await expect(tradeApi.areas('610000')).resolves.toEqual([
      { areaId: '610100', parentId: '610000', name: '西安市', level: 1 },
    ])
    expect(request).toHaveBeenCalledWith('GET', '/mall4cloud_user/area/list_by_pid', {
      params: { pid: '610000' },
      signal: undefined,
    })
  })

  it('keeps mismatched write successes unknown instead of confirming another address or version', async () => {
    const update = { ...input, addrId: address.addrId, version: 8 }
    for (const row of [
      { ...address, version: 9, isDefault: 0, addrId: '123' },
      { ...address, version: 8, isDefault: 0 },
      { ...address, version: 9, isDefault: 0, addr: '另一条地址' },
    ]) {
      vi.mocked(request).mockResolvedValue(row)
      await expect(tradeApi.updateAddress(update)).rejects.toMatchObject({
        code: 'INVALID_RESPONSE',
        details: { operationState: 'UNKNOWN' },
      })
    }
  })
})
