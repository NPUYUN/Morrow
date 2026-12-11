<script setup lang="ts">
import { consumerCenter } from '../api/consumer-center'
import { money } from '../lib/money'
import { displayTime } from '../lib/trade'
import PageState from '../components/PageState.vue'
import ConsumerPager from './ConsumerPager.vue'
import { useConsumerPagination, useConsumerProjection } from './useConsumerProjection'
const balance = useConsumerProjection(consumerCenter.balance)
const { page, changePage } = useConsumerPagination()
const { value, loading, error, load } = useConsumerProjection(
  (signal) => consumerCenter.balanceLedger(page.value, signal),
  () => page.value,
)
const types: Record<string, string> = { PAYMENT: '支付', REFUND: '退款', TEST_CREDIT: '测试入账' }
</script>
<template>
  <div class="cx-account-section cx-account-balance">
    <section class="trade-section">
      <p v-if="balance.loading.value" role="status">正在加载余额…</p>
      <p v-else-if="balance.error.value" class="field-error" role="alert">
        {{ balance.error.value }} <button class="text-button" @click="balance.load">重试</button>
      </p>
      <template v-else-if="balance.value.value">
        <h2>
          账户余额 <strong class="price">{{ money(balance.value.value.balanceFee) }}</strong>
        </h2>
        <p>已预留 {{ money(balance.value.value.reservedFee) }}</p>
      </template>
    </section>
    <h2>余额明细</h2>
    <p v-if="loading" role="status">正在加载明细…</p>
    <PageState v-else-if="error" title="余额明细加载失败" :message="error" error @retry="load" />
    <PageState v-else-if="!value?.list.length" title="还没有余额明细" />
    <article v-for="entry in value?.list" :key="entry.entryId" class="trade-section">
      <strong>{{ types[entry.type] || entry.type }} {{ money(entry.deltaFee) }}</strong>
      <p>{{ displayTime(entry.createdAt) }} · 余额 {{ money(entry.balanceAfterFee) }}</p>
    </article>
    <ConsumerPager v-if="value" :page="page" :pages="value.pages" @change="changePage" />
  </div>
</template>
