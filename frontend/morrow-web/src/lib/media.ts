export function mediaUrl(path?: string): string {
  if (!path) return ''
  if (
    typeof window !== 'undefined' &&
    ['5180', '5280'].includes(window.location.port) &&
    /^(127\.0\.0\.1|localhost)$/.test(window.location.hostname) &&
    /^http:\/\/(?:127\.0\.0\.1|localhost):9000\/mall4cloud\/morrow\/ready\/\d+\/\d+\/\d+\/[a-f\d-]{36}$/i.test(
      path,
    )
  ) {
    return new URL(path).pathname
  }
  if (/^https?:\/\//i.test(path)) return path
  if (/^[a-z][a-z\d+.-]*:/i.test(path) || path.startsWith('//')) return ''
  return `${(import.meta.env.VITE_MEDIA_BASE_URL || '').replace(/\/$/, '')}/${path.replace(/^\//, '')}`
}
