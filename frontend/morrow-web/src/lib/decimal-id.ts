// Equal-length ASCII decimal strings sort numerically. Never round a Leaf ID
// through Number or require BigInt syntax on older mobile engines.
const longMax = '9223372036854775807'

export function validDecimalId(value: unknown): value is string {
  return (
    typeof value === 'string' &&
    /^[1-9][0-9]{0,18}$/.test(value) &&
    (value.length < longMax.length || value <= longMax)
  )
}
