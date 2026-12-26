<script setup lang="ts">
import { Ticket as PageIcon } from '../consumer/icons'
import { ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { consumerCenter, type Coupon } from '../api/consumer-center'
import { useCouponRecovery } from '../consumer/useCouponRecovery'
import { ApiError, errorMessage } from '../api/client'
import { money } from '../lib/money'
import { displayTime } from '../lib/trade'
import { useSession } from '../stores/session'
import PageState from '../components/PageState.vue'
import ConsumerPager from './ConsumerPager.vue'
import {
  sendConsumerIntent,
  useConsumerPagination,
  useConsumerProjection,
} from './useConsumerProjection'

const props = defineProps<{ owned?: boolean }>()
const session = useSession()
const route = useRoute()
const router = useRouter()
const status = ref('')
function selectStatus(value: string | undefined) {
  status.value = value || ''
  void changePage(1)
}
const key = ref('')
const action = ref('')
const { page, changePage } = useConsumerPagination()
const { value, loading, error, load } = useConsumerProjection(
  (signal) =>
    props.owned
      ? consumerCenter.myCoupons(page.value, status.value, signal)
      : consumerCenter.coupons(page.value, signal),
  () => `${page.value}:${status.value}`,
)
const couponRecovery = useCouponRecovery(
  () => value.value?.list.map((coupon) => coupon.couponId) || [],
)
const statuses: Record<string, string> = {
  AVAILABLE: '可使用',
  RESERVED: '已锁定',
  USED: '已使用',
  EXPIRED: '已过期',
  SCHEDULED: '待开始',
  ACTIVE: '可领取',
  ENDED: '已结束',
  DISABLED: '已停用',
}
async function claim(coupon: Coupon) {
  if (
    key.value ||
    (!couponRecovery.pending.value[coupon.couponId] &&
      (coupon.status !== 'ACTIVE' || coupon.remainingQuantity < 1))
  )
    return
  if (!session.loggedIn) {
    await router.push({ name: 'login', query: { redirect: route.fullPath } })
    return
  }
  key.value = coupon.couponId
  action.value = ''
  const owner = session.sessionId
  try {
    const result = await sendConsumerIntent(
      `coupon-claim.${coupon.couponId}`,
      { id: coupon.couponId },
      async (data, intent) => {
        const result = await consumerCenter.claim(data.id, intent)
        if (!result?.couponInstanceId || result.couponId !== data.id)
          throw new ApiError('领取结果待确认，请恢复原请求。', 'INVALID_RESPONSE', 502)
        return result
      },
    )
    if (session.sessionId !== owner) return
    if (!result?.couponInstanceId || result.couponId !== coupon.couponId)
      throw new Error('领取结果待确认，请查看我的优惠券。')
    action.value = '已领取。'
    await load()
  } catch (reason) {
    if (session.sessionId === owner) {
      action.value = errorMessage(reason)
      await couponRecovery.refresh()
    }
  } finally {
    key.value = ''
  }
}
</script>
<template>
  <div class="cx-account-section cx-account-coupons">
    <header v-if="!owned" class="coupon-heading">
      <h1><PageIcon />领券中心</h1>
      <RouterLink class="button" to="/account/coupons">我的优惠券</RouterLink>
    </header>
    <nav v-else class="order-tabs" aria-label="券状态">
      <button
        v-for="[value, label] in [
          ['', '全部'],
          ['AVAILABLE', '可使用'],
          ['RESERVED', '已锁定'],
          ['USED', '已使用'],
          ['EXPIRED', '已过期'],
        ]"
        :key="value"
        type="button"
        :aria-pressed="status === value"
        :class="{ selected: status === value }"
        @click="selectStatus(value)"
      >
        {{ label }}
      </button>
    </nav>
    <p v-if="action" role="status">{{ action }}</p>
    <p v-if="loading" role="status">正在加载优惠券…</p>
    <PageState v-else-if="error" title="优惠券加载失败" :message="error" error @retry="load" />
    <PageState
      v-else-if="!value?.list.length"
      :title="owned ? '这里还没有优惠券' : '暂无可领取的优惠券'"
    >
      <RouterLink v-if="owned" class="button" to="/coupons">去领券</RouterLink>
    </PageState>
    <div v-else class="consumer-coupons">
      <article
        v-for="coupon in value.list"
        :key="coupon.couponInstanceId || coupon.couponId"
        class="coupon-ticket"
        :data-scope="coupon.scope"
        :class="{
          inactive: owned
            ? coupon.instanceStatus !== 'AVAILABLE'
            : coupon.status !== 'ACTIVE' || coupon.remainingQuantity < 1,
        }"
      >
        <div class="coupon-ticket-amount">
          <strong class="price">{{ money(coupon.discountFee) }}</strong><span>{{
            coupon.thresholdFee === 0 ? '无门槛' : `满${money(coupon.thresholdFee)}可用`
          }}</span>
        </div>
        <div class="coupon-ticket-body">
          <h2>{{ coupon.name }}</h2>
          <p class="muted">
            {{ coupon.scope === 'SHOP' ? '店铺券' : '平台券' }} ·
            {{ displayTime(coupon.expiresAt) }}到期
          </p>
          <p v-if="owned">
            {{ statuses[coupon.instanceStatus || coupon.status] || coupon.instanceStatus }}
            <span v-if="coupon.unavailableReason">{{ coupon.unavailableReason }}</span>
          </p>
          <button
            v-else-if="
              couponRecovery.pending.value[coupon.couponId] ||
              (coupon.status === 'ACTIVE' && coupon.remainingQuantity > 0)
            "
            class="button primary"
            type="button"
            :disabled="Boolean(key)"
            @click="claim(coupon)"
          >
            {{
              key === coupon.couponId
                ? '正在领取…'
                : couponRecovery.pending.value[coupon.couponId]
                  ? '恢复领取结果'
                  : '领取'
            }}
          </button>
          <span v-else>{{ coupon.status === 'ACTIVE' ? '已领完' : statuses[coupon.status] }}</span>
        </div>
      </article>
    </div>
    <ConsumerPager v-if="value" :page="page" :pages="value.pages" @change="changePage" />
  </div>
</template>
<style scoped>
.consumer-coupons {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 340px), 1fr));
  gap: 16px;
}
.consumer-coupons article {
  margin: 0;
}
.consumer-coupons h2 {
  font-size: 18px;
}
</style>
