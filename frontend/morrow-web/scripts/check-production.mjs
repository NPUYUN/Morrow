import { readdir, readFile } from 'node:fs/promises'
const assets = await readdir(new URL('../dist/assets/', import.meta.url))
for (const name of assets) {
  if (/^(headphones|watch|sneakers|camera|perfume|coffee)-.*\.jpg$/.test(name)) {
    throw new Error('Prototype photo leaked into production: ' + name)
  }
  if (name.endsWith('.js')) {
    const source = await readFile(new URL('../dist/assets/' + name, import.meta.url), 'utf8')
    if (
      source.includes('MORROW_PROTOTYPE_DATA_ONLY') ||
      source.includes('morrow.prototype.state') ||
      source.includes('prototype-session')
    ) {
      throw new Error('Prototype data leaked into production: ' + name)
    }
  }
}
console.log('Production bundle excludes prototype adapter, fixtures and photos.')
