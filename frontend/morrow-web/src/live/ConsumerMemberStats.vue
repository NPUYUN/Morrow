<script setup lang="ts">
import { Wallet, Box, Van, ChatDotSquare, RefreshLeft } from '../consumer/icons'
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
    <header class="member-orders-heading">
      <h2>我的订单</h2>
      <RouterLink to="/orders">全部订单 ›</RouterLink>
    </header>
    <nav v-if="value" class="order-shortcuts" aria-label="订单状态">
      <RouterLink to="/orders?status=1"
        ><Wallet />待付款<b v-if="value.orderCounts.pendingPayment">{{
          value.orderCounts.pendingPayment
        }}</b></RouterLink
      >
      <RouterLink to="/orders?status=2"
        ><Box />待发货<b v-if="value.orderCounts.pendingShipment">{{
          value.orderCounts.pendingShipment
        }}</b></RouterLink
      >
      <RouterLink to="/orders?status=3"
        ><Van />待收货<b v-if="value.orderCounts.pendingReceipt">{{
          value.orderCounts.pendingReceipt
        }}</b></RouterLink
      >
      <RouterLink to="/orders?status=5"
        ><ChatDotSquare />已完成<b v-if="value.orderCounts.pendingReview"
          >{{ value.orderCounts.pendingReview }} 待评</b
        ></RouterLink
      >
      <RouterLink to="/aftersales"><RefreshLeft />退货售后</RouterLink>
    </nav>
  </div>
</template>
