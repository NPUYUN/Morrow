import { readFileSync, readdirSync, statSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { join } from 'node:path'

const root = fileURLToPath(new URL('../', import.meta.url))
const dist = join(root, 'dist')
const source = join(root, 'src')
const banned = [/prototypeMode/i, /simulate-payment/i, /portalApi/i, /演示支付成功/, /morrow:prototype/i]

function filesUnder(directory) {
  return readdirSync(directory).flatMap(name => {
    const path = join(directory, name)
    return statSync(path).isDirectory() ? filesUnder(path) : [path]
  })
}

for (const directory of [dist, source]) {
  for (const file of filesUnder(directory)) {
    if (!/\.(js|mjs|ts|vue|html)$/.test(file)) continue
    const content = readFileSync(file, 'utf8')
    const match = banned.find(pattern => pattern.test(content))
    if (match) throw new Error(`Normal-mode isolation failed (${match}): ${file}`)
  }
}

const viteConfig = readFileSync(join(root, 'vite.config.ts'), 'utf8')
if (!viteConfig.includes("env.MORROW_API_TARGET || 'http://127.0.0.1:8000'")
  || !viteConfig.includes("path.replace(/^\\/api/, '')")) {
  throw new Error('Normal-mode Vite proxy must target the local gateway and strip only /api.')
}
console.log('Normal-mode build is isolated from prototype adapters and uses the local /api gateway proxy.')
