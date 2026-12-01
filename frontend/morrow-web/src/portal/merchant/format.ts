import type { MerchantOrderSummary, MerchantProduct } from './api'

export function formatCnyFee(fee: number | null | undefined) {
  if (fee === null || fee === undefined || !Number.isSafeInteger(fee) || fee < 0)
    return '金额暂不可用'
  const yuan = Math.floor(fee / 100)
  const cents = String(fee % 100).padStart(2, '0')
  return `¥${new Intl.NumberFormat('zh-CN').format(yuan)}.${cents}`
}

export function formatChinaTime(value: string | null | undefined) {
  if (!value) return '—'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return '—'
  return new Intl.DateTimeFormat('zh-CN', {
    timeZone: 'Asia/Shanghai',
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
  }).format(date)
}

export function productReviewLabel(status: MerchantProduct['reviewStatus']) {
  return {
    DRAFT: '草稿',
    PENDING: '审核中',
    APPROVED: '审核通过',
    REJECTED: '审核驳回',
    LEGACY_UNVERIFIED: '待核验',
  }[status]
}

export function productSaleLabel(status: MerchantProduct['saleStatus']) {
  return {
    ON_SALE: '销售中',
    OFF_SHELF: '已下架',
    SHOP_CLOSED: '店铺暂停营业',
    REVIEWING: '审核中',
    REJECTED: '审核驳回',
    CATEGORY_DISABLED: '分类已停用',
    DELETED: '已删除',
    UNKNOWN: '状态待核验',
  }[status]
}

export function orderStatusLabel(status: MerchantOrderSummary['status']) {
  return {
    1: '待付款',
    2: '待发货',
    3: '待收货',
    5: '已完成',
    6: '已关闭',
  }[status]
}

export function csvCell(value: unknown) {
  let text = String(value ?? '')
  if (/^[\u0000-\u0020]*[=+\-@]/.test(text) || /^[\t\r]/.test(text)) text = `'${text}`
  return `"${text.replaceAll('"', '""')}"`
}

export function createCsv(headers: string[], rows: unknown[][]) {
  return [headers, ...rows].map((row) => row.map(csvCell).join(',')).join('\r\n')
}

export function downloadCsv(filename: string, headers: string[], rows: unknown[][]) {
  const content = `\uFEFF${createCsv(headers, rows)}`
  const url = URL.createObjectURL(new Blob([content], { type: 'text/csv;charset=utf-8' }))
  const anchor = document.createElement('a')
  anchor.href = url
  anchor.download = filename
  anchor.click()
  URL.revokeObjectURL(url)
}
