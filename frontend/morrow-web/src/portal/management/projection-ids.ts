import { validPublicId } from '../../api/public-commerce'

export function matchesEmployeeShop(shopId: unknown, tenantId: string | undefined): boolean {
  if (!tenantId || !validPublicId(tenantId)) return false
  if (typeof shopId === 'number') return Number.isSafeInteger(shopId) && String(shopId) === tenantId
  return shopId === tenantId
}

// Zero-cash settlements use zero-<authorizationId>. Current approvals use a UUID,
// while older records may contain shorter, path-safe authorization keys.
export function isZeroSettlementId(value: unknown): value is string {
  return typeof value === 'string' && /^zero-[A-Za-z0-9_-]{1,80}$/.test(value)
}
