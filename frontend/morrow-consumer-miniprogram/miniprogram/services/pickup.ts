import { row, rows, id, invalid } from './transport'
import { beijingTime } from './notifications'

export function pickupResult(value: unknown, aftersaleId: string, key?: string) {
  const result = row(value),
    address = row(result.address),
    logistics = row(result.logistics)
  if (
    id(result.aftersaleId) !== aftersaleId ||
    typeof result.requestKey !== 'string' ||
    !/^[A-Za-z0-9_-]{16,128}$/.test(result.requestKey) ||
    (key !== undefined && key !== result.requestKey) ||
    !['PENDING', 'BOOKED', 'CANCELLED', 'FAILED'].includes(String(result.status)) ||
    logistics.mode !== 'TEST' ||
    logistics.carrierCode !== 'TEST_PICKUP' ||
    typeof logistics.trackingNumber !== 'string' ||
    !logistics.trackingNumber.startsWith('TESTPU') ||
    !['CREATED', 'COLLECTED', 'IN_TRANSIT', 'DELIVERED'].includes(String(logistics.status)) ||
    Date.parse(String(result.endsAt)) <= Date.parse(String(result.startsAt))
  )
    return invalid('取件响应不完整，请重新读取预约结果。')
  const events = rows(logistics.events).map((value) => {
    const event = row(value)
    if (
      typeof event.description !== 'string' ||
      !['CREATED', 'COLLECTED', 'IN_TRANSIT', 'DELIVERED'].includes(String(event.status))
    )
      return invalid()
    return { ...event, timeLabel: beijingTime(event.time) }
  })
  for (const field of ['consignee', 'mobile', 'province', 'city', 'area', 'addr'])
    if (typeof address[field] !== 'string') return invalid()
  id(address.addrId)
  return {
    ...result,
    aftersaleId: id(result.aftersaleId),
    requestKey: result.requestKey,
    status: String(result.status),
    appointmentId: id(result.appointmentId),
    timeSlotId: id(result.timeSlotId),
    startsLabel: beijingTime(result.startsAt),
    endsLabel: beijingTime(result.endsAt),
    address,
    logistics: {
      ...logistics,
      trackingNumber: logistics.trackingNumber,
      mode: 'TEST',
      status: String(logistics.status),
      events,
    },
  }
}
