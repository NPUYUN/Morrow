import assert from 'node:assert/strict'
import { readFileSync, existsSync, readdirSync } from 'node:fs'
import { dirname, resolve, relative, isAbsolute } from 'node:path'
import { fileURLToPath } from 'node:url'

const root = fileURLToPath(new URL('../', import.meta.url))
const json = (file) => JSON.parse(readFileSync(file, 'utf8'))
const config = json(resolve(root, 'project.config.example.json'))
assert.equal(config.compileType, 'miniprogram')
assert.equal(config.miniprogramRoot, 'miniprogram/')
assert.equal(config.appid, 'touristappid')
assert(config.setting.useCompilerPlugins.includes('typescript'))
assert(config.setting.useCompilerPlugins.includes('sass'))
assert.equal(json(resolve(root, 'package.json')).private, true)
const source = resolve(root, config.miniprogramRoot)
function inside(path) {
  const result = relative(source, path)
  assert(!result.startsWith('..') && !isAbsolute(result), 'Source path escapes miniprogram root')
  return path
}
function entry(base) {
  for (const ext of ['.ts', '.json', '.wxml', '.scss'])
    assert(existsSync(inside(base + ext)), `Missing mini-program source: ${relative(root, base + ext)}`)
}
const app = json(resolve(source, 'app.json'))
assert(Array.isArray(app.pages) && app.pages.length > 0)
assert.equal(new Set(app.pages).size, app.pages.length)
for (const page of app.pages) entry(inside(resolve(source, page)))
let jsonFiles = 0, componentReferences = 0
function visit(folder) {
  for (const item of readdirSync(folder, { withFileTypes: true })) {
    const path = resolve(folder, item.name)
    if (item.isDirectory()) visit(path)
    else if (item.name.endsWith('.json')) {
      const value = json(path)
      jsonFiles++
      for (const target of Object.values(value.usingComponents || {})) {
        assert.equal(typeof target, 'string')
        const component = inside(target.startsWith('/') ? resolve(source, '.' + target) : resolve(dirname(path), target))
        entry(component)
        assert.equal(json(component + '.json').component, true)
        componentReferences++
      }
    }
  }
}
visit(source)
assert(existsSync(resolve(source, 'app.ts')))
assert(existsSync(resolve(source, 'app.scss')))
assert(existsSync(inside(resolve(source, app.sitemapLocation))))
console.log(`Mini-program project: ${app.pages.length} pages, ${jsonFiles} JSON files, ${componentReferences} component references; source and shared configuration passed.`)
