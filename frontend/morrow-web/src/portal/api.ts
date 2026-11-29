import { request } from '../api/client'
export interface Row {
  id: string
  [key: string]: unknown
}
export const portalApi = {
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
