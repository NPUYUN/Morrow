import { ApiError } from '../api/client'

/** Legacy prototype screens have no real v1 API and must not call aggregate backend paths. */
function unavailable(): Promise<never> {
  return Promise.reject(
    new ApiError('此功能没有对应的专用 v1 接口。', 'NOT_IMPLEMENTED', 501, {
      retryable: false,
      operationState: 'REJECTED',
    }),
  )
}

export const prototypePortalApi = {
  member: (_key: string) => unavailable(),
  updateMember: (_key: string, _data: object) => unavailable(),
}
