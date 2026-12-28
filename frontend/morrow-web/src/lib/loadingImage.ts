import type { ObjectDirective } from 'vue'
import './loadingImage.css'

function begin(img: HTMLImageElement) {
  img.dataset.imageState = 'loading'
  img.setAttribute('aria-busy', 'true')
}
function settle(img: HTMLImageElement) {
  if (!img.complete) return
  if (img.naturalWidth) delete img.dataset.imageState
  else img.dataset.imageState = 'failed'
  img.removeAttribute('aria-busy')
}
function finish(event: Event) {
  settle(event.currentTarget as HTMLImageElement)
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
  mounted: settle,
  updated: settle,
  beforeUnmount(img) {
    img.removeEventListener('load', finish)
    img.removeEventListener('error', finish)
  },
}
