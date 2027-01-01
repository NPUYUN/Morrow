/** Pure, redacted checks shared by the local browser probes and offline tests. */

export function exactAftersaleEligibility(envelope, orderItemId, allowedType = 'RETURN_REFUND') {
  if (!envelope || envelope.code !== '00000' || !Array.isArray(envelope.data?.items)) {
    return { state: 'UNKNOWN', reason: 'ELIGIBILITY_RESPONSE_UNAVAILABLE' }
  }
  if (typeof orderItemId !== 'string' || !/^[1-9]\d*$/.test(orderItemId)) {
    return { state: 'UNKNOWN', reason: 'ORDER_ITEM_ID_INVALID' }
  }
  const matches = envelope.data.items.filter(
    (item) => typeof item?.orderItemId === 'string' && item.orderItemId === orderItemId,
  )
  if (matches.length !== 1) {
    return {
      state: 'UNKNOWN',
      reason: matches.length ? 'DUPLICATE_ELIGIBILITY_LINE' : 'ELIGIBILITY_LINE_MISSING',
    }
  }
  const allowedTypes = matches[0].allowedTypes
  if (!Array.isArray(allowedTypes)) {
    return { state: 'UNKNOWN', reason: 'ELIGIBILITY_TYPES_MISSING' }
  }
  const validType = (type) => type === 'REFUND_ONLY' || type === 'RETURN_REFUND'
  if (!validType(allowedType) || !allowedTypes.every(validType)) {
    return { state: 'UNKNOWN', reason: 'ELIGIBILITY_TYPE_INVALID' }
  }
  return allowedTypes.includes(allowedType)
    ? { state: 'ELIGIBLE', reason: null }
    : { state: 'NOT_ELIGIBLE', reason: 'TYPE_NOT_ALLOWED' }
}

export function assessImages(rows, { required = true } = {}) {
  const visible = Array.isArray(rows) ? rows.filter((row) => row?.visible === true) : []
  if (!visible.length) {
    return {
      state: required ? 'FAILED' : 'NO_IMAGES',
      reason: required ? 'REQUIRED_IMAGES_NOT_RENDERED' : null,
      total: 0,
      loaded: 0,
      placeholders: 0,
      pending: 0,
      undecoded: 0,
    }
  }
  let placeholders = 0
  let pending = 0
  let undecoded = 0
  let loaded = 0
  for (const row of visible) {
    if (row.fallback === true) placeholders++
    if (row.pending === true) pending++
    const decoded =
      row.complete === true &&
      Number.isInteger(row.naturalWidth) &&
      row.naturalWidth > 0 &&
      Number.isInteger(row.naturalHeight) &&
      row.naturalHeight > 0 &&
      row.decoded === true
    if (!decoded) undecoded++
    else loaded++
  }
  const failed = placeholders > 0 || pending > 0 || undecoded > 0
  return {
    state: failed ? 'FAILED' : 'PASS',
    reason: placeholders
      ? 'VISIBLE_FAILURE_PLACEHOLDER'
      : pending
        ? 'IMAGE_STILL_PENDING'
        : undecoded
          ? 'IMAGE_NOT_DECODED'
          : null,
    total: visible.length,
    loaded,
    placeholders,
    pending,
    undecoded,
  }
}

export function requiredTunnelStatus(requiredPorts, listeningPorts) {
  const required = [
    ...new Set((requiredPorts || []).filter((port) => Number.isInteger(port) && port > 0 && port <= 65535)),
  ].sort((a, b) => a - b)
  const listening = new Set((listeningPorts || []).filter((port) => Number.isInteger(port)))
  const missing = required.filter((port) => !listening.has(port))
  return {
    state: missing.length ? 'ENVIRONMENT_BLOCKED' : required.length ? 'READY' : 'NOT_REQUIRED',
    missingPorts: missing,
    requiredPorts: required,
  }
}

export function currentRunFailure(completed, currentFailure = null) {
  if (currentFailure) return currentFailure
  return completed ? null : 'INCOMPLETE'
}

export function assessNavigation({ status, navigationError, pageErrors }) {
  if (navigationError) return { outcome: 'FAILED', reason: 'NAVIGATION_FAILED' }
  if (!Number.isInteger(status) || status < 200 || status >= 300) {
    return { outcome: 'FAILED', reason: 'PAGE_HTTP_FAILED' }
  }
  if (pageErrors) return { outcome: 'FAILED', reason: 'PAGE_SCRIPT_ERROR' }
  return { outcome: 'PASS', reason: null }
}

export function redactRoutePath(pathname) {
  return String(pathname || '')
    .split(/[?#]/, 1)[0]
    .replace(/(\/products\/)[^/]+/g, '$1:public')
    .replace(/(\/shops\/)[^/]+/g, '$1:public')
    .replace(/\/\d+(?=\/|$)/g, '/:id')
}
