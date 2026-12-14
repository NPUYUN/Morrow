import { ApiError, request } from './client'
import { validPublicId } from './public-commerce'
import type { Address } from './trade'

export interface ManagedAddress extends Address {
  provinceId: string | null
  cityId: string | null
  areaId: string | null
  postCode: string
  isDefault: 0 | 1
  version: number
  unavailableReason: string | null
}
export interface AddressInput {
  consignee: string
  mobile: string
  provinceId: string
  cityId: string
  areaId: string
  province: string
  city: string
  area: string
  addr: string
  postCode: string
  isDefault: 0 | 1
}
export interface AreaOption {
  areaId: string
  parentId: string
  name: string
  level: number
}
const path = '/mall4cloud_user/user_addr'
function invalid(): never {
  throw new ApiError('地址数据不完整，请刷新后重试。', 'INVALID_RESPONSE', 502)
}
function object(value: unknown): Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value)) return invalid()
  return value as Record<string, unknown>
}
function id(value: unknown): string {
  return typeof value === 'string' && validPublicId(value) ? value : invalid()
}
function text(value: unknown): string {
  return typeof value === 'string' ? value : invalid()
}
export function parseManagedAddress(value: unknown): ManagedAddress {
  const row = object(value)
  if (
    !Number.isSafeInteger(row.version) ||
    Number(row.version) < 1 ||
    Number(row.version) > 2147483647 ||
    ![0, 1].includes(row.isDefault as number)
  )
    return invalid()
  return {
    addrId: id(row.addrId),
    consignee: text(row.consignee),
    mobile: text(row.mobile),
    province: text(row.province),
    city: text(row.city),
    area: text(row.area),
    addr: text(row.addr),
    provinceId: row.provinceId === null ? null : id(row.provinceId),
    cityId: row.cityId === null ? null : id(row.cityId),
    areaId: row.areaId === null ? null : id(row.areaId),
    postCode: text(row.postCode),
    isDefault: row.isDefault as 0 | 1,
    version: row.version as number,
    unavailableReason: row.unavailableReason === null ? null : text(row.unavailableReason),
  }
}
export function parseAreas(value: unknown, parentId: string, level: number): AreaOption[] {
  if (!Array.isArray(value)) return invalid()
  const result = value.map((value) => {
    const row = object(value)
    if (row.parentId !== parentId || row.level !== level || !text(row.name).trim()) return invalid()
    return { areaId: id(row.areaId), parentId, name: text(row.name), level }
  })
  if (new Set(result.map((row) => row.areaId)).size !== result.length) return invalid()
  return result
}
export function addressInput(address: ManagedAddress): AddressInput {
  if (!address.provinceId || !address.cityId || !address.areaId) return invalid()
  const {
    consignee,
    mobile,
    provinceId,
    cityId,
    areaId,
    province,
    city,
    area,
    addr,
    postCode,
    isDefault,
  } = address
  return {
    consignee,
    mobile,
    provinceId,
    cityId,
    areaId,
    province,
    city,
    area,
    addr,
    postCode,
    isDefault,
  }
}
export const addressApi = {
  list: async (signal?: AbortSignal): Promise<ManagedAddress[]> => {
    const value = await request<unknown>('GET', path + '/list', { signal })
    if (!Array.isArray(value)) return invalid()
    const rows = value.map(parseManagedAddress)
    if (new Set(rows.map((row) => row.addrId)).size !== rows.length) return invalid()
    return rows
  },
  areas: async (parentId: string, level: number, signal?: AbortSignal) =>
    parseAreas(
      await request<unknown>('GET', '/mall4cloud_user/area/list_by_pid', {
        params: { pid: parentId },
        signal,
      }),
      parentId,
      level,
    ),
  create: async (data: AddressInput) =>
    parseManagedAddress(await request<unknown>('POST', path, { data })),
  update: async (address: ManagedAddress, data: AddressInput) => {
    const result = parseManagedAddress(
      await request<unknown>('PUT', path, {
        data: { ...data, addrId: address.addrId, version: address.version },
      }),
    )
    if (result.addrId !== address.addrId || result.version <= address.version) return invalid()
    return result
  },
  remove: (address: ManagedAddress) =>
    request<null>('DELETE', path, { params: { addrId: address.addrId, version: address.version } }),
}
