import JSONbig from 'json-bigint'
// Leaf IDs may exceed JavaScript's safe integer range; preserve them as strings.
const codec = JSONbig({
  storeAsString: true,
  strict: true,
  protoAction: 'error',
  constructorAction: 'error',
})
export function parseResponse(value: string): unknown {
  return value ? codec.parse(value) : null
}
