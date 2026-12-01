import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { errorMessage } from '../../api/client'
import { useSession } from '../../stores/session'
import { merchantApi, type MerchantPermissionSession } from './api'

export interface MerchantSnapshot {
  token: string
  generation: number
}

export function merchantSnapshotMatches(
  snapshot: MerchantSnapshot,
  currentToken: string,
  currentGeneration: number,
  mounted: boolean,
) {
  return (
    mounted &&
    snapshot.token.length > 0 &&
    snapshot.token === currentToken &&
    snapshot.generation === currentGeneration
  )
}

export function useMerchantContext() {
  const session = useSession()
  const accessToken = computed(() => session.accessToken)
  const permissionSession = ref<MerchantPermissionSession | null>(null)
  const permissionError = ref('')
  const permissionLoading = ref(false)
  let generation = 0
  let disposed = false
  let permissionController: AbortController | undefined

  function capture(): MerchantSnapshot {
    return { token: accessToken.value, generation }
  }

  function isCurrent(snapshot: MerchantSnapshot) {
    return merchantSnapshotMatches(snapshot, accessToken.value, generation, !disposed)
  }

  async function refreshPermissions(snapshot = capture()) {
    if (!isCurrent(snapshot)) return null
    permissionController?.abort()
    const controller = new AbortController()
    permissionController = controller
    permissionLoading.value = true
    permissionError.value = ''
    try {
      const result = await merchantApi.permissions({
        accessToken: snapshot.token,
        signal: controller.signal,
      })
      if (!isCurrent(snapshot) || controller.signal.aborted) return null
      permissionSession.value = result
      return result
    } catch (error) {
      if (!isCurrent(snapshot) || controller.signal.aborted) return null
      permissionSession.value = null
      permissionError.value = errorMessage(error)
      return null
    } finally {
      if (isCurrent(snapshot) && permissionController === controller) {
        permissionLoading.value = false
      }
    }
  }

  function can(permission: string) {
    return permissionSession.value?.permissions.includes(permission) === true
  }

  watch(accessToken, () => {
    generation++
    permissionController?.abort()
    permissionSession.value = null
    permissionError.value = ''
    permissionLoading.value = false
    if (accessToken.value) void refreshPermissions(capture())
  })

  onMounted(() => {
    void refreshPermissions()
  })
  onBeforeUnmount(() => {
    disposed = true
    permissionController?.abort()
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
