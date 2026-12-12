export const aftersaleLabel = (status: string) =>
  ({
    PENDING_REVIEW: '待审核',
    WAIT_RETURN: '等待买家寄回',
    RETURNING: '买家已寄回',
    WAIT_INSPECTION: '等待验货',
    REFUNDING: '退款处理中',
    COMPLETED: '已完成',
    REJECTED: '已驳回',
    PLATFORM_PENDING: '平台处理中',
    CLOSED: '已关闭',
  })[status] || '状态待确认'
export const reviewLabel = (status: string) =>
  ({ PENDING: '待审核', APPROVED: '已通过', REJECTED: '已驳回' })[status] || '状态待确认'
export function pageQuery(query: Record<string, unknown>) {
  const page = Number(query.pageNum),
    size = Number(query.pageSize)
  return {
    pageNum: Number.isSafeInteger(page) && page > 0 ? Math.min(page, 1000000) : 1,
    pageSize: [10, 20, 50].includes(size) ? size : 20,
    ...(typeof query.keyword === 'string' && query.keyword.trim()
      ? { keyword: query.keyword.trim().slice(0, 100) }
      : {}),
  }
}
