<script setup lang="ts">
import { ref } from 'vue'
import { consumerCenter } from '../api/consumer-center'
import { errorMessage } from '../api/client'
import { displayTime } from '../lib/trade'
import PageState from '../components/PageState.vue'
import ConsumerPager from './ConsumerPager.vue'
import {
  sendConsumerIntent,
  useConsumerPagination,
  useConsumerProjection,
} from './useConsumerProjection'

const { page, changePage } = useConsumerPagination()
const account = useConsumerProjection(consumerCenter.points)
const { value, loading, error, load } = useConsumerProjection(
  (signal) => consumerCenter.pointsLedger(page.value, signal),
  () => page.value,
)
const busy = ref(false)
const notice = ref('')
const labels: Record<string, string> = {
  PURCHASE_REWARD: '购物奖励',
  REVIEW_REWARD: '评价奖励',
  SIGN_IN: '签到',
  DEDUCTION: '购物抵扣',
  REFUND_RETURN: '退款返还',
  REWARD_REVERSAL: '奖励撤销',
  EXPIRY: '到期扣除',
  EXCHANGE: '积分兑换',
  ADJUSTMENT: '积分调整',
}
async function signIn() {
  if (busy.value || account.value.value?.signedToday) return
  busy.value = true
  notice.value = ''
  try {
    const date = new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Shanghai' }).format(new Date())
    await sendConsumerIntent(`sign-in.${date}`, {}, (_body, key) => consumerCenter.signIn(key))
    await Promise.all([account.load(), load()])
    notice.value = '签到已完成。'
  } catch (reason) {
    notice.value = errorMessage(reason)
  } finally {
    busy.value = false
  }
}
</script>
<template>
  <div class="cx-account-section cx-account-points">
    <section class="trade-section">
      <p v-if="account.loading.value" role="status">正在加载积分账户…</p>
      <p v-else-if="account.error.value" role="alert" class="field-error">
        {{ account.error.value }}
        <button type="button" class="text-button" @click="account.load">重试</button>
      </p>
      <template v-else-if="account.value.value">
        <h2>
          可用积分 <strong class="price">{{ account.value.value.availablePoints }}</strong>
        </h2>
        <p>
          已预留 {{ account.value.value.reservedPoints }} · 连续签到
          {{ account.value.value.consecutiveDays }} 天
        </p>
        <p v-if="account.value.value.expiringPoints">
          即将到期 {{ account.value.value.expiringPoints }} 积分 ·
          {{ displayTime(account.value.value.nextExpiryAt) }}
        </p>
        <button
          class="button primary"
          type="button"
          :disabled="busy || account.value.value.signedToday"
          @click="signIn"
        >
          {{ account.value.value.signedToday ? '今日已签到' : '签到' }}
        </button>
        <RouterLink class="button" to="/account/exchanges">积分兑换</RouterLink>
      </template>
      <p v-if="notice" role="status">{{ notice }}</p>
    </section>
    <h2>积分明细</h2>
    <p v-if="loading" role="status">正在加载明细…</p>
    <PageState v-else-if="error" title="积分明细加载失败" :message="error" error @retry="load" />
    <PageState v-else-if="!value?.list.length" title="还没有积分明细" />
    <div v-else>
      <article v-for="entry in value.list" :key="entry.entryId" class="trade-section">
        <strong
          >{{ labels[entry.type] || entry.type }} {{ entry.delta > 0 ? '+' : ''
          }}{{ entry.delta }}</strong
        >
        <p>{{ entry.remark }}</p>
        <p class="muted">{{ displayTime(entry.createdAt) }} · 余额 {{ entry.balanceAfter }}</p>
      </article>
    </div>
    <ConsumerPager v-if="value" :page="page" :pages="value.pages" @change="changePage" />
  </div>
</template>
