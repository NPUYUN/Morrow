/** Native adapter is installed before the router is imported. Web keeps sessionStorage. */
export interface SecureSessionAdapter {
  read(): string | null
  write(value: string): void
  clear(): void
  flush(): Promise<void>
}
let adapter: SecureSessionAdapter | undefined
export function installSecureSession(value: SecureSessionAdapter) {
  adapter = value
}
export const secureSession = () => adapter
export const flushSession = () => adapter?.flush() ?? Promise.resolve()
