import { describe, expect, it } from 'vitest'
import { beijingCalendarDate, orderDateBoundary, orderDateRange } from './order-filter-dates'

describe('merchant order Beijing date filters', () => {
  const now = new Date('2026-12-31T16:30:00.000Z')

  it('uses Beijing calendar date across UTC year boundaries', () => {
    expect(beijingCalendarDate(now)).toBe('2027-01-01')
    expect(orderDateRange('today', now)).toEqual({ startsOn: '2027-01-01', endsOn: '2027-01-01' })
    expect(orderDateRange('yesterday', now)).toEqual({
      startsOn: '2026-12-31',
      endsOn: '2026-12-31',
    })
    expect(orderDateRange('last7', now)).toEqual({ startsOn: '2026-12-26', endsOn: '2027-01-01' })
    expect(orderDateRange('last30', now)).toEqual({ startsOn: '2026-12-03', endsOn: '2027-01-01' })
  })

  it('converts inclusive Beijing day boundaries to UTC instants', () => {
    expect(orderDateBoundary('2026-12-31')).toBe('2026-12-30T16:00:00.000Z')
    expect(orderDateBoundary('2026-12-31', true)).toBe('2026-12-31T15:59:59.999Z')
    expect(orderDateBoundary('not-a-date')).toBeUndefined()
  })
})
