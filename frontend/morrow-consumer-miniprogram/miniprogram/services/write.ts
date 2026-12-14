import { accountEra, clearIntent, newKey, readIntent, sameAccount, saveIntent } from './session'
import { StoreError, unknownWrite } from './transport'

export async function writeOnce<T extends object, R>(
  scope: string,
  owner: string,
  input: T,
  send: (input: T, key: string) => Promise<R>,
): Promise<R> {
  const expected = accountEra()
  const previous = readIntent<T>(scope, owner)
  if (previous && JSON.stringify(previous.input) !== JSON.stringify(input))
    throw new Error('有待确认的上一次操作，请先查询或恢复原请求。')
  const intent = previous || { key: await newKey(), input }
  if (!sameAccount(expected)) throw new Error('账号已切换，请刷新当前页面。')
  if (!previous) saveIntent(scope, owner, intent)
  try {
    const result = await send(intent.input, intent.key)
    if (!sameAccount(expected)) throw new Error('账号已切换，请刷新当前页面。')
    clearIntent(scope, owner)
    return result
  } catch (error) {
    if (
      sameAccount(expected) &&
      !unknownWrite(error) &&
      !(
        error instanceof StoreError &&
        ['ACCOUNT_CHANGED', 'A00004', 'A00008', 'A00005'].includes(error.code)
      )
    )
      clearIntent(scope, owner)
    throw error
  }
}
