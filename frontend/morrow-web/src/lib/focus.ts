export function focusPage() {
  const target = document.querySelector<HTMLElement>('main')
  if (target) {
    target.tabIndex = -1
    target.focus({ preventScroll: true })
  }
}
