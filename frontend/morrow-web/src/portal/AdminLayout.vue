<script setup lang="ts">
import { computed, ref, nextTick, onMounted, onUnmounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Goods, Menu, ArrowRight, Close } from '@element-plus/icons-vue'
import { siteResources } from '@site/resources'
import { adminRole, adminPath, siteUrl, standaloneSite } from '../lib/site'
import { prototypeMode } from '../lib/mode'
import PreviewDirectoryLink from '@prototype/directory-link'
import { useSession } from '../stores/session'
import { focusPage } from '../lib/focus'
const route = useRoute(),
  open = ref(false)
const router = useRouter(),
  session = useSession(),
  busy = ref(false),
  error = ref('')
const consumerUrl = siteUrl('consumer')
async function logout() {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try {
    await session.logout()
    await router.replace({ name: 'admin-login' })
  } catch (e) {
    await router.replace({ name: 'admin-login', query: { logout: 'local' } })
  } finally {
    busy.value = false
  }
}
const role = computed(() => adminRole(route))
const resources = computed(() => siteResources(role.value))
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
    menu.value?.querySelectorAll<HTMLElement>('a[href],button:not([disabled]),summary') || [],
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
let focusAfterNavigation = false
function followMenu() {
  focusAfterNavigation = true
  closeMenu(false)
}
const stopNavigation = router.afterEach(async () => {
  const moving =
    focusAfterNavigation || open.value || Boolean(menu.value?.contains(document.activeElement))
  focusAfterNavigation = false
  closeMenu(false)
  if (moving) {
    await nextTick()
    focusPage()
  }
})
onUnmounted(stopNavigation)
const groups = computed(() => [...new Set(resources.value.map((resource) => resource.group))])
</script>
<template>
  <div class="admin-shell" :class="{ 'merchant-shell': role === 'merchant' }">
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
      <RouterLink :to="adminPath(role)" class="admin-brand" @click="followMenu"
        ><Goods /><span
          >鑫动商城<small>{{ role === 'merchant' ? '商家工作台' : '平台管理' }}</small></span
        ></RouterLink
      >
      <nav>
        <RouterLink :to="adminPath(role)" class="admin-home" @click="followMenu">工作台</RouterLink>
        <template v-if="role === 'merchant'"
          ><details
            v-for="group in groups"
            :key="group"
            :open="
              ['商品', '交易', '权限'].includes(group) ||
              resources.some(
                (item) =>
                  item.group === group &&
                  (route.meta.resource || route.params.resource) === item.key,
              )
            "
          >
            <summary>{{ group }}<ArrowRight aria-hidden="true" /></summary>
            <RouterLink
              v-for="item in resources.filter((resource) => resource.group === group)"
              :key="item.key"
              :to="adminPath(role, item.key)"
              @click="followMenu"
              :class="{ active: (route.meta.resource || route.params.resource) === item.key }"
              >{{ item.title }}<ArrowRight
            /></RouterLink></details></template
        ><template v-else>
          <section v-for="group in groups" :key="group">
            <h2>{{ group }}</h2>
            <RouterLink
              v-for="item in resources.filter((resource) => resource.group === group)"
              :key="item.key"
              :to="adminPath(role, item.key)"
              @click="followMenu"
              :class="{ active: (route.meta.resource || route.params.resource) === item.key }"
              >{{ item.title }}<ArrowRight
            /></RouterLink></section
        ></template>
      </nav>
      <PreviewDirectoryLink />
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
          <span>{{
            role === 'merchant' ? (prototypeMode ? '鑫动数码生活馆' : '商家工作台') : '平台管理'
          }}</span><span class="admin-top-divider">/</span
          ><strong>{{
            resources.find((item) => item.key === (route.meta.resource || route.params.resource))
              ?.title ||
            route.meta.title ||
            '工作台'
          }}</strong>
        </div>
        <div v-if="standaloneSite" class="admin-session-actions">
          <a v-if="consumerUrl" :href="consumerUrl">查看商城</a>
          <button :disabled="busy" @click="logout">{{ busy ? '正在退出…' : '退出登录' }}</button>
        </div>
        <RouterLink v-else to="/">查看商城</RouterLink>
      </header>
      <main id="main" class="admin-main">
        <p v-if="error" class="field-error" role="alert">{{ error }}</p>
        <slot />
      </main>
    </div>
  </div>
</template>
