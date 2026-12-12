/** Regression drivers must never default to the retained daily environment. */
import { createContext as baseContext } from './complete-business-context.mjs'
import { readFile } from 'node:fs/promises'
export async function createContext(envFile) {
  if (!envFile) throw new Error('Set MORROW_ENV_FILE to an explicit isolated regression environment')
  const text = await readFile(envFile, 'utf8')
  const project = text.match(/^MORROW_COMPOSE_PROJECT=(.*)$/m)?.[1].trim().replace(/^["']|["']$/g, '')
  if (!/^morrow-regression-[a-z0-9-]+$/.test(project || ''))
    throw new Error('Regression writes require an isolated morrow-regression-* project')
  const context = await baseContext(envFile)
  if (!/^morrow-regression-[a-z0-9-]+$/.test(context.config.MORROW_COMPOSE_PROJECT || ''))
    throw new Error('Regression writes require an isolated morrow-regression-* project')
  return context
}
