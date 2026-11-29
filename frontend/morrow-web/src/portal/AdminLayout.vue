<script setup lang="ts">
import { computed, ref, nextTick, onMounted, onUnmounted } from 'vue'
import { useRoute } from 'vue-router'
import { Goods, Menu, ArrowRight, Close } from '@element-plus/icons-vue'
import { merchantResources, platformResources } from './schema'
const route = useRoute(),
  open = ref(false)
const role = computed(() => (route.path.startsWith('/platform') ? 'platform' : 'merchant'))
const resources = computed(() =>
  role.value === 'merchant' ? merchantResources : platformResources,
)
const toggle = ref<HTMLButtonElement>(),
  dismiss = ref<HTMLButtonElement>(),
  menu = ref<HTMLElement>()
function closeMenu(restore = true) {
  open.value = false
  const toolbar = document.querySelector<HTMLElement>('.prototype-toolbar')
  if (toolbar) toolbar.inert = false
  if (restore) nextTick(() => toggle.value?.focus())
}
async function toggleMenu() {
  if (open.value) {
    closeMenu()
    return
  }
  open.value = true
  const toolbar = document.querySelector<HTMLElement>('.prototype-toolbar')
  if (toolbar) toolbar.inert = true
  await nextTick()
  dismiss.value?.focus()
}
function trapFocus(event: KeyboardEvent) {
  if (!open.value || event.key !== 'Tab') return
  const items = Array.from(
    menu.value?.querySelectorAll<HTMLElement>('a[href],button:not([disabled])') || [],
  ).filter((item) => item.getClientRects().length)
  const first = items[0],
    last = items.at(-1)
  if (event.shiftKey && document.activeElement === first) {
    event.preventDefault()
    last?.focus()
  } else if (!event.shiftKey && document.activeElement === last) {
    event.preventDefault()
    first?.focus()
  }
}
function resize() {
  if (innerWidth > 760 && open.value) closeMenu(false)
}
function escape(event: KeyboardEvent) {
  if (event.key === 'Escape' && open.value) closeMenu()
}
onMounted(() => {
  window.addEventListener('keydown', escape)
  window.addEventListener('resize', resize)
})
onUnmounted(() => {
  window.removeEventListener('keydown', escape)
  window.removeEventListener('resize', resize)
  const toolbar = document.querySelector<HTMLElement>('.prototype-toolbar')
  if (toolbar) toolbar.inert = false
})
const groups = computed(() => [...new Set(resources.value.map((resource) => resource.group))])
</script>
<template>
  <div class="admin-shell">
    <button
      v-if="open"
      class="menu-backdrop"
      tabindex="-1"
      aria-hidden="true"
      @click="closeMenu()"
    />
    <aside
      ref="menu"
      :role="open ? 'dialog' : undefined"
      :aria-modal="open ? true : undefined"
      @keydown="trapFocus"
      id="management-navigation"
      aria-label="管理导航"
      class="admin-sidebar"
      :class="{ open }"
    >
      <button ref="dismiss" class="menu-dismiss" @click="closeMenu()">
        <Close aria-hidden="true" />关闭菜单
      </button>
      <RouterLink :to="`/${role}`" class="admin-brand"
        ><Goods /><span
          >鑫动商城<small>{{ role === 'merchant' ? '商家工作台' : '平台管理' }}</small></span
        ></RouterLink
      >
      <nav>
        <RouterLink :to="`/${role}`" class="admin-home" @click="closeMenu(false)"
          >工作台</RouterLink
        >
        <section v-for="group in groups" :key="group">
          <h2>{{ group }}</h2>
          <RouterLink
            v-for="item in resources.filter((resource) => resource.group === group)"
            :key="item.key"
            :to="`/${role}/${item.key}`"
            :class="{ active: route.params.resource === item.key }"
            @click="closeMenu(false)"
            >{{ item.title }}<ArrowRight
          /></RouterLink>
        </section>
      </nav>
      <RouterLink to="/prototype" class="admin-directory">页面目录</RouterLink>
    </aside>
    <div class="admin-body" :inert="open || undefined">
      <header class="admin-topbar">
        <button
          class="icon-button"
          ref="toggle"
          aria-label="展开管理菜单"
          aria-controls="management-navigation"
          :aria-expanded="open"
          @click="toggleMenu"
        >
          <Menu />
        </button>
        <div>
          <span>{{ role === 'merchant' ? '鑫动数码生活馆' : '平台管理' }}</span><span
            class="admin-top-divider"
            >/</span
          ><strong>{{
            resources.find((item) => item.key === route.params.resource)?.title ||
            route.meta.title ||
            '工作台'
          }}</strong>
        </div>
        <RouterLink to="/">查看商城</RouterLink>
      </header>
      <main id="main" class="admin-main"><slot /></main>
    </div>
  </div>
</template>
