<script setup lang="ts">
import { ref, watch, nextTick, onMounted, onUnmounted } from 'vue'
import { useRoute } from 'vue-router'
import { siteRole, siteUrl, standaloneSite } from '../lib/site'
const route = useRoute()
const open = ref(false)
const toolbar = ref<HTMLElement>(),
  toggle = ref<HTMLButtonElement>()
watch(
  () => route.fullPath,
  () => {
    open.value = false
  },
)
function outside(event: PointerEvent) {
  if (open.value && event.target instanceof Node && !toolbar.value?.contains(event.target))
    open.value = false
}
function dismiss() {
  open.value = false
  nextTick(() => toggle.value?.focus())
}
onMounted(() => document.addEventListener('pointerdown', outside))
onUnmounted(() => document.removeEventListener('pointerdown', outside))
function scenario(event: Event) {
  const url = new URL(location.href)
  const value = (event.target as HTMLSelectElement).value
  value ? url.searchParams.set('previewState', value) : url.searchParams.delete('previewState')
  location.href = url.href
}
function reset() {
  if (!confirm('重置这次原型操作的数据？')) return
  for (const key of Object.keys(sessionStorage))
    if (key.startsWith('morrow.')) sessionStorage.removeItem(key)
  location.href = standaloneSite ? '/' : '/prototype'
}
</script>
<template>
  <div ref="toolbar" class="prototype-toolbar" @keydown.esc.stop="dismiss">
    <span class="prototype-badge">原型预览</span>
    <nav v-if="standaloneSite" aria-label="预览角色">
      <a
        v-for="[role, title] in [
          ['consumer', '消费者'],
          ['merchant', '商家'],
          ['platform', '平台'],
        ] as const"
        :key="role"
        :href="siteUrl(role)"
        :aria-current="siteRole === role ? 'page' : undefined"
        >{{ title }}</a
      >
      <RouterLink to="/prototype">页面目录</RouterLink>
    </nav>
    <nav v-else aria-label="预览角色">
      <RouterLink to="/">消费者</RouterLink><RouterLink to="/merchant">商家</RouterLink
      ><RouterLink to="/platform">平台</RouterLink><RouterLink to="/prototype">页面目录</RouterLink>
    </nav>
    <button
      class="prototype-toggle"
      ref="toggle"
      :aria-expanded="open"
      aria-controls="prototype-controls"
      @click="open = !open"
    >
      预览工具
    </button>
    <div v-if="open" id="prototype-controls" class="prototype-controls">
      <label
        ><span class="sr-only">预览数据状态</span
        ><select :value="route.query.previewState || ''" @change="scenario">
          <option value="">正常数据</option>
          <option value="empty">空数据</option>
          <option value="error">请求失败</option>
        </select></label
      ><button @click="reset">重置数据</button
      ><RouterLink to="/prototype" class="prototype-mobile-directory">页面目录</RouterLink>
    </div>
  </div>
</template>
