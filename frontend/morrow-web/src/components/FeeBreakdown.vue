<script setup lang="ts">
import type { FeeBreakdown } from '../api/trade'
import { money } from '../lib/money'
defineProps<{ fees: FeeBreakdown }>()
</script>
<template>
  <dl class="fee-breakdown">
    <div>
      <dt>商品金额</dt>
      <dd>{{ money(fees.goodsFee) }}</dd>
    </div>
    <div>
      <dt>优惠</dt>
      <dd>−{{ money(fees.discountFee) }}</dd>
    </div>
    <div>
      <dt>积分抵扣</dt>
      <dd>−{{ money(fees.pointsFee) }}</dd>
    </div>
    <div>
      <dt>运费</dt>
      <dd>{{ money(fees.freightFee) }}</dd>
    </div>
    <div class="fee-total">
      <dt>应付金额</dt>
      <dd class="price">{{ money(fees.payableFee) }}</dd>
    </div>
  </dl>
</template>
