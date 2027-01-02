import { afterEach, describe, expect, it, vi } from 'vitest'
import { validDecimalId } from './decimal-id'
import { mediaUrl } from './media'

afterEach(() => {
  vi.unstubAllGlobals()
  vi.unstubAllEnvs()
})

describe('consumer H5 compatibility', () => {
  it('validates long opaque IDs without rounding or requiring native BigInt', () => {
    for (const id of ['1', '9007199254740993', '9223372036854775807'])
      expect(validDecimalId(id)).toBe(true)
    for (const id of [
      0,
      1,
      null,
      '0',
      '01',
      ' 1',
      '1e3',
      '1.5',
      '-1',
      '9223372036854775808',
      '10000000000000000000',
    ])
      expect(validDecimalId(id)).toBe(false)
  })

  it('maps approved loopback objects only in a standalone consumer build', () => {
    vi.stubEnv('VITE_MEDIA_BASE_URL', '')
    const path = '/mall4cloud/morrow-demo/1234567890abcdef12345678.jpg'
    const ready = '/mall4cloud/morrow/ready/1/2/3/01234567-89ab-cdef-0123-456789abcdef'
    const demoSource = 'http://127.0.0.1:19000' + path
    const readySource = 'http://localhost:9000' + ready
    const standaloneConsumer = __MORROW_SITE__ === 'consumer'
    for (const origin of [
      'http://localhost:5173',
      'http://127.0.0.1:5232',
      'http://localhost:5286',
      'https://phone.example.test:4443',
      'https://app.morrow.local',
    ]) {
      vi.stubGlobal('window', { location: new URL(origin + '/') })
      const useSameOrigin = standaloneConsumer && new URL(origin).hostname !== 'app.morrow.local'
      expect(mediaUrl(demoSource)).toBe(useSameOrigin ? path : demoSource)
      expect(mediaUrl(readySource)).toBe(useSameOrigin ? ready : readySource)
    }
    for (const url of [
      demoSource + '?signature=test',
      'http://127.0.0.1:19000/private/avatar',
      demoSource + '/../private',
      'https://cdn.example.test' + path,
    ])
      expect(mediaUrl(url)).toBe(url)
    vi.stubEnv('VITE_MEDIA_BASE_URL', 'https://assets.example.test/')
    vi.stubGlobal('window', { location: new URL('http://localhost:5286/') })
    expect(mediaUrl(demoSource)).toBe(standaloneConsumer ? path : demoSource)
    expect(mediaUrl('javascript:invalid')).toBe('')
  })
})
