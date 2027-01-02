<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch, nextTick } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Search } from '../consumer/icons'
import { shopApi } from '../api/shop'
import { prototypeMode } from '../lib/mode'
const route = useRoute(),
  router = useRouter()
const keyword = ref(''),
  open = ref(false),
  active = ref(-1),
  root = ref<HTMLElement>()
const searchingShops = ref(false)
const history = ref<string[]>([]),
  hot = ref<string[]>([])
const storageKey = 'morrow.search.history'
try {
  const stored = JSON.parse(localStorage.getItem(storageKey) || '[]')
  if (Array.isArray(stored))
    history.value = stored.filter((v) => typeof v === 'string' && v.length <= 100).slice(0, 8)
} catch {}
const suggestions = computed(() =>
  [...new Set([...history.value, ...hot.value])]
    .filter((value) => !keyword.value || value.includes(keyword.value.trim()))
    .slice(0, 8),
)
watch(
  () => route.fullPath,
  () => {
    searchingShops.value = !prototypeMode && route.query.kind === 'shops'
    keyword.value = String(route.query.keyword || '')
    open.value = false
    active.value = -1
  },
  { immediate: true },
)
watch(keyword, () => {
  active.value = -1
})
function clearHistory() {
  history.value = []
  remember()
}
function remember() {
  try {
    localStorage.setItem(storageKey, JSON.stringify(history.value))
  } catch {}
}
function search(value = keyword.value) {
  const term = value.trim().slice(0, 100)
  if (term) {
    history.value = [term, ...history.value.filter((v) => v !== term)].slice(0, 8)
    remember()
  }
  open.value = false
  root.value?.querySelector('input')?.blur()
  active.value = -1
  router.push({
    name: 'search',
    query: { keyword: term || undefined, kind: searchingShops.value ? 'shops' : undefined },
  })
}
async function keydown(event: KeyboardEvent) {
  if (event.key === 'Escape') {
    if (open.value) event.preventDefault()
    open.value = false
    active.value = -1
  }
  if (['ArrowDown', 'ArrowUp'].includes(event.key) && suggestions.value.length) {
    event.preventDefault()
    open.value = true
    active.value =
      active.value < 0
        ? event.key === 'ArrowDown'
          ? 0
          : suggestions.value.length - 1
        : (active.value + (event.key === 'ArrowDown' ? 1 : -1) + suggestions.value.length) %
          suggestions.value.length
  }
  if (['ArrowDown', 'ArrowUp'].includes(event.key)) {
    await nextTick()
    root.value?.querySelector('[aria-selected="true"]')?.scrollIntoView({ block: 'nearest' })
  }
  if (event.key === 'Enter' && !event.isComposing && open.value && active.value >= 0) {
    event.preventDefault()
    search(suggestions.value[active.value])
  }
}
function outside(event: Event) {
  if (!root.value?.contains(event.target as Node)) open.value = false
}
function focusout(event: FocusEvent) {
  // iOS does not focus buttons on tap. Let the suggestion receive its click
  // before closing the list for a blur with no related target.
  if (event.relatedTarget && !root.value?.contains(event.relatedTarget as Node)) open.value = false
}
function measureSpace() {
  if (!root.value || !open.value) return
  const viewport = window.visualViewport
  const bottom = viewport ? viewport.height + viewport.offsetTop : window.innerHeight
  const available = bottom - root.value.getBoundingClientRect().bottom - 18
  root.value.style.setProperty('--search-space', Math.max(68, Math.min(400, available)) + 'px')
}
let hotLoaded = false
function activate() {
  open.value = true
  measureSpace()
  if (hotLoaded) return
  hotLoaded = true
  shopApi
    .hotSearch()
    .then((values) => {
      hot.value = values.map((v) => v.content).filter(Boolean)
    })
    .catch(() => {
      hotLoaded = false
    })
}
onMounted(() => {
  document.addEventListener('pointerdown', outside)
  document.addEventListener('touchstart', outside, { passive: true })
  window.visualViewport?.addEventListener('resize', measureSpace)
  if (!prototypeMode)
    shopApi
      .hotSearch()
      .then((rows) => {
        hot.value = rows.map((r) => r.content)
        hotLoaded = true
      })
      .catch(() => {})
})
onUnmounted(() => {
  document.removeEventListener('pointerdown', outside)
  document.removeEventListener('touchstart', outside)
  window.visualViewport?.removeEventListener('resize', measureSpace)
})
</script>
<template>
  <div ref="root" class="search-container" @focusout="focusout">
    <form class="search-form" role="search" @submit.prevent="search()">
      <select v-if="!prototypeMode" v-model="searchingShops" aria-label="搜索类型">
        <option :value="false">商品</option>
        <option :value="true">店铺</option>
      </select>
      <label class="sr-only" for="site-search">{{
        searchingShops ? '搜索店铺' : '搜索商品'
      }}</label>
      <input
        id="site-search"
        v-model="keyword"
        type="search"
        enterkeyhint="search"
        role="combobox"
        autocomplete="off"
        aria-autocomplete="list"
        aria-controls="search-suggestions"
        :aria-expanded="open && suggestions.length > 0"
        :aria-activedescendant="open && active >= 0 ? `search-option-${active}` : undefined"
        :placeholder="searchingShops ? '搜索店铺' : '搜索商品'"
        maxlength="100"
        @focus="activate"
        @input="open = true"
        @keydown="keydown"
      />
      <button aria-label="搜索" type="submit">
        <Search aria-hidden="true" /><span>搜索</span>
      </button>
    </form>
    <nav v-if="route.path === '/' && hot.length" class="xd-hot" aria-label="推荐搜索">
      <button type="button" v-for="t in hot.slice(0, 8)" :key="t" @click="search(t)">
        {{ t }}
      </button>
    </nav>
    <div v-if="open && suggestions.length" class="search-suggestions">
      <div class="search-suggestions-heading">
        <span>{{ keyword ? '相关搜索' : history.length ? '最近搜索' : '热门搜索' }}</span><button
          v-if="history.length"
          type="button"
          @click="clearHistory"
        >
          清空记录
        </button>
      </div>
      <ul id="search-suggestions" role="listbox" aria-label="搜索建议">
        <li
          v-for="(value, index) in suggestions"
          :id="`search-option-${index}`"
          :key="value"
          role="option"
          :aria-selected="active === index"
          @pointermove="active = index"
        >
          <button type="button" tabindex="-1" @click="search(value)">{{ value }}</button>
        </li>
      </ul>
    </div>
  </div>
</template>
