import { onBeforeUnmount, ref, watch, type Ref } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessageBox } from 'element-plus'
import 'element-plus/es/components/message-box/style/css'
import { ApiError, errorMessage, operationState } from '../../api/client'
import { useSession } from '../../stores/session'
import {
  createMerchantWriteIntent,
  readMerchantWriteIntent,
  clearMerchantWriteIntent,
  merchantWriteStorageKey,
  type MerchantWriteIntent,
  type MerchantWriteKind,
} from '../merchant/write-intents'

interface PageBoundary {
  capture: () => { token: string; epoch: number }
  isCurrent: (snapshot: { token: string; epoch: number }) => boolean
  authorize: (
    permission: string,
    snapshot: { token: string; epoch: number },
    shopId?: string,
  ) => Promise<boolean>
  load: () => Promise<void>
}
export function useManagedOperation(page: PageBoundary) {
  const route = useRoute(),
    account = useSession(),
    busy = ref(false),
    notice = ref('')
  const pending: Ref<MerchantWriteIntent | null> = ref(null),
    corrupt = ref(false)
  let confirming = false,
    operationVersion = 0
  let scope:
    { kind: MerchantWriteKind; id: string; path: string; method: 'POST' | 'PUT' } | undefined
  function reset() {
    operationVersion++
    busy.value = false
    pending.value = null
    corrupt.value = false
    notice.value = ''
    scope = undefined
    if (confirming) ElMessageBox.close()
    confirming = false
  }
  function restore(
    kind: MerchantWriteKind,
    id: string,
    path: string,
    method: 'POST' | 'PUT' = 'POST',
  ) {
    scope = { kind, id, path, method }
    const value = readMerchantWriteIntent(kind, id, account.accessToken)
    const exists = sessionStorage.getItem(merchantWriteStorageKey(kind, id)) !== null
    const valid =
      value &&
      value.path === path &&
      value.method === method &&
      /^[A-Za-z0-9_-]{16,128}$/.test(value.idempotencyKey) &&
      Number.isSafeInteger(value.body.version) &&
      Number(value.body.version) >= 0
    pending.value = valid ? value : null
    corrupt.value = exists && !valid
  }
  function clear() {
    if (scope && pending.value)
      clearMerchantWriteIntent(scope.kind, scope.id, pending.value.operationId)
    pending.value = null
  }
  function acknowledgeRead() {
    if (busy.value || !scope) return
    if (pending.value) clear()
    else if (corrupt.value) sessionStorage.removeItem(merchantWriteStorageKey(scope.kind, scope.id))
    corrupt.value = false
    notice.value = '已核对当前记录，请按最新内容继续操作。'
  }
  async function run(options: {
    kind: MerchantWriteKind
    id: string
    path: string
    method?: 'POST' | 'PUT'
    body?: object
    permission: string
    shopId?: string
    confirmation?: string
    recovering?: boolean
    send: (intent: MerchantWriteIntent, token: string) => Promise<unknown>
  }) {
    if (busy.value || corrupt.value || (!options.recovering && pending.value)) return
    const snapshot = page.capture(),
      version = ++operationVersion
    const current = () => version === operationVersion && page.isCurrent(snapshot)
    busy.value = true
    notice.value = ''
    let intent: MerchantWriteIntent | null = options.recovering ? pending.value : null
    try {
      if (!(await page.authorize(options.permission, snapshot, options.shopId)) || !current())
        return
      if (options.confirmation && !options.recovering) {
        confirming = true
        try {
          await ElMessageBox.confirm(options.confirmation, '确认操作', {
            confirmButtonText: '确认提交',
            cancelButtonText: '返回核对',
          })
        } catch {
          return
        } finally {
          if (current()) confirming = false
        }
      }
      if (!current()) return
      if (!intent)
        intent = createMerchantWriteIntent(
          options.kind,
          options.id,
          options.method || 'POST',
          options.path,
          options.body || {},
          snapshot.token,
        )
      pending.value = intent
      scope = {
        kind: options.kind,
        id: options.id,
        path: options.path,
        method: options.method || 'POST',
      }
      await options.send(intent, snapshot.token)
      if (!current()) return
      clear()
      notice.value = '处理结果已更新。'
      await page.load()
    } catch (reason) {
      if (!current()) return
      if (!intent) {
        notice.value = errorMessage(reason)
        return
      }
      if (operationState(reason) === 'REJECTED') {
        // Revocation only refuses this attempt; it does not resolve an older unknown attempt.
        if (!(
          options.recovering &&
          reason instanceof ApiError &&
          [401, 403].includes(reason.status)
        ))
          clear()
        notice.value =
          errorMessage(reason) +
          (reason instanceof ApiError && reason.details.fieldErrors?.length
            ? ' ' + reason.details.fieldErrors.map((field) => field.message).join('；')
            : '')
        if (!(reason instanceof ApiError && reason.status === 422)) await page.load()
      } else {
        pending.value = intent
        notice.value = '操作结果尚未确认，请先查询当前记录。'
        await page.load()
      }
    } finally {
      if (current()) busy.value = false
    }
  }
  watch(() => [route.fullPath, account.accessToken], reset, { flush: 'sync' })
  onBeforeUnmount(reset)
  return { busy, notice, pending, corrupt, restore, run, acknowledgeRead, clear }
}
