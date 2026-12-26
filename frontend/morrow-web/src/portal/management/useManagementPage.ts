import { onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import { useRoute } from 'vue-router'
import { useSession } from '../../stores/session'
import { ApiError, errorMessage } from '../../api/client'
import {
  managementApi,
  type ManagementRole,
  type ManagementSession,
  type RequestContext,
} from './api'

export function useManagementPage<T>(
  role: ManagementRole,
  readPermission: string | string[],
  loader: (session: ManagementSession, context: RequestContext) => Promise<T>,
  reset: () => void = () => {},
) {
  const route = useRoute(),
    account = useSession()
  const data = shallowRef<T | null>(null),
    loading = ref(true),
    error = ref(''),
    permissionSession = ref<ManagementSession | null>(null)
  let epoch = 0,
    requestVersion = 0,
    disposed = false
  let controller: AbortController | undefined
  const capture = () => ({ token: account.sessionId, epoch })
  const isCurrent = (snapshot: ReturnType<typeof capture>) =>
    !disposed &&
    Boolean(snapshot.token) &&
    snapshot.token === account.sessionId &&
    snapshot.epoch === epoch
  const can = (permission: string) =>
    permissionSession.value?.permissions.includes(permission) === true
  function hideUnauthorizedData(message: string) {
    requestVersion++
    controller?.abort()
    permissionSession.value = null
    data.value = null
    error.value = message
    loading.value = false
  }
  async function permissions(snapshot: ReturnType<typeof capture>) {
    let value: ManagementSession
    try {
      value = await managementApi.permissions(role, { token: snapshot.token })
    } catch (reason) {
      if (isCurrent(snapshot)) hideUnauthorizedData(errorMessage(reason))
      throw reason
    }
    if (!isCurrent(snapshot)) return null
    permissionSession.value = value
    if (
      !(Array.isArray(readPermission) ? readPermission : [readPermission]).some((key) =>
        value.permissions.includes(key),
      )
    ) {
      hideUnauthorizedData('当前账号没有查看权限，请联系管理员。')
      throw new ApiError('当前账号没有查看权限，请联系管理员。', 'FORBIDDEN', 403, {
        operationState: 'REJECTED',
      })
    }
    return value
  }
  async function load() {
    controller?.abort()
    const request = new AbortController(),
      snapshot = capture(),
      version = ++requestVersion
    controller = request
    loading.value = true
    error.value = ''
    data.value = null
    if (!snapshot.token) {
      loading.value = false
      return
    }
    try {
      const session = await permissions(snapshot)
      if (!session || !isCurrent(snapshot) || version !== requestVersion) return
      const value = await loader(session, { token: snapshot.token, signal: request.signal })
      if (isCurrent(snapshot) && !request.signal.aborted && version === requestVersion)
        data.value = value
    } catch (reason) {
      if (isCurrent(snapshot) && !request.signal.aborted && version === requestVersion)
        error.value = errorMessage(reason)
    } finally {
      if (isCurrent(snapshot) && version === requestVersion) loading.value = false
    }
  }
  async function authorize(
    permission: string,
    snapshot: ReturnType<typeof capture>,
    shopId?: string,
  ) {
    const session = await permissions(snapshot)
    if (!session || !isCurrent(snapshot)) return false
    if (!session.permissions.includes(permission) || (shopId && session.tenantId !== shopId)) {
      if (shopId && session.tenantId !== shopId) {
        hideUnauthorizedData('店铺身份已改变，请重新加载。')
      }
      throw new ApiError('当前账号没有执行此操作的权限。', 'FORBIDDEN', 403, {
        operationState: 'REJECTED',
      })
    }
    return true
  }
  watch(
    () => [route.fullPath, account.sessionId],
    () => {
      epoch++
      controller?.abort()
      permissionSession.value = null
      data.value = null
      error.value = ''
      reset()
      void load()
    },
    { immediate: true, flush: 'sync' },
  )
  onBeforeUnmount(() => {
    disposed = true
    epoch++
    controller?.abort()
    reset()
  })
  return { data, loading, error, permissionSession, capture, isCurrent, can, load, authorize }
}
