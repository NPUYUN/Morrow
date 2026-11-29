import { request } from '../api/client'
export interface Row {
  id: string
  [key: string]: unknown
}
export const portalApi = {
  adjustStock: (
    data: { skuId: string; delta: number; kind: 'REPLENISH'; reason: string; version: number },
    key: string,
  ) =>
    request<void>('POST', '/mall4cloud_product/m/inventory/adjustments', {
      data,
      headers: { 'Idempotency-Key': key },
    }),
  dashboard: (role: 'merchant' | 'platform') =>
    request<Record<string, number>>(
      'GET',
      role === 'merchant'
        ? '/mall4cloud_multishop/m/dashboard'
        : '/mall4cloud_platform/p/dashboard',
    ),
  list: (api: string, params: object = {}) =>
    request<{ list: Row[]; total: number }>('GET', `${api}/page`, { params }),
  save: (api: string, data: object, editing: boolean) =>
    request<void>(editing ? 'PUT' : 'POST', api, { data }),
  remove: (api: string, id: string) => request<void>('DELETE', `${api}/${encodeURIComponent(id)}`),
  action: (api: string, id: string, action: string, data: object = {}) =>
    request<void>('POST', `${api}/${encodeURIComponent(id)}/${action}`, { data }),
  member: (key: string) => request<Record<string, any>>('GET', `/mall4cloud_user/a/member/${key}`),
  updateMember: (key: string, data: object) =>
    request<void>('POST', `/mall4cloud_user/a/member/${key}`, { data }),
}
