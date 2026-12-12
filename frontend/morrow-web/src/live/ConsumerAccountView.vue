<script setup lang="ts">
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import { memberLinks } from '../portal/schema'
import ConsumerProfile from './ConsumerProfile.vue'
import ConsumerMemberStats from './ConsumerMemberStats.vue'
import ConsumerFavorites from './ConsumerFavorites.vue'
import ConsumerCoupons from './ConsumerCoupons.vue'
import ConsumerPoints from './ConsumerPoints.vue'
import ConsumerMessages from './ConsumerMessages.vue'
import ConsumerSecurity from './ConsumerSecurity.vue'
import ConsumerBalance from './ConsumerBalance.vue'
import ConsumerExchanges from './ConsumerExchanges.vue'
import PageState from '../components/PageState.vue'
const route = useRoute()
const section = computed(() => String(route.params.section || 'overview'))
const title = computed(
  () =>
    memberLinks.find(([key]) => key === section.value)?.[1] ||
    { balance: '账户余额', exchanges: '积分兑换' }[section.value] ||
    '会员中心',
)
</script>
<template>
  <div class="account-layout">
    <aside class="account-sidebar">
      <nav aria-label="会员中心">
        <RouterLink
          v-for="[key, label, path] in memberLinks"
          :key="key"
          :to="path"
          :class="{ active: section === key }"
          >{{ label }}</RouterLink
        >
        <RouterLink to="/account/balance" :class="{ active: section === 'balance' }"
          >账户余额</RouterLink
        >
        <RouterLink to="/account/exchanges" :class="{ active: section === 'exchanges' }"
          >积分兑换</RouterLink
        >
      </nav>
    </aside>
    <section class="account-content">
      <h1>{{ title }}</h1>
      <template v-if="section === 'overview'">
        <ConsumerProfile overview />
        <ConsumerMemberStats />
        <nav class="consumer-account-actions">
          <RouterLink
            v-for="[key, label, path] in memberLinks.filter(([key]) =>
              ['orders', 'aftersales', 'addresses', 'favorites', 'points', 'coupons'].includes(
                key!,
              ),
            )"
            :key="key"
            :to="path"
            class="trade-section"
            >{{ label }}</RouterLink
          >
        </nav>
      </template>
      <ConsumerProfile v-else-if="section === 'profile'" />
      <ConsumerFavorites v-else-if="section === 'favorites'" />
      <ConsumerCoupons v-else-if="section === 'coupons'" owned />
      <ConsumerPoints v-else-if="section === 'points'" />
      <ConsumerMessages v-else-if="section === 'messages'" />
      <ConsumerSecurity v-else-if="section === 'security'" />
      <ConsumerBalance v-else-if="section === 'balance'" />
      <ConsumerExchanges v-else-if="section === 'exchanges'" />
      <PageState v-else title="没有找到此页面"
        ><RouterLink to="/account" class="button">返回会员中心</RouterLink></PageState
      >
    </section>
  </div>
</template>
<style scoped>
.consumer-account-actions {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(140px, 1fr));
  gap: 16px;
  margin-top: 20px;
}
.consumer-account-actions a {
  margin: 0;
}
</style>
