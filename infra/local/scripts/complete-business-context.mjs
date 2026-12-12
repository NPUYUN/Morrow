import * as fs from 'node:fs/promises'
import path from 'node:path'
import crypto from 'node:crypto'
import { execFile as execute } from 'node:child_process'
import { promisify } from 'node:util'
import { fileURLToPath } from 'node:url'
const execFile = promisify(execute)
const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../../..')

/** Shared runner context. Credentials, tokens and OTPs are never printed. */
export async function createContext(envFile = path.join(root, 'infra/local/.runtime/complete-local/local.env')) {
  const filename = path.resolve(envFile)
  const runtimeBase = path.join(root, 'infra/local/.runtime') + path.sep
  if (!filename.startsWith(runtimeBase)) throw Error('Use a dedicated ignored local environment')
  const runtime = path.dirname(filename)
  const config = Object.fromEntries((await fs.readFile(filename, 'utf8')).split(/\r?\n/)
    .filter(line => line && !line.startsWith('#') && line.includes('='))
    .map(line => { const i = line.indexOf('='); return [line.slice(0, i).trim(), line.slice(i + 1).trim().replace(/^["']|["']$/g, '')] }))
  const project = config.MORROW_COMPOSE_PROJECT
  if (!/^morrow-[a-z0-9-]+$/.test(project || '')) throw Error('Dedicated project is required')
  const stateFile = path.join(runtime, 'complete-business-state.json')
  let state
  try { state = JSON.parse(await fs.readFile(stateFile, 'utf8')) }
  catch (error) { if (error.code !== 'ENOENT') throw error; state = { runId: crypto.randomUUID(), checks: [], intents: {}, credentials: { paymentPassword: 'Morrow_' + crypto.randomBytes(5).toString('hex'), merchantPassword: 'Shop_' + crypto.randomBytes(4).toString('hex') } } }
  const sessions = {}, pendingLogins = {}, temporaryRoles = {}
  let saveTail = Promise.resolve()
  function save() {
    const data = JSON.stringify(state, null, 2)
    saveTail = saveTail.then(async () => {
      await fs.writeFile(stateFile + '.tmp', data, { mode: 0o600 })
      await fs.rename(stateFile + '.tmp', stateFile)
    })
    return saveTail
  }
  const roles = {
    consumer: ['MORROW_DEMO_PHONE', 'MORROW_DEMO_PASSWORD', 0],
    second: ['MORROW_TEST_PHONE', 'MORROW_TEST_PASSWORD', 0],
    merchant: ['MORROW_SHOP_MANAGER_USERNAME', 'MORROW_SHOP_MANAGER_PASSWORD', 1],
    secondShop: ['MORROW_SECOND_SHOP_MANAGER_USERNAME', 'MORROW_SECOND_SHOP_MANAGER_PASSWORD', 1],
    platform: ['MORROW_PLATFORM_MANAGER_USERNAME', 'MORROW_PLATFORM_MANAGER_PASSWORD', 2],
    merchantReader: ['MORROW_DEMO_SHOP_USERNAME', 'MORROW_DEMO_SHOP_PASSWORD', 1],
    platformReader: ['MORROW_PLATFORM_USERNAME', 'MORROW_PLATFORM_PASSWORD', 2],
  }
  async function send(actor, method, route, data, key, base = 'http://127.0.0.1:8000') {
    if (!['http://127.0.0.1:8000', 'http://127.0.0.1:9101'].includes(base)) throw Error('Unsupported local endpoint')
    if (!route.startsWith('/') || route.startsWith('//')) throw Error('Invalid route')
    const response = await fetch(base + route, {
      method, headers: { ...(data === undefined ? {} : { 'Content-Type': 'application/json' }), ...(sessions[actor] ? { Authorization: sessions[actor] } : {}), ...(key ? { 'Idempotency-Key': key } : {}) },
      body: data === undefined ? undefined : JSON.stringify(data), signal: AbortSignal.timeout(25000),
    })
    const body = await response.json()
    state.checks.push({ actor, method, path: route, status: response.status, code: body.code, time: new Date().toISOString() })
    await save()
    return { status: response.status, body, headers: Object.fromEntries(response.headers) }
  }
  function need(result, label = 'Business request') {
    if (result.body.code !== '00000') throw Error(`${label}: HTTP ${result.status}, code ${result.body.code}`)
    return result.body.data
  }
  async function login(actor) {
    if (temporaryRoles[actor]) {
      const result = await send('', 'POST', '/mall4cloud_auth/ua/login', temporaryRoles[actor])
      sessions[actor] = need(result, actor + ' login').accessToken
      return
    }
    const role = roles[actor]
    if (!role) throw Error('Unknown actor')
    const result = await send('', 'POST', '/mall4cloud_auth/ua/login', { principal: config[role[0]], credentials: config[role[1]], sysType: role[2] })
    sessions[actor] = need(result, actor + ' login').accessToken
  }
  async function loginAs(actor, principal, credentials, sysType) {
    temporaryRoles[actor] = { principal, credentials, sysType }
    await login(actor)
  }
  async function request(actor, method, route, data, key) {
    if (actor && !sessions[actor]) {
      pendingLogins[actor] ??= login(actor).finally(() => { delete pendingLogins[actor] })
      await pendingLogins[actor]
    }
    let result = await send(actor, method, route, data, key)
    if (actor && result.status === 401) { delete sessions[actor]; await login(actor); result = await send(actor, method, route, data, key) }
    return result
  }
  function intent(scope, body) {
    state.intents ??= {}
    const previous = state.intents[scope]
    if (previous && JSON.stringify(previous.body) !== JSON.stringify(body)) throw Error('Pending original intent differs: ' + scope)
    return state.intents[scope] ??= { key: crypto.randomUUID(), body }
  }
  async function write(scope, actor, method, route, body) {
    const original = intent(scope, body)
    await save()
    const result = await request(actor, method, route, original.body, original.key)
    if (result.body.code === '00000') { original.result = result.body.data; original.completed = true; await save() }
    return result
  }
  async function redisGet(key) {
    if (!/^(morrow:auth:captcha:challenge:|RUNNING:CAPTCHA:)[A-Za-z0-9_-]{1,100}$/.test(key)) throw Error('Only the current local captcha fixture can be read')
    const found = await execFile('docker', ['ps', '--filter', `label=com.docker.compose.project=${project}`, '--filter', 'label=com.docker.compose.service=redis', '--format', '{{.ID}}'])
    const ids = found.stdout.trim().split(/\s+/)
    if (ids.length !== 1 || !ids[0]) throw Error('Expected one owned Redis container')
    const result = await execFile('docker', ['exec', ids[0], 'sh', '-c', 'REDISCLI_AUTH="$REDIS_PASSWORD" redis-cli --raw GET "$1"', 'sh', key])
    let value = JSON.parse(result.stdout.trim())
    for (let i = 0; i < 4; i++) {
      if (typeof value === 'string') value = JSON.parse(value)
      else if (Array.isArray(value) && value.length === 2) value = value[1]
      else break
    }
    return value
  }
  async function sms(actor, phone, scene) {
    if (!/^199000000[0-9]{2}$/.test(phone)) throw Error('Only the controlled local TEST number pool is allowed')
    // Privileged synthetic fixture, not evidence of a human solving the slider.
    const challenge = need(await request('', 'POST', '/mall4cloud_auth/ua/captcha/get', { captchaType: 'blockPuzzle', clientNonce: 'complete-' + crypto.randomUUID() }))
    const token = challenge.captchaToken
    const original = await redisGet('morrow:auth:captcha:challenge:' + token)
    const point = await redisGet('RUNNING:CAPTCHA:' + original.anjiToken)
    const iv = crypto.randomBytes(12), cipher = crypto.createCipheriv('aes-256-gcm', crypto.createHash('sha256').update(token).digest(), iv)
    cipher.setAAD(Buffer.from(token))
    const ciphertext = Buffer.concat([cipher.update(JSON.stringify({ x: Math.round(point.x), y: 5 })), cipher.final(), cipher.getAuthTag()])
    const proof = need(await request('', 'POST', '/mall4cloud_auth/ua/captcha/check', { captchaToken: token, encryptedPoint: Buffer.concat([iv, ciphertext]).toString('base64url') }))
    const result = await request(actor, 'POST', '/mall4cloud_auth/ua/sms', { phone, scene, captchaVerification: proof.captchaVerification })
    const value = need(result)
    if (result.headers['x-morrow-sms-mode'] !== 'TEST_SINK_NO_DELIVERY') throw Error('SMS is not the local TEST sink')
    let message
    const sinkPath = `/ua/local-test/sms/${encodeURIComponent(phone)}/${encodeURIComponent(value.requestId)}`
    if (config.MORROW_LINUX_APP_PROJECT) {
      if (!/^morrow-regression-linux-[a-z0-9-]+$/.test(config.MORROW_LINUX_APP_PROJECT)) throw Error('Invalid isolated Linux project')
      const found = await execFile('docker', ['ps', '--filter', 'label=com.docker.compose.project=' + config.MORROW_LINUX_APP_PROJECT, '--filter', 'label=com.docker.compose.service=auth', '--format', '{{.ID}}'])
      const id = found.stdout.trim()
      if (!/^[a-f0-9]{12,64}$/.test(id)) throw Error('Expected one owned isolated auth container')
      const result = await execFile('docker', ['exec', id, 'curl', '-fsS', 'http://127.0.0.1:9101' + sinkPath])
      message = JSON.parse(result.stdout)
    } else message = await (await fetch('http://127.0.0.1:9101' + sinkPath, { signal: AbortSignal.timeout(10000) })).json()
    if (message.mode !== 'TEST_SINK_NO_DELIVERY' || !/^\d{6}$/.test(message.code)) throw Error('Invalid local sink result')
    state.sms ??= {}; state.sms[actor] = { scene, phone, requestId: value.requestId, at: Date.now() }; await save()
    return { smsRequestId: value.requestId, smsCode: message.code }
  }
  async function upload(actor, scene, label) {
    state.uploads ??= {}
    const previous = state.uploads[label]
    if (previous?.fileId) return need(await request(actor, 'GET', '/mall4cloud_biz/a/files/' + previous.fileId))
    const bytes = await fs.readFile(path.join(runtime, 'synthetic-product.png'))
    const hash = crypto.createHash('sha256').update(bytes).digest('hex')
    const ticket = need(await request(actor, 'POST', '/mall4cloud_biz/a/files/upload-ticket', { scene, fileName: 'synthetic-local.png', contentType: 'image/png', size: bytes.length, sha256: hash }))
    const target = new URL(ticket.uploadUrl)
    if (!['localhost', '127.0.0.1'].includes(target.hostname) || target.port !== '9000' || ticket.method !== 'PUT') throw Error('Unexpected local storage grant')
    const key = crypto.randomUUID()
    state.uploads[label] = { fileId: ticket.fileId, key, sha256: hash }; await save()
    const put = await fetch(ticket.uploadUrl, { method: 'PUT', headers: ticket.headers, body: bytes, signal: AbortSignal.timeout(20000) })
    if (!put.ok) throw Error('Object upload failed: ' + put.status)
    return need(await request(actor, 'POST', '/mall4cloud_biz/a/files/' + ticket.fileId + '/complete', { sha256: hash }, key))
  }
  await save()
  return { root, runtime, config, state, save, request, need, intent, write, login, loginAs, sms, upload }
}
