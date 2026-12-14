import { readFileSync, readdirSync, statSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { join } from 'node:path'

const root = fileURLToPath(new URL('../', import.meta.url))
const dist = join(root, 'dist')
const banned = [
  /MORROW_PROTOTYPE_DATA_ONLY/i,
  /morrow\.prototype\.state/i,
  /prototype-session/i,
  /simulate-payment/i,
  /mall4cloud_user\/a\/member\//i,
  /预览工具|页面目录/,
]

function filesUnder(directory) {
  return readdirSync(directory).flatMap((name) => {
    const path = join(directory, name)
    return statSync(path).isDirectory() ? filesUnder(path) : [path]
  })
}

for (const file of filesUnder(dist)) {
  if (
    /\.(png|jpe?g|webp)$/.test(file) &&
    /[\\/](headphones|watch|sneakers|camera|perfume|coffee)-/.test(file)
  ) {
    throw new Error(`Prototype photo leaked into normal build: ${file}`)
  }
  if (!/\.(js|mjs|css|html)$/.test(file)) continue
  const content = readFileSync(file, 'utf8')
  const match = banned.find((pattern) => pattern.test(content))
  if (match) throw new Error(`Normal-mode isolation failed (${match}): ${file}`)
}

const viteConfig = readFileSync(join(root, 'vite.config.ts'), 'utf8')
if (
  !viteConfig.includes("env.MORROW_API_TARGET || 'http://127.0.0.1:8000'") ||
  !viteConfig.includes("path.replace(/^\\/api/, '')")
) {
  throw new Error('Normal-mode Vite proxy must target the local gateway and strip only /api.')
}
console.log(
  'Normal-mode bundle excludes prototype data, adapters and aggregate endpoints, and uses the local /api gateway proxy.',
)
