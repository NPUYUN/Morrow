export interface PaidOrderProjection {
  orderId: string
  status: number
  paymentGroupId: string | null
  availableActions: string[]
}

/** The marker only schedules bounded reads; it never grants an action to the client. */
export function needsPostPaymentProjectionRefresh(
  order: PaidOrderProjection,
  confirmedPaymentGroupId: string,
) {
  return (
    /^[1-9]\d{0,18}$/.test(confirmedPaymentGroupId) &&
    order.paymentGroupId === confirmedPaymentGroupId &&
    (order.status === 1 || order.status === 2) &&
    !order.availableActions.includes('CANCEL_PAID')
  )
}
