import { createApp, type Component } from 'vue'
import { createPinia } from 'pinia'
import { router } from './router'
import 'element-plus/theme-chalk/base.css'
import './styles.scss'
import './portal/portal.scss'
import { prototypeMode } from './lib/mode'
import { tokenKey } from './lib/site'
import { http } from './api/client'

export async function mountSite(App: Component) {
  if (prototypeMode) {
    const { prototypeAdapter } = await import('@prototype/adapter')
    http.defaults.adapter = prototypeAdapter
    if (!sessionStorage.getItem(tokenKey)) sessionStorage.setItem(tokenKey, 'prototype-session')
  }
  createApp(App).use(createPinia()).use(router).mount('#app')
}
