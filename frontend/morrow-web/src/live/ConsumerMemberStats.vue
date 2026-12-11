<script setup lang="ts">
import { consumerCenter } from '../api/consumer-center'
import { useConsumerProjection } from './useConsumerProjection'
import { money } from '../lib/money'
const { value, loading, error, load } = useConsumerProjection(async (signal) => {
  const summary = await consumerCenter.summary(signal)
  const counts = [
    summary.availableCouponCount,
    summary.balanceFee,
    summary.favoriteCount,
    summary.unreadMessages,
    summary.points?.availablePoints,
    ...Object.values(summary.orderCounts || {}),
  ]
  if (
    !summary.profile ||
    !summary.orderCounts ||
    counts.some((value) => !Number.isSafeInteger(value) || value < 0)
  )
    throw new Error('会员汇总暂不可确认，请重新读取。')
  return {
    points: summary.points.availablePoints,
    coupons: summary.availableCouponCount,
    favorites: summary.favoriteCount,
    messages: summary.unreadMessages,
    balance: summary.balanceFee,
    level: summary.profile.memberLevel,
    orderCounts: summary.orderCounts,
  }
})
</script>
<template>
  <div class="cx-account-section cx-account-stats">
    <p v-if="error" role="alert">
      {{ error }} <button class="text-button" @click="load">重试</button>
    </p>
    <p v-if="value?.level">
      {{ value.level }} ·
      <RouterLink to="/account/balance">余额 {{ money(value.balance) }}</RouterLink>
    </p>
    <nav class="member-stats" aria-label="我的账户统计">
      <RouterLink class="member-stat" to="/account/points"
        ><strong>{{ loading ? '…' : (value?.points ?? '—') }}</strong
        ><span>可用积分</span></RouterLink
      ><RouterLink class="member-stat" to="/account/coupons"
        ><strong>{{ loading ? '…' : (value?.coupons ?? '—') }}</strong
        ><span>可用优惠券</span></RouterLink
      ><RouterLink class="member-stat" to="/account/favorites"
        ><strong>{{ loading ? '…' : (value?.favorites ?? '—') }}</strong
        ><span>收藏商品</span></RouterLink
      >
      <RouterLink class="member-stat" to="/account/messages"
        ><strong>{{ loading ? '…' : (value?.messages ?? '—') }}</strong
        ><span>未读消息</span></RouterLink
      >
    </nav>
    <nav v-if="value" class="member-stats" aria-label="订单状态">
      <RouterLink to="/orders?status=1">待付款 {{ value.orderCounts.pendingPayment }}</RouterLink
      ><RouterLink to="/orders?status=2">待发货 {{ value.orderCounts.pendingShipment }}</RouterLink
      ><RouterLink to="/orders?status=3">待收货 {{ value.orderCounts.pendingReceipt }}</RouterLink
      ><RouterLink to="/orders?status=5">待评价 {{ value.orderCounts.pendingReview }}</RouterLink>
    </nav>
  </div>
</template>
