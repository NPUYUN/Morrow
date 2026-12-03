import { describe, expect, it } from 'vitest'
import { addressInput, parseAreas, parseManagedAddress } from './addresses'

const address = {
  addrId: '9223372036854775807',
  consignee: '合成收件人',
  mobile: '19900000001',
  provinceId: '610000',
  cityId: '610100',
  areaId: '610116',
  province: '陕西省',
  city: '西安市',
  area: '长安区',
  addr: '合成地址一号楼',
  postCode: '',
  isDefault: 1,
  version: 3,
  unavailableReason: null,
}
describe('versioned address boundaries', () => {
  it('preserves exact IDs and only sends editable fields', () => {
    const parsed = parseManagedAddress({ ...address, userId: 'private' })
    expect(parsed.addrId).toBe(address.addrId)
    expect(parsed).not.toHaveProperty('userId')
    expect(addressInput(parsed)).not.toHaveProperty('version')
    expect(addressInput(parsed)).not.toHaveProperty('addrId')
    expect(addressInput(parsed).isDefault).toBe(1)
  })
  it.each([undefined, 0, -1, '1', 1.2, Number.MAX_SAFE_INTEGER + 1])(
    'rejects an unusable version %s',
    (version) => {
      expect(() => parseManagedAddress({ ...address, version })).toThrow()
    },
  )
  it('keeps incomplete historical regions readable but does not write invented IDs', () => {
    const parsed = parseManagedAddress({
      ...address,
      areaId: null,
      unavailableReason: '地区信息待补齐',
    })
    expect(parsed.areaId).toBeNull()
    expect(() => addressInput(parsed)).toThrow()
    expect(() => parseManagedAddress({ ...address, isDefault: true })).toThrow()
  })
  it('rejects mismatched parent, level, duplicate and unsafe region IDs', () => {
    const region = { areaId: '610100', parentId: '610000', level: 1, name: '西安市' }
    expect(parseAreas([region], '610000', 1)).toEqual([region])
    for (const rows of [
      [{ ...region, parentId: '620000' }],
      [{ ...region, level: 2 }],
      [region, region],
      [{ ...region, areaId: 9223372036854775807 }],
    ])
      expect(() => parseAreas(rows, '610000', 1)).toThrow()
  })
})
