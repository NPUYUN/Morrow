<script setup lang="ts">
import { ref, watch } from 'vue'
import PageState from '../../components/PageState.vue'
import type { AddressInput, ManagedAddress } from '../../api/addresses'
import { managementApi, invalidManagement } from '../management/api'
import { useManagementPage } from '../management/useManagementPage'
import { useManagedOperation } from '../management/useManagedOperation'
import ReturnAddressForm from '../management/ReturnAddressForm.vue'
import '../management/management.scss'
const editing = ref(false)
const page = useManagementPage<{ address: ManagedAddress | null; shopId: string }>(
  'merchant',
  'shop:read',
  async (session, context) => ({
    address: await managementApi.returnAddress(context),
    shopId: session.tenantId,
  }),
  () => {
    editing.value = false
  },
)
const op = useManagedOperation(page),
  busy = op.busy,
  notice = op.notice,
  pending = op.pending,
  corrupt = op.corrupt
const path = '/mall4cloud_multishop/m/return-address'
watch(page.data, (value) => {
  editing.value = false
  if (!value) return
  op.restore('return-address', value.shopId, path, 'PUT')
  const saved = pending.value,
    address = value.address
  if (
    saved &&
    address &&
    address.version > Number(saved.body.version) &&
    Object.entries(saved.body).every(
      ([key, expected]) => key === 'version' || address[key as keyof ManagedAddress] === expected,
    )
  ) {
    op.clear()
    notice.value = '当前退货地址已包含本次保存内容。'
  }
})
async function save(body: AddressInput) {
  const current = page.data.value
  if (!current || pending.value || corrupt.value) return
  const data = { ...body, version: current.address?.version || 0 }
  await op.run({
    kind: 'return-address',
    id: current.shopId,
    path,
    method: 'PUT',
    permission: 'shop:write',
    shopId: current.shopId,
    body: data,
    send: async (intent, token) => {
      const result = await managementApi.saveReturnAddress(
        intent.body as unknown as AddressInput & { version: number },
        { token },
      )
      if (
        (current.address && result.addrId !== current.address.addrId) ||
        Object.entries(body).some(([key, value]) => result[key as keyof ManagedAddress] !== value)
      )
        return invalidManagement()
      return result
    },
  })
}
</script>
<template>
  <div class="managed-page">
    <div class="managed-heading">
      <h1>退货地址</h1>
      <button class="button" :disabled="busy || page.loading.value || editing" @click="page.load">
        刷新
      </button>
    </div>
    <p v-if="notice" class="managed-notice" role="status">{{ notice }}</p>
    <PageState v-if="page.loading.value" title="正在读取退货地址" />
    <PageState
      v-else-if="page.error.value"
      title="退货地址暂时无法查看"
      :message="page.error.value"
      error
      @retry="page.load"
    />
    <template v-else-if="page.data.value">
      <section v-if="pending || corrupt" class="managed-panel managed-recovery">
        <h2>{{ busy ? '正在保存' : '保存结果待核对' }}</h2>
        <p>请核对当前退货地址后再继续编辑。</p>
        <div class="managed-actions">
          <button class="button" :disabled="busy" @click="page.load">重新读取地址</button
          ><button
            class="button"
            :disabled="busy || page.loading.value || !!page.error.value"
            @click="op.acknowledgeRead"
          >
            已核对，继续编辑
          </button>
        </div>
      </section>
      <section class="managed-panel">
        <template v-if="editing"
          ><h2>编辑退货地址</h2>
          <ReturnAddressForm
            :initial="page.data.value.address"
            :disabled="busy"
            @save="save"
            @cancel="editing = false" /></template
        ><template v-else
          ><template v-if="page.data.value.address"
            ><h2>{{ page.data.value.address.consignee }}</h2>
            <p>{{ page.data.value.address.mobile }}</p>
            <p class="managed-content">
              {{ page.data.value.address.province }} {{ page.data.value.address.city }}
              {{ page.data.value.address.area }} {{ page.data.value.address.addr }}
            </p>
            <p v-if="page.data.value.address.postCode">
              邮编：{{ page.data.value.address.postCode }}
            </p></template
          ><PageState v-else title="尚未设置退货地址" message="设置后可用于审核通过的退货申请。" />
          <p class="muted">修改将用于后续审核的退货申请，已审核申请仍沿用原地址。</p>
          <button
            v-if="page.can('shop:write')"
            class="button primary"
            :disabled="busy || !!pending || corrupt"
            @click="editing = true"
          >
            {{ page.data.value.address ? '编辑退货地址' : '设置退货地址' }}
          </button></template
        >
      </section>
    </template>
  </div>
</template>
