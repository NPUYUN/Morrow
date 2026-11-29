<script setup lang="ts">
import { useRoute } from 'vue-router'
const route = useRoute()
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
  location.href = '/prototype'
}
</script>
<template>
  <div class="prototype-toolbar">
    <span class="prototype-badge">原型预览</span>
    <nav>
      <RouterLink to="/">消费者</RouterLink><RouterLink to="/merchant">商家</RouterLink
      ><RouterLink to="/platform">平台</RouterLink><RouterLink to="/prototype">页面目录</RouterLink>
    </nav>
    <label
      ><span class="sr-only">预览数据状态</span
      ><select :value="route.query.previewState || ''" @change="scenario">
        <option value="">正常数据</option>
        <option value="empty">空数据</option>
        <option value="error">请求失败</option>
      </select></label
    ><button @click="reset">重置数据</button
    ><span class="prototype-data-note">数据仅用于界面检查</span>
  </div>
</template>
