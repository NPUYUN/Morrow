import { onScopeDispose, ref, watch } from 'vue'
import { useSession } from '../stores/session'
import { readServiceIntent, serviceIntentScope } from '../lib/service-intents'

export function useCouponRecovery(ids: () => string[]) {
  const session = useSession(),
    pending = ref<Record<string, boolean>>({})
  let generation = 0
  async function refresh() {
    const current = ++generation,
      owner = session.sessionId
    pending.value = {}
    if (!owner) return
    const records: Record<string, boolean> = {}
    await Promise.all(
      ids().map(async (id) => {
        try {
          const scope = await serviceIntentScope(`coupon-claim.${id}`)
          if (readServiceIntent(scope)) records[id] = true
        } catch {
          /* Session change invalidates this read. */
        }
      }),
    )
    if (current === generation && owner === session.sessionId) pending.value = records
  }
  watch(() => [session.sessionId, ...ids()], refresh, { immediate: true })
  onScopeDispose(() => {
    generation++
  })
  return { pending, refresh }
}
