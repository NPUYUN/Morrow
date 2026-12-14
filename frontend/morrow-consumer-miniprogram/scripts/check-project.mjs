import assert from 'node:assert/strict'
import { readFileSync, existsSync, readdirSync } from 'node:fs'
import { dirname, resolve, relative, isAbsolute } from 'node:path'
import { fileURLToPath } from 'node:url'
import { createRequire } from 'node:module'
const require = createRequire(new URL('../../morrow-web/package.json', import.meta.url))
const ts = require('typescript')
const sass = require('sass')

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
    assert(
      existsSync(inside(base + ext)),
      `Missing mini-program source: ${relative(root, base + ext)}`,
    )
}
const app = json(resolve(source, 'app.json'))
assert(Array.isArray(app.pages) && app.pages.length > 0)
assert.equal(new Set(app.pages).size, app.pages.length)
for (const page of app.pages) entry(inside(resolve(source, page)))
let jsonFiles = 0,
  componentReferences = 0,
  templates = 0,
  styles = 0
function visit(folder) {
  for (const item of readdirSync(folder, { withFileTypes: true })) {
    const path = resolve(folder, item.name)
    if (item.isDirectory()) visit(path)
    else if (item.name.endsWith('.scss')) {
      sass.compile(path, { style: 'compressed', charset: false })
      styles++
    } else if (item.name.endsWith('.ts')) {
      const code = readFileSync(path, 'utf8')
      assert(
        !/\bwx\.(request|uploadFile|login|requestPayment)\s*\(/.test(code) ||
          relative(source, path).replaceAll('\\', '/') === 'services/transport.ts',
        `Network calls must use the guarded transport: ${relative(root, path)}`,
      )
      for (const match of code.matchAll(/['"](\/assets\/[^'"]+\.(?:jpg|png))['"]/g))
        assert(
          existsSync(inside(resolve(source, '.' + match[1]))),
          `Missing source asset ${match[1]}`,
        )
    } else if (item.name.endsWith('.wxml')) {
      const code = readFileSync(path, 'utf8')
      const scriptPath = path.slice(0, -5) + '.ts'
      const ast = ts.createSourceFile(
        scriptPath,
        readFileSync(scriptPath, 'utf8'),
        ts.ScriptTarget.Latest,
        true,
      )
      const methods = new Set()
      function methodsIn(node) {
        if (ts.isMethodDeclaration(node) && node.name)
          methods.add(node.name.getText(ast).replace(/['"]/g, ''))
        ts.forEachChild(node, methodsIn)
      }
      methodsIn(ast)
      for (const match of code.matchAll(
        /(?:bind|catch)(?::[\w-]+|[a-zA-Z]\w*)\s*=\s*['"]([^'"]+)['"]/g,
      )) {
        if (!match[1].includes('{{'))
          assert(
            methods.has(match[1]),
            `Missing event handler ${match[1]} in ${relative(root, path)}`,
          )
      }
      for (const match of code.matchAll(/src=['"](\/assets\/[^'"]+)['"]/g)) {
        if (!match[1].includes('{{'))
          assert(existsSync(inside(resolve(source, '.' + match[1]))), `Missing image ${match[1]}`)
      }
      for (const match of code.matchAll(/url=['"](\/pages\/[^?'"{]+)[^'"]*['"]/g))
        assert(app.pages.includes(match[1].slice(1)), `Unregistered navigation ${match[1]}`)
      templates++
    } else if (item.name.endsWith('.json')) {
      const value = json(path)
      jsonFiles++
      for (const target of Object.values(value.usingComponents || {})) {
        assert.equal(typeof target, 'string')
        const component = inside(
          target.startsWith('/') ? resolve(source, '.' + target) : resolve(dirname(path), target),
        )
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
assert(app.tabBar && app.tabBar.list.length >= 2)
for (const tab of app.tabBar.list) {
  assert(app.pages.includes(tab.pagePath))
  for (const key of ['iconPath', 'selectedIconPath'])
    assert(existsSync(inside(resolve(source, tab[key]))), `Missing tab icon ${tab[key]}`)
}
console.log(
  `Mini-program project: ${app.pages.length} pages, ${jsonFiles} JSON files, ${componentReferences} component references, ${templates} templates, ${styles} styles; source, navigation, event bindings and offline boundary passed.`,
)
