import { onMounted, onUnmounted, ref, shallowRef, type Ref } from 'vue'
import { errorMessage } from '../api/client'

interface SearchPage<T> {
  list: T[]
  total: number
  pages: number
  pageNum?: number
}

/** The URL identifies the first page. Touch scrolling extends it without adding history entries. */
export function useSearchPages<T>(
  firstPage: Readonly<Ref<number>>,
  fetchPage: (number: number, signal: AbortSignal) => Promise<SearchPage<T>>,
  id: (item: T) => string,
) {
  const list = shallowRef<T[]>([])
  const total = ref(0)
  const pages = ref(0)
  const page = ref(firstPage.value)
  const loading = ref(false)
  const error = ref('')
  const appending = ref(false)
  const appendError = ref('')
  const pager = ref<HTMLElement>()
  let request: AbortController | undefined
  let timer: ReturnType<typeof setTimeout> | undefined
  const mobile = window.matchMedia('(max-width: 1024px), (pointer: coarse)')

  function reset() {
    clearTimeout(timer)
    start = undefined
    request?.abort()
    list.value = []
    total.value = pages.value = 0
    page.value = firstPage.value
    error.value = appendError.value = ''
    loading.value = appending.value = false
  }

  async function read(append: boolean) {
    const number = append ? page.value + 1 : firstPage.value
    const current = new AbortController()
    request = current
    loading.value = !append
    appending.value = append
    appendError.value = ''
    try {
      const result = await fetchPage(number, current.signal)
      if (current.signal.aborted) return
      if (result.pageNum !== undefined && result.pageNum !== number)
        throw new Error('返回的页码不匹配，请重试。')
      const seen = new Set(list.value.map((item) => String(id(item))))
      const rows = [...list.value]
      for (const item of result.list) {
        const key = String(id(item))
        if (!seen.has(key)) rows.push(item)
        seen.add(key)
      }
      list.value = rows
      total.value = result.total
      pages.value = result.pages
      page.value = number
    } catch (reason) {
      if (current.signal.aborted) return
      if (append) appendError.value = errorMessage(reason)
      else error.value = errorMessage(reason)
    } finally {
      if (!current.signal.aborted) loading.value = appending.value = false
    }
  }

  function reload() {
    reset()
    return read(false)
  }

  function next() {
    if (loading.value || appending.value || page.value >= pages.value || page.value >= 500) return
    void read(true)
  }

  // A visible pager on a tall tablet is not by itself a request to fetch all pages.
  // Wait for scrolling to settle so a tap on a manual page control always has priority.
  function reachedEnd() {
    if (!mobile.matches || !pager.value || appendError.value || loading.value || appending.value)
      return
    const rect = pager.value.getBoundingClientRect()
    if (rect.top >= 0 && rect.bottom <= window.innerHeight + 1) next()
  }
  let previousY = window.scrollY
  function scroll() {
    clearTimeout(timer)
    if (pager.value && mobile.matches && window.scrollY > previousY && !appending.value)
      timer = setTimeout(reachedEnd, 180)
    previousY = window.scrollY
  }
  let start: Touch | undefined
  function touchStart(event: TouchEvent) {
    clearTimeout(timer)
    start =
      pager.value && !appending.value && event.touches.length === 1 ? event.touches[0] : undefined
  }
  function touchEnd(event: TouchEvent) {
    const end = event.changedTouches[0]
    if (
      start &&
      end &&
      start.identifier === end.identifier &&
      start.clientY - end.clientY > Math.max(32, Math.abs(end.clientX - start.clientX))
    ) {
      // Short results and iOS overscroll sometimes produce no scroll event.
      clearTimeout(timer)
      timer = setTimeout(reachedEnd, 180)
    }
    start = undefined
  }
  onMounted(() => {
    window.addEventListener('scroll', scroll, { passive: true })
    window.addEventListener('touchstart', touchStart, { passive: true })
    window.addEventListener('touchend', touchEnd, { passive: true })
  })
  onUnmounted(() => {
    clearTimeout(timer)
    request?.abort()
    window.removeEventListener('scroll', scroll)
    window.removeEventListener('touchstart', touchStart)
    window.removeEventListener('touchend', touchEnd)
  })
  return {
    list,
    total,
    pages,
    page,
    loading,
    error,
    pager,
    appending,
    appendError,
    reset,
    reload,
    next,
  }
}
