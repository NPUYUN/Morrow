import type { ObjectDirective } from 'vue'
import './loadingImage.css'

function begin(img: HTMLImageElement) {
  img.classList.remove('thumbnail-failed')
  img.classList.add('thumbnail-loading')
  img.setAttribute('aria-busy', 'true')
}
function finish(event: Event) {
  const img = event.currentTarget as HTMLImageElement
  if (!img.complete) return
  img.classList.remove('thumbnail-loading')
  img.classList.toggle('thumbnail-failed', !img.naturalWidth)
  img.removeAttribute('aria-busy')
}
// Keep the original img element so table, gallery and preview dimensions stay intact.
export const vLoadingImage: ObjectDirective<HTMLImageElement> = {
  created(img) {
    begin(img)
    img.addEventListener('load', finish)
    img.addEventListener('error', finish)
  },
  beforeUpdate(img, _, next, prev) {
    if (next.props?.src !== prev?.props?.src) begin(img)
  },
  beforeUnmount(img) {
    img.removeEventListener('load', finish)
    img.removeEventListener('error', finish)
  },
}
