import { createApp } from 'vue'
import { createPinia } from 'pinia'
import App from './App.vue'
import { router } from './router'
import 'element-plus/theme-chalk/base.css'
import './styles.scss'
import './portal/portal.scss'
import { prototypeMode } from './lib/mode'
import { http } from './api/client'

async function mount() {
  if (prototypeMode) {
    const { prototypeAdapter } = await import('@prototype/adapter')
    http.defaults.adapter = prototypeAdapter
    if (!sessionStorage.getItem('morrow.accessToken'))
      sessionStorage.setItem('morrow.accessToken', 'prototype-session')
  }
  createApp(App).use(createPinia()).use(router).mount('#app')
}
mount()
