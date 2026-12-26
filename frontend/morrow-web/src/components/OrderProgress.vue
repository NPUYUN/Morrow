<script setup lang="ts">
import { computed } from 'vue'
import { Wallet, Box, Van, CircleCheck } from '../consumer/icons'
const props = defineProps<{ status: number }>()
const stages = [
  { text: '待付款', icon: Wallet },
  { text: '待发货', icon: Box },
  { text: '待收货', icon: Van },
  { text: '已完成', icon: CircleCheck },
]
const current = computed(() => [1, 2, 3, 5].indexOf(props.status))
</script>
<template>
  <ol v-if="current >= 0" class="order-progress" aria-label="订单进度">
    <li
      v-for="(step, index) in stages"
      :key="step.text"
      :class="{ done: index <= current }"
      :aria-current="index === current ? 'step' : undefined"
    >
      <component :is="step.icon" />{{ step.text }}
    </li>
  </ol>
</template>
<style scoped>
.order-progress {
  display: flex;
  justify-content: center;
  max-width: 830px;
  margin: 12px auto 25px;
  padding: 0;
  color: #818794;
}
li {
  flex: 1;
  display: grid;
  justify-items: center;
  gap: 5px;
  font-size: 13px;
  position: relative;
  isolation: isolate;
}
li:not(:first-child):before {
  content: '';
  position: absolute;
  height: 2px;
  width: calc(100% - 42px);
  background: #dedfe1;
  right: calc(50% + 21px);
  top: 18px;
  z-index: -1;
}
.done {
  color: #da4900;
}
li.done:before {
  background: #ff8b50;
}
li[aria-current] {
  font-weight: bold;
}
svg {
  height: 37px;
  width: 37px;
  border-radius: 50%;
  padding: 8px;
  background: #f3f5f7;
}
.done svg {
  background: #fff1e9;
}
li[aria-current] svg {
  background: #ff6000;
  color: #fff;
}
</style>
