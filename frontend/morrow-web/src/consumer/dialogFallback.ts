import { nextTick, onBeforeUnmount, onMounted, type Ref } from 'vue'
import './dialogFallback.css'

/** Only the consumer's own dialog elements need a shim on older WebKit. */
export function useDialogFallback(root: Ref<HTMLElement | undefined>) {
  const probe = document.createElement('dialog')
  if (typeof probe.showModal === 'function' && typeof probe.close === 'function') return
  let dispose: (() => void) | undefined
  onMounted(() => {
    if (root.value) dispose = install(root.value)
  })
  onBeforeUnmount(() => dispose?.())
}

function install(root: HTMLElement) {
  const backdrop = document.createElement('div')
  backdrop.className = 'consumer-dialog-shade'
  const controls =
    'button:not([disabled]),a[href],input:not([disabled]),textarea:not([disabled]),select:not([disabled])'
  let active: HTMLDialogElement | undefined
  let opener: HTMLElement | null

  // A touch on a button does not necessarily focus it in Safari.
  function remember(event: MouseEvent) {
    if (!active && event.target instanceof Element)
      opener = event.target.closest<HTMLElement>(controls)
  }
  function close(restore = true) {
    if (!active) return
    const dialog = active
    active = undefined
    dialog.open = false
    dialog.removeAttribute('open')
    backdrop.remove()
    document.documentElement.classList.remove('consumer-dialog-open')
    if (restore) {
      dialog.dispatchEvent(new Event('close'))
      if (opener?.isConnected) opener.focus({ preventScroll: true })
    }
    opener = null
  }
  function cancel() {
    if (active?.dispatchEvent(new Event('cancel', { cancelable: true }))) close()
  }
  function keydown(event: KeyboardEvent) {
    if (!active) return
    if (event.key === 'Escape') {
      event.preventDefault()
      cancel()
    } else if (event.key === 'Tab') {
      const items = [...active.querySelectorAll<HTMLElement>(controls)].filter(
        (el) => el.getClientRects().length,
      )
      const index = items.indexOf(document.activeElement as HTMLElement)
      if (index < 0 || (event.shiftKey ? index === 0 : index === items.length - 1)) {
        event.preventDefault()
        ;(items[event.shiftKey ? items.length - 1 : 0] ?? active).focus()
      }
    }
  }
  function register(dialog: HTMLDialogElement) {
    if (dialog.hasAttribute('data-consumer-dialog')) return
    dialog.dataset.consumerDialog = ''
    dialog.setAttribute('role', 'dialog')
    dialog.setAttribute('aria-modal', 'true')
    dialog.tabIndex = -1
    // Keep the element in its Vue subtree. Never patch shared browser prototypes.
    dialog.showModal = () => {
      if (active || !root.contains(dialog)) return
      active = dialog
      if (!opener?.isConnected && document.activeElement instanceof HTMLElement)
        opener = document.activeElement
      dialog.before(backdrop)
      document.documentElement.classList.add('consumer-dialog-open')
      dialog.open = true
      dialog.setAttribute('open', '')
      void nextTick(() => {
        if (active === dialog) (dialog.querySelector<HTMLElement>(controls) ?? dialog).focus()
      })
    }
    dialog.close = () => {
      if (active === dialog) close()
    }
  }
  // Route views and the review tab insert their dialogs after the shell has mounted.
  function scan(node: Node) {
    if (!(node instanceof Element)) return
    if (node.localName === 'dialog') register(node as HTMLDialogElement)
    else node.querySelectorAll('dialog').forEach(register)
  }
  const observer = new MutationObserver((records) => {
    if (active && !root.contains(active)) close(false)
    for (const record of records) record.addedNodes.forEach(scan)
  })
  scan(root)
  observer.observe(root, { childList: true, subtree: true })
  backdrop.addEventListener('click', cancel)
  root.addEventListener('click', remember, true)
  document.addEventListener('keydown', keydown)
  return () => {
    observer.disconnect()
    root.removeEventListener('click', remember, true)
    document.removeEventListener('keydown', keydown)
    close(false)
  }
}
