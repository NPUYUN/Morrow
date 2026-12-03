import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { errorMessage } from '../api/client'
import { useSession } from '../stores/session'
import { managementApi, type PermissionSession } from './management-api'

export function usePlatformManagementContext() {
  const session = useSession()
  const accessToken = computed(() => session.accessToken)
  const permissionSession = ref<PermissionSession | null>(null)
  const permissionError = ref('')
  const permissionLoading = ref(false)
  let generation = 0
  let disposed = false
  let controller: AbortController | undefined

  function capture() {
    return { token: accessToken.value, generation }
  }

  function isCurrent(snapshot: ReturnType<typeof capture>) {
    return (
      !disposed &&
      Boolean(snapshot.token) &&
      snapshot.token === accessToken.value &&
      snapshot.generation === generation
    )
  }

  async function refreshPermissions(snapshot = capture()) {
    if (!isCurrent(snapshot)) return null
    controller?.abort()
    const current = new AbortController()
    controller = current
    permissionLoading.value = true
    permissionError.value = ''
    try {
      const value = await managementApi.permissions('platform', {
        accessToken: snapshot.token,
        signal: current.signal,
      })
      if (!isCurrent(snapshot) || current.signal.aborted) return null
      permissionSession.value = value
      return value
    } catch (error) {
      if (!isCurrent(snapshot) || current.signal.aborted) return null
      permissionSession.value = null
      permissionError.value = errorMessage(error)
      return null
    } finally {
      if (isCurrent(snapshot) && controller === current) permissionLoading.value = false
    }
  }

  function can(permission: string) {
    return permissionSession.value?.permissions.includes(permission) === true
  }

  watch(accessToken, () => {
    generation++
    controller?.abort()
    permissionSession.value = null
    permissionError.value = ''
    permissionLoading.value = false
    if (accessToken.value) void refreshPermissions(capture())
  })
  onMounted(() => void refreshPermissions())
  onBeforeUnmount(() => {
    disposed = true
    controller?.abort()
  })

  return {
    accessToken,
    permissionSession,
    permissionError,
    permissionLoading,
    capture,
    isCurrent,
    can,
    refreshPermissions,
  }
}
