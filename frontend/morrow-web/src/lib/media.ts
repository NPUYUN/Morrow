export function mediaUrl(path?: string): string {
  if (!path) return ''
  if (/^https?:\/\//i.test(path)) return path
  if (/^[a-z][a-z\d+.-]*:/i.test(path) || path.startsWith('//')) return ''
  return `${(import.meta.env.VITE_MEDIA_BASE_URL || '').replace(/\/$/, '')}/${path.replace(/^\//, '')}`
}
