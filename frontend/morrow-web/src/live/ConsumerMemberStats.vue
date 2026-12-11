<script setup lang="ts">
import { consumerCenter } from '../api/consumer-center'
import { useConsumerProjection } from './useConsumerProjection'
const validCount = (value: unknown) =>
  typeof value === 'number' && Number.isSafeInteger(value) && value >= 0 ? value : null
const { value, loading } = useConsumerProjection(async (signal) => {
  const [points, coupons, favorites, messages] = await Promise.allSettled([
    consumerCenter.points(signal),
    consumerCenter.myCoupons(1, 'AVAILABLE', signal),
    consumerCenter.favorites(1, signal),
    consumerCenter.unreadMessages(signal),
  ])
  return {
    points: points.status === 'fulfilled' ? validCount(points.value.availablePoints) : null,
    coupons: coupons.status === 'fulfilled' ? validCount(coupons.value.total) : null,
    favorites: favorites.status === 'fulfilled' ? validCount(favorites.value.total) : null,
    messages: messages.status === 'fulfilled' ? messages.value : null,
  }
})
</script>
<template>
  <div class="cx-account-section cx-account-stats">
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
  </div>
</template>
