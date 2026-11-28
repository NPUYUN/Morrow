export function displayTime(value?: string) {
  if (!value || Number.isNaN(Date.parse(value))) return '—'
  return new Intl.DateTimeFormat('zh-CN', {
    timeZone: 'Asia/Shanghai',
    dateStyle: 'medium',
    timeStyle: 'short',
  }).format(new Date(value))
}
export function orderStatus(status: number) {
  return (
    ({ 1: '待付款', 2: '待发货', 3: '待收货', 5: '已完成', 6: '已关闭' } as Record<number, string>)[
      status
    ] || '状态待确认'
  )
}
export function normalizePaymentStatus(status: unknown) {
  return typeof status === 'string' &&
    ['PENDING', 'PROCESSING', 'SUCCEEDED', 'FAILED', 'UNKNOWN', 'CLOSED'].includes(status)
    ? status
    : 'UNKNOWN'
}
export function paymentStatus(status: string) {
  return (
    (
      {
        PENDING: '待支付',
        PROCESSING: '支付处理中',
        SUCCEEDED: '支付成功',
        FAILED: '支付未成功',
        UNKNOWN: '支付结果待确认',
        CLOSED: '支付已关闭',
      } as Record<string, string>
    )[status] || '支付结果待确认'
  )
}
export function paymentLink(value?: string) {
  if (!value) return ''
  try {
    const url = new URL(value)
    return url.protocol === 'https:' ||
      (url.protocol === 'http:' && ['localhost', '127.0.0.1'].includes(url.hostname))
      ? url.href
      : ''
  } catch {
    return ''
  }
}
// A stable key survives reloads and network ambiguity; only a different business input creates a new key.
export function idempotencyKey(scope: string) {
  const key = `morrow.idempotency.${scope}`
  let value = sessionStorage.getItem(key)
  if (!value) {
    value = crypto.randomUUID()
    sessionStorage.setItem(key, value)
  }
  return value
}
