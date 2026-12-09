import { computed, onScopeDispose, shallowRef, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { errorMessage, operationState } from '../api/client'
import { useSession } from '../stores/session'
import {
  beginServiceIntent,
  readServiceIntent,
  serviceIntentScope,
  updateServiceIntent,
} from '../lib/service-intents'

export function useConsumerProjection<T>(
  read: (signal: AbortSignal) => Promise<T>,
  key: () => unknown = () => '',
) {
  const session = useSession()
  const value = shallowRef<T>()
  const loading = ref(true)
  const error = ref('')
  let controller: AbortController | undefined
  async function load() {
    controller?.abort()
    const request = new AbortController()
    controller = request
    loading.value = true
    error.value = ''
    try {
      const result = await read(request.signal)
      if (!request.signal.aborted) value.value = result
    } catch (reason) {
      if (!request.signal.aborted) {
        value.value = undefined
        error.value = errorMessage(reason)
      }
    } finally {
      if (!request.signal.aborted) loading.value = false
    }
  }
  watch(
    [key, () => session.sessionId],
    () => {
      value.value = undefined
      void load()
    },
    { immediate: true, flush: 'sync' },
  )
  onScopeDispose(() => controller?.abort())
  return { value, loading, error, load }
}

export function useConsumerPagination() {
  const route = useRoute()
  const router = useRouter()
  const page = computed(() => Math.max(1, Math.min(500, Math.trunc(Number(route.query.page) || 1))))
  function changePage(next: number) {
    return router.push({
      path: route.path,
      query: { ...route.query, page: next === 1 ? undefined : next },
    })
  }
  return { page, changePage }
}

export async function sendConsumerIntent<T, TResult>(
  scope: string,
  data: T,
  send: (body: T, key: string) => Promise<TResult>,
) {
  const session = useSession()
  const owner = session.sessionId
  const sessionScope = await serviceIntentScope(scope)
  const previous = readServiceIntent<T>(sessionScope)
  if (previous && JSON.stringify(previous.body) !== JSON.stringify(data)) {
    throw new Error('上一次操作结果尚未确认，请用原来的选项确认结果。')
  }
  const intent = previous ?? beginServiceIntent(sessionScope, data)
  try {
    const response = await send(intent.body, intent.key)
    if (session.sessionId === owner) updateServiceIntent(sessionScope, intent, 'COMPLETED')
    return response
  } catch (reason) {
    const state = operationState(reason)
    if (session.sessionId === owner) updateServiceIntent(sessionScope, intent, state ?? 'UNKNOWN')
    throw reason
  }
}
