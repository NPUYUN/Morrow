<script setup lang="ts">
import { onUnmounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { useSession } from '../stores/session'
import { publicCommerceApi } from '../api/public-commerce'
import type { Address } from '../api/trade'
import { errorMessage } from '../api/client'
import PageState from '../components/PageState.vue'
const session = useSession(),
  route = useRoute()
const addresses = ref<Address[]>([]),
  loading = ref(true),
  error = ref('')
let controller: AbortController | undefined
async function load() {
  controller?.abort()
  const current = new AbortController()
  controller = current
  const owner = session.accessToken
  addresses.value = []
  error.value = ''
  loading.value = Boolean(owner)
  if (!owner) return
  try {
    const value = await publicCommerceApi.addresses(current.signal)
    if (!current.signal.aborted && owner === session.accessToken) addresses.value = value
  } catch (reason) {
    if (!current.signal.aborted && owner === session.accessToken) error.value = errorMessage(reason)
  } finally {
    if (!current.signal.aborted && owner === session.accessToken) loading.value = false
  }
}
watch(() => session.accessToken, load, { immediate: true })
onUnmounted(() => controller?.abort())
</script>
<template>
  <nav class="breadcrumb" aria-label="当前位置">
    <RouterLink to="/">首页</RouterLink><span>/</span><span>收货地址</span>
  </nav>
  <div class="surface-heading">
    <h1>收货地址</h1>
    <RouterLink v-if="route.query.from === 'checkout'" to="/checkout" class="button"
      >返回结算</RouterLink
    >
  </div>
  <p v-if="loading" role="status">正在加载地址…</p>
  <PageState v-else-if="error" title="地址暂时无法加载" :message="error" error @retry="load" />
  <template v-else>
    <article
      v-for="address in addresses"
      :key="address.addrId"
      class="trade-section public-address"
    >
      <header>
        <h2>{{ address.consignee }}</h2>
        <span v-if="address.isDefault" class="order-state">默认地址</span>
      </header>
      <p>{{ address.mobile }}</p>
      <p class="public-content">
        {{ address.province }} {{ address.city }} {{ address.area }} {{ address.addr }}
      </p>
    </article>
    <PageState v-if="!addresses.length" title="暂无收货地址" />
    <p class="muted">地址新增和修改暂未开放。</p>
  </template>
</template>
