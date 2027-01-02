export type OrderDateRangeShortcut = 'today' | 'yesterday' | 'last7' | 'last30'

export interface OrderDateRange {
  startsOn: string
  endsOn: string
}

const DAY_MS = 24 * 60 * 60 * 1000
const BEIJING_OFFSET_MS = 8 * 60 * 60 * 1000

function formatDate(date: Date) {
  return `${date.getUTCFullYear()}-${String(date.getUTCMonth() + 1).padStart(2, '0')}-${String(
    date.getUTCDate(),
  ).padStart(2, '0')}`
}

export function beijingCalendarDate(now = new Date()) {
  return formatDate(new Date(now.getTime() + BEIJING_OFFSET_MS))
}

function shiftCalendarDate(date: string, days: number) {
  const value = new Date(`${date}T00:00:00Z`)
  value.setTime(value.getTime() + days * DAY_MS)
  return formatDate(value)
}

export function orderDateRange(shortcut: OrderDateRangeShortcut, now = new Date()): OrderDateRange {
  const today = beijingCalendarDate(now)
  switch (shortcut) {
    case 'today':
      return { startsOn: today, endsOn: today }
    case 'yesterday': {
      const yesterday = shiftCalendarDate(today, -1)
      return { startsOn: yesterday, endsOn: yesterday }
    }
    case 'last7':
      return { startsOn: shiftCalendarDate(today, -6), endsOn: today }
    case 'last30':
      return { startsOn: shiftCalendarDate(today, -29), endsOn: today }
  }
}

export function orderDateBoundary(date: string, endOfDay = false) {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(date)) return undefined
  const value = new Date(`${date}T${endOfDay ? '23:59:59.999' : '00:00:00'}+08:00`)
  return Number.isFinite(value.getTime()) ? value.toISOString() : undefined
}
