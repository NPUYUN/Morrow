export function mediaUrl(path?: string): string {
  if (!path) return ''
  if (
    typeof window !== 'undefined' &&
    __MORROW_SITE__ === 'consumer' &&
    window.location.hostname.toLowerCase() !== 'app.morrow.local' &&
    // A phone's loopback address is not the server. Only public object paths
    // may use the site proxy. Keep private signed URLs and external CDNs intact.
    /^http:\/\/(?:127\.0\.0\.1|localhost):(?:9000|19000)\/mall4cloud\/(?:morrow\/ready\/\d+\/\d+\/\d+\/[a-f\d-]{36}|morrow-demo\/[a-f\d]{24}\.(?:jpg|jpeg|png|webp))$/.test(
      path,
    )
  ) {
    return new URL(path).pathname
  }
  if (/^https?:\/\//i.test(path)) return path
  if (/^[a-z][a-z\d+.-]*:/i.test(path) || path.startsWith('//')) return ''
  return `${(import.meta.env.VITE_MEDIA_BASE_URL || '').replace(/\/$/, '')}/${path.replace(/^\//, '')}`
}
