import { protectedRequest } from './session'
import { id, integer, invalid, row, rows } from './transport'

export function beijingTime(value: unknown): string {
  if (typeof value !== 'string' || !Number.isFinite(Date.parse(value)))
    return invalid('消息时间无效。')
  const date = new Date(Date.parse(value) + 8 * 3600000)
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${date.getUTCFullYear()}-${pad(date.getUTCMonth() + 1)}-${pad(date.getUTCDate())} ${pad(date.getUTCHours())}:${pad(date.getUTCMinutes())}`
}
export async function unreadMessages() {
  return integer(
    row(await protectedRequest('GET', '/mall4cloud_user/a/messages/unread-count')).unreadCount,
  )
}
export async function messages(page: number, unreadOnly: boolean) {
  const value = row(
    await protectedRequest('GET', '/mall4cloud_user/a/messages/page', {
      query: { pageNum: page, pageSize: 20, unreadOnly },
    }),
  )
  const list = rows(value.list).map((value) => {
    const item = row(value),
      target = row(item.target)
    if (
      typeof item.title !== 'string' ||
      typeof item.content !== 'string' ||
      !['ORDER', 'AFTERSALE', 'POINTS_EXPIRY', 'SYSTEM', 'SECURITY', 'SHOP_APPLICATION'].includes(
        String(item.type),
      ) ||
      !['ORDER', 'AFTERSALE', 'POINTS', 'SHOP_APPLICATION', 'SECURITY', 'NONE'].includes(
        String(target.type),
      )
    )
      return invalid()
    const targetId = ['ORDER', 'AFTERSALE', 'SHOP_APPLICATION', 'SECURITY'].includes(
      String(target.type),
    )
      ? id(target.id)
      : null
    if (targetId === null && target.id !== null) return invalid()
    if (item.readAt !== null) beijingTime(item.readAt)
    return {
      ...item,
      messageId: id(item.messageId),
      createdLabel: beijingTime(item.createdAt),
      target: { type: String(target.type), id: targetId },
    }
  })
  if (integer(value.pageNum, 1) !== page) return invalid()
  return { list, pages: integer(value.pages), unreadCount: integer(value.unreadCount) }
}
export function readMessages(ids: string[], all = false) {
  return protectedRequest('PUT', '/mall4cloud_user/a/messages/read', { data: { ids, all } })
}
