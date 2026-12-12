import { initializeNative, native } from './native'
import './native.css'
try {
  await initializeNative()
} catch {
  const alert = document.createElement('main')
  alert.setAttribute('role', 'alert')
  const text = document.createElement('p')
  text.textContent = '暂时无法读取登录状态，请重新打开。'
  const retry = document.createElement('button')
  retry.textContent = '重新加载'
  retry.onclick = () => window.location.reload()
  alert.append(text, retry)
  document.body.replaceChildren(alert)
  throw new Error('Native session initialization failed')
}
const { mountSite } = await import('@morrow/web/bootstrap')
const { default: App } = await import('@morrow/web/consumer')
const { router } = await import('../../morrow-web/src/router')
await mountSite(App)
window.addEventListener('morrow:native-back', () => {
  if (router.options.history.state.back && router.currentRoute.value.path !== '/') router.back()
  else void native.minimize()
})
window.addEventListener('morrow:native-resume', () => window.dispatchEvent(new Event('focus')))
export {}

window.addEventListener('morrow:vault-error', () => {
  if (document.getElementById('native-login-error')) return
  const alert = document.createElement('div')
  alert.id = 'native-login-error'
  alert.setAttribute('role', 'alert')
  alert.textContent = '登录保存失败，请重新登录。'
  document.body.prepend(alert)
})
