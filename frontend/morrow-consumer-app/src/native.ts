import { registerPlugin } from '@capacitor/core'
import { installSecureSession } from '../../morrow-web/src/lib/secure-session'
interface NativePlugin {
  readSession(): Promise<{ value: string | null }>
  writeSession(value: { value: string }): Promise<void>
  clearSession(): Promise<void>
  minimize(): Promise<void>
}
export const native = registerPlugin<NativePlugin>('MorrowNative')
async function readVault() {
  // A WebView navigation can discard a bridge reply. Reading is safe to retry;
  // never mount the authenticated application before its vault is available.
  for (let attempt = 0; attempt < 2; attempt++) {
    let timer: ReturnType<typeof setTimeout> | undefined
    try {
      return await Promise.race([
        native.readSession(),
        new Promise<never>((_, reject) => {
          timer = setTimeout(() => reject(new Error('无法读取登录状态')), 5000)
        }),
      ])
    } catch (error) {
      if (attempt === 1) throw error
    } finally {
      clearTimeout(timer)
    }
  }
  throw new Error('无法读取登录状态')
}
export async function initializeNative() {
  let value = (await readVault()).value
  let pending: Promise<void> = Promise.resolve()
  const schedule = (write: () => Promise<void>) => {
    pending = pending.catch(() => {}).then(write)
    // Prevent unhandled rejection on background expiry; explicit flush still rejects.
    void pending.catch(() => {
      if (value !== null) {
        value = null
        window.dispatchEvent(new Event('morrow:session-expired'))
      }
      window.dispatchEvent(new Event('morrow:vault-error'))
    })
  }
  installSecureSession({
    read: () => value,
    write: (next) => {
      value = next
      schedule(() => native.writeSession({ value: next }))
    },
    clear: () => {
      value = null
      schedule(() => native.clearSession())
    },
    flush: () => pending,
  })
}
