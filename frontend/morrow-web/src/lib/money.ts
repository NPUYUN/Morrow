// Mall4Cloud prices are integer cents. Never perform checkout arithmetic in floats.
export function money(cents: number | null | undefined): string {
  if (cents == null || !Number.isSafeInteger(cents) || cents < 0) return '—'
  return `¥${Math.floor(cents / 100).toLocaleString('zh-CN')}.${String(cents % 100).padStart(2, '0')}`
}

export function toCents(value: string): number | undefined {
  const clean = value.trim()
  if (!/^\d{1,8}(\.\d{1,2})?$/.test(clean)) return undefined
  const [whole, fraction = ''] = clean.split('.')
  return Number(whole) * 100 + Number(fraction.padEnd(2, '0'))
}
