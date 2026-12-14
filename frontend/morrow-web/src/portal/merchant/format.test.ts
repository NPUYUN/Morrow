import { describe, expect, it } from 'vitest'
import { createCsv, csvCell, formatChinaTime, formatCnyFee } from './format'

describe('merchant money, time, and current-page export helpers', () => {
  it('formats integer fen without floating point rounding and preserves unknown amounts', () => {
    expect(formatCnyFee(12005)).toBe('¥120.05')
    expect(formatCnyFee(null)).toBe('金额暂不可用')
  })

  it('renders UTC timestamps in Beijing and rejects malformed values', () => {
    expect(formatChinaTime('2026-11-30T01:00:00Z')).toContain('09:00')
    expect(formatChinaTime('not a timestamp')).toBe('—')
  })

  it('quotes formula-like CSV text and doubles embedded quotes without adding hidden columns', () => {
    expect(csvCell('=SUM(A1:A2)')).toBe('"\'=SUM(A1:A2)"')
    expect(csvCell('text "quoted"')).toBe('"text ""quoted"""')
    expect(createCsv(['订单号', '金额'], [['5001', '实付不可用']])).toBe(
      '"订单号","金额"\r\n"5001","实付不可用"',
    )
  })
})
