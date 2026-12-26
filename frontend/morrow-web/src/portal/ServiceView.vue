<script setup lang="ts">
import { vLoadingImage } from '../lib/loadingImage'
import { computed, ref, watch, onUnmounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { StarFilled } from '@element-plus/icons-vue'
import { portalApi } from './api'
import { errorMessage } from '../api/client'
import { canAppendReview } from '../lib/review'
import { tradeApi } from '../api/trade'
import { request } from '../api/client'
import { uploadFile, type UploadedFile } from '../prototype/files'
import { money, toCents } from '../lib/money'
import PageState from '../components/PageState.vue'
import ProductImage from '../components/ProductImage.vue'
const route = useRoute(),
  router = useRouter(),
  data = ref<Record<string, any>>({}),
  loading = ref(true),
  error = ref(''),
  notice = ref(''),
  saving = ref(false)
const kind = computed(() => String(route.name)),
  order = computed(() => data.value.order),
  record = computed(() => data.value.aftersales?.find((a: any) => a.id === String(route.params.id)))
const form = ref<Record<string, any>>({
  type: '退货退款',
  reason: '',
  amount: '',
  description: '',
  content: '',
  rating: 5,
  anonymous: false,
  name: '',
  contact: '',
  phone: '',
  tracking: '',
  files: [],
})
const previews = ref<string[]>([])
const attachments = ref<UploadedFile[]>([]),
  uploading = ref(false),
  uploadFailed = ref(false),
  selectedId = ref('')
const selectedItem = computed(() =>
  order.value?.orderItems?.find((item: any) => String(item.orderItemId) === selectedId.value),
)
const appendRecord = computed(() =>
  data.value.reviews?.find(
    (r: any) =>
      String(r.id) === String(route.query.append) &&
      String(r.orderId) === String(route.params.id) &&
      String(r.orderItemId) === selectedId.value,
  ),
)
const appendUnavailable = computed(() =>
  Boolean(route.query.append && !canAppendReview(appendRecord.value)),
)
const maxQuantity = computed(() => Number(selectedItem.value?.refundableQuantity || 0))
const maxRefund = computed(() => {
  const item = selectedItem.value
  if (!item || !maxQuantity.value) return 0
  return Math.floor(
    (Number(item.refundableFee || 0) * Number(form.value.quantity || 1)) / maxQuantity.value,
  )
})
function chooseItem() {
  form.value.quantity = maxQuantity.value || 1
  form.value.amount = String(maxRefund.value / 100)
}
let revision = 0
onUnmounted(() => {
  revision++
  previews.value.forEach(URL.revokeObjectURL)
})
async function load() {
  loading.value = true
  error.value = ''
  const current = ++revision
  try {
    const result = await portalApi.member(kind.value)
    if (['refund-apply', 'review', 'logistics'].includes(kind.value)) {
      const detail = await tradeApi.order(String(route.params.id))
      if (!detail) throw new Error('订单不存在或无权访问，请返回订单列表。')
      result.order = { ...detail, orderId: String(route.params.id) }
      if (kind.value === 'logistics')
        result.orderLogistics = await request<any>(
          'GET',
          `/mall4cloud_order/a/orders/${encodeURIComponent(String(route.params.id))}/logistics`,
        )
    }
    if (current !== revision) return
    data.value = result
    selectedId.value = String(
      route.query.item ||
        (kind.value === 'review' && !route.query.append
          ? order.value?.orderItems?.find((i: any) => i.reviewable === true)?.orderItemId
          : order.value?.orderItems?.[0]?.orderItemId) ||
        '',
    )
    chooseItem()
    if (kind.value === 'open-shop') form.value = { ...form.value, ...data.value.application }
  } catch (e) {
    if (current === revision) error.value = errorMessage(e)
  } finally {
    if (current === revision) loading.value = false
  }
}
async function files(event: Event) {
  const input = event.target as HTMLInputElement
  const list = Array.from(input.files || [])
  if (!list.length || uploading.value) return
  notice.value = ''
  uploadFailed.value = true
  if (list.length > 9) {
    notice.value = '最多选择9个文件。'
    return
  }
  uploading.value = true
  const current = revision
  const uploaded: UploadedFile[] = []
  try {
    for (const file of list)
      uploaded.push(
        await uploadFile(
          file,
          kind.value === 'open-shop'
            ? 'SHOP_QUALIFICATION'
            : kind.value === 'review'
              ? 'REVIEW'
              : 'AFTERSALE',
        ),
      )
    if (current !== revision) return
    previews.value.forEach(URL.revokeObjectURL)
    previews.value = list
      .filter((file) => file.type.startsWith('image/'))
      .map((file) => URL.createObjectURL(file))
    attachments.value = uploaded
    uploadFailed.value = false
    notice.value = `已上传 ${uploaded.length} 个文件`
  } catch (e) {
    if (current === revision) notice.value = errorMessage(e)
  } finally {
    uploading.value = false
    input.value = ''
  }
}
async function submit() {
  if (saving.value || uploading.value || uploadFailed.value) return
  saving.value = true
  notice.value = ''
  try {
    if (kind.value === 'refund-apply') {
      const cents = toCents(form.value.amount)
      if (
        !selectedItem.value ||
        !Number.isSafeInteger(Number(form.value.quantity)) ||
        form.value.quantity < 1 ||
        form.value.quantity > maxQuantity.value ||
        cents === undefined ||
        cents <= 0 ||
        cents > maxRefund.value
      ) {
        notice.value = '请选择可售后商品和有效数量，退款金额须在该商品可退金额内。'
        return
      }
      const reasons: Record<string, string> = {
        '不喜欢 / 不合适': 'CHANGE_MIND',
        商品质量问题: 'QUALITY',
        收到商品与描述不符: 'NOT_AS_DESCRIBED',
        未收到商品: 'NOT_RECEIVED',
        其他: 'OTHER',
      }
      await request('POST', '/mall4cloud_order/a/aftersales', {
        data: {
          orderId: order.value.orderId,
          items: [
            {
              orderItemId: selectedItem.value.orderItemId,
              quantity: Number(form.value.quantity),
              refundGoodsFee: cents,
            },
          ],
          type: form.value.type === '仅退款' ? 'REFUND_ONLY' : 'RETURN_REFUND',
          reasonCode: reasons[form.value.reason] || 'OTHER',
          description: form.value.description,
          refundFreightFee: 0,
          evidenceFileIds: attachments.value.map((f) => f.fileId),
          version: order.value.version,
        },
        headers: {
          'Idempotency-Key': requestKey({
            kind: kind.value,
            orderId: order.value?.orderId,
            item: selectedId.value,
            form: form.value,
            files: attachments.value.map((f) => f.fileId),
            append: route.query.append,
          }),
        },
      })
      await router.push('/aftersales')
    } else if (kind.value === 'review') {
      if (
        !selectedItem.value ||
        (!route.query.append && selectedItem.value.reviewable === false) ||
        order.value.status !== 5
      ) {
        notice.value = '请选择可以评价的订单商品。'
        return
      }
      const append = route.query.append
        ? data.value.reviews?.find(
            (r: any) =>
              r.id === String(route.query.append) &&
              String(r.orderId) === order.value.orderId &&
              String(r.orderItemId) === selectedId.value,
          )
        : undefined
      if (route.query.append && (!append || !canAppendReview(append))) {
        notice.value = '该评价不能再次追加，请返回评价列表。'
        return
      }
      if (!form.value.content.trim()) {
        notice.value = '请填写评价内容。'
        return
      }
      await request(
        'POST',
        append
          ? `/mall4cloud_product/a/reviews/${encodeURIComponent(append.id)}/append`
          : '/mall4cloud_product/a/reviews',
        {
          data: append
            ? {
                content: form.value.content.trim(),
                imageFileIds: attachments.value.map((f) => f.fileId),
                version: append.version,
              }
            : {
                orderItemId: selectedItem.value.orderItemId,
                rating: form.value.rating,
                content: form.value.content.trim(),
                imageFileIds: attachments.value.map((f) => f.fileId),
                anonymous: form.value.anonymous,
              },
          headers: {
            'Idempotency-Key': requestKey({
              kind: kind.value,
              orderId: order.value?.orderId,
              item: selectedId.value,
              form: form.value,
              files: attachments.value.map((f) => f.fileId),
              append: route.query.append,
            }),
          },
        },
      )
      await router.push('/account/reviews')
    } else if (kind.value === 'open-shop') {
      if (!attachments.value.length && !data.value.application?.qualificationFileIds?.length) {
        notice.value = '请先上传营业资质。'
        return
      }
      await portalApi.updateMember('application', {
        ...form.value,
        files: undefined,
        qualificationFileIds: attachments.value.length
          ? attachments.value.map((f) => f.fileId)
          : data.value.application?.qualificationFileIds,
      })
      notice.value = '申请已提交'
      await load()
    } else if (kind.value === 'refund-detail') {
      await portalApi.updateMember('aftersales', {
        id: record.value.id,
        tracking: form.value.tracking,
        carrier: form.value.carrier,
        status: '待验收',
      })
      notice.value = '寄回信息已保存'
      await load()
    }
  } catch (e) {
    notice.value = errorMessage(e)
  } finally {
    saving.value = false
  }
}
const refundStep = computed(
  () =>
    ({ 待审核: 0, 已驳回: 1, 待寄回: 2, 待验收: 3, 已退款: 4 })[String(record.value?.status)] ?? 0,
)
const intent = ref(crypto.randomUUID())
let fingerprint = ''
function requestKey(body: object) {
  const next = JSON.stringify(body)
  if (next !== fingerprint) {
    fingerprint = next
    intent.value = crypto.randomUUID()
  }
  return intent.value
}
const logistics = computed(() => data.value.orderLogistics?.events || [])
watch(
  () => route.fullPath,
  () => {
    notice.value = ''
    data.value = {}
    attachments.value = []
    uploadFailed.value = false
    previews.value.forEach(URL.revokeObjectURL)
    previews.value = []
    intent.value = crypto.randomUUID()
    load()
  },
  { immediate: true },
)
</script>
<template>
  <nav class="breadcrumb">
    <RouterLink :to="kind === 'open-shop' ? '/' : '/orders'">{{
      kind === 'open-shop' ? '商城首页' : '我的订单'
    }}</RouterLink><span>/</span><span>{{ route.meta.title }}</span>
  </nav>
  <h1>{{ kind === 'review' && route.query.append ? '追加评价' : route.meta.title }}</h1>
  <p v-if="notice" class="inline-notice" role="alert">{{ notice }}</p>
  <div v-if="loading" class="detail-loading" role="status">正在加载…</div>
  <PageState
    v-else-if="error"
    title="内容暂时无法加载"
    :message="error"
    error
    @retry="load"
  /><template v-else>
    <template v-if="kind === 'aftersales'"
      ><article v-for="item in data.aftersales || []" :key="item.id" class="order-card">
        <header>
          <strong>{{ item.id }}</strong><span>{{ item.date }}</span
          ><span class="order-state">{{ item.status }}</span>
        </header>
        <div class="trade-item">
          <ProductImage :src="item.image" :alt="item.product" />
          <div>
            <h2>{{ item.product }}</h2>
            <p>{{ item.type }} · {{ item.reason }}</p>
          </div>
          <strong class="price">{{ money(item.amountFee) }}</strong>
        </div>
        <footer>
          <RouterLink :to="`/aftersales/${item.id}`" class="button">查看进度</RouterLink>
        </footer>
      </article>
      <PageState v-if="!data.aftersales?.length" title="暂无售后记录"
        ><RouterLink to="/orders" class="button">查看订单</RouterLink></PageState
      ></template
    >
    <form
      v-else-if="kind === 'refund-apply' && order"
      class="service-form trade-section"
      @submit.prevent="submit"
    >
      <label v-if="order.orderItems.length > 1"
        >选择商品<select v-model="selectedId" @change="chooseItem">
          <option
            v-for="item in order.orderItems"
            :key="item.orderItemId"
            :value="String(item.orderItemId)"
          >
            {{ item.spuName }} · {{ item.skuName }}
          </option>
        </select></label
      >
      <div v-if="selectedItem" class="trade-item">
        <ProductImage :src="selectedItem?.pic" :alt="selectedItem?.spuName" />
        <div>
          <h2>{{ selectedItem?.spuName }}</h2>
          <p>{{ selectedItem?.skuName }}</p>
        </div>
        <span>该商品可退 {{ money(maxRefund) }}</span>
      </div>
      <label
        >售后类型<select v-model="form.type">
          <option>退货退款</option>
          <option>仅退款</option>
        </select></label
      ><label
        >申请原因<select v-model="form.reason" required>
          <option value="">请选择原因</option>
          <option>不喜欢 / 不合适</option>
          <option>商品质量问题</option>
          <option>收到商品与描述不符</option>
          <option>未收到商品</option>
          <option>其他</option>
        </select></label
      ><label
        >申请数量<input
          v-model.number="form.quantity"
          type="number"
          min="1"
          :max="maxQuantity"
          required /></label
      ><label>退款金额（元）<input v-model="form.amount" inputmode="decimal" required /></label
      ><label>问题说明<textarea v-model="form.description" rows="4" maxlength="500" /></label
      ><label
        >上传凭证<input
          type="file"
          accept="image/jpeg,image/png,video/mp4"
          multiple
          @change="files"
        /><span class="muted">支持 JPG、PNG、MP4，单个文件不超过 10MB</span></label
      >
      <div class="upload-previews">
        <img v-loading-image v-for="src in previews" :key="src" :src="src" alt="凭证预览" />
      </div>
      <p v-if="uploading" role="status">正在上传附件…</p>
      <button
        class="button primary"
        :disabled="saving || uploading || uploadFailed || !selectedItem || !maxRefund"
      >
        提交售后申请
      </button>
    </form>
    <template v-else-if="kind === 'refund-detail' && record"
      ><section class="trade-section">
        <div class="payment-heading">
          <h2>{{ record.status }}</h2>
          <strong class="price">{{ money(record.amountFee) }}</strong>
        </div>
        <p class="muted">售后单号 {{ record.id }}</p>
        <ol class="process-timeline">
          <li
            v-for="(name, index) in ['提交申请', '商家审核', '买家寄回', '商家验收', '原渠道退款']"
            :key="name"
            :class="{ done: index < refundStep, current: index === refundStep }"
          >
            <span />
            <div>
              <strong>{{ name }}</strong>
              <p>
                {{
                  index === 0
                    ? record.date
                    : index === 1 && refundStep > 1
                      ? '已同意退货'
                      : index === 2 && record.status === '待寄回'
                        ? '请填写寄回物流信息'
                        : '等待处理'
                }}
              </p>
            </div>
          </li>
        </ol>
      </section>
      <form
        v-if="record.status === '待寄回'"
        class="trade-section service-form"
        @submit.prevent="submit"
      >
        <h2>寄回商品</h2>
        <p>退货地址：{{ record.returnAddress || '等待商家提供' }}</p>
        <label
          >承运商<select v-model="form.carrier" required>
            <option value="">请选择</option>
            <option>顺丰速运</option>
            <option>圆通速递</option>
            <option>中通快递</option>
          </select></label
        ><label>物流单号<input v-model="form.tracking" required /></label
        ><button class="button primary" :disabled="saving || uploading || uploadFailed">
          提交寄回信息
        </button>
      </form>
      <section class="trade-section">
        <h2>申请信息</h2>
        <dl class="detail-list">
          <div>
            <dt>商品</dt>
            <dd>{{ record.product }}</dd>
          </div>
          <div>
            <dt>售后类型</dt>
            <dd>{{ record.type }}</dd>
          </div>
          <div>
            <dt>申请原因</dt>
            <dd>{{ record.reason }}</dd>
          </div>
        </dl>
      </section></template
    >
    <section v-else-if="kind === 'logistics'" class="trade-section">
      <h2>{{ data.orderLogistics?.carrierName || '承运信息' }}</h2>
      <p v-if="data.orderLogistics?.trackingNumber">
        物流单号 {{ data.orderLogistics.trackingNumber }}
      </p>
      <ol class="process-timeline">
        <li
          v-for="(item, index) in logistics"
          :key="item.time"
          :class="{ current: index === 0, done: index > 0 }"
        >
          <span />
          <div>
            <strong>{{ item.status }}</strong>
            <p>{{ item.description }}</p>
            <time>{{ item.time }}</time>
          </div>
        </li>
      </ol>
      <PageState v-if="!logistics.length" title="暂无物流信息" />
    </section>
    <PageState v-else-if="kind === 'review' && appendUnavailable" title="该评价不能再次追加"
      ><RouterLink to="/account/reviews" class="button">返回我的评价</RouterLink></PageState
    >
    <form
      v-else-if="kind === 'review' && order"
      class="service-form trade-section"
      @submit.prevent="submit"
    >
      <label v-if="order.orderItems.length > 1"
        >选择商品<select v-model="selectedId" @change="chooseItem">
          <option
            v-for="item in order.orderItems"
            :key="item.orderItemId"
            :value="String(item.orderItemId)"
          >
            {{ item.spuName }} · {{ item.skuName }}
          </option>
        </select></label
      >
      <div v-if="selectedItem" class="trade-item">
        <ProductImage :src="selectedItem?.pic" :alt="selectedItem?.spuName" />
        <div>
          <h2>{{ selectedItem?.spuName }}</h2>
          <p>{{ selectedItem?.skuName }}</p>
        </div>
      </div>
      <fieldset v-if="!route.query.append" class="rating-picker">
        <legend>商品评分</legend>
        <button
          v-for="star in 5"
          :key="star"
          type="button"
          :aria-label="`${star} 星`"
          :aria-pressed="form.rating === star"
          :class="{ active: star <= form.rating }"
          @click="form.rating = star"
        >
          <StarFilled />
        </button>
      </fieldset>
      <label
        >评价内容<textarea
          v-model="form.content"
          rows="6"
          minlength="1"
          maxlength="500"
          placeholder="分享商品的使用感受"
          required
        /></label
      ><label
        >上传图片<input type="file" accept="image/jpeg,image/png" multiple @change="files"
      /></label>
      <div class="upload-previews">
        <img v-loading-image v-for="src in previews" :key="src" :src="src" alt="评价图片预览" />
      </div>
      <label v-if="!route.query.append" class="check-label"
        ><input v-model="form.anonymous" type="checkbox" />匿名评价</label
      >
      <p v-if="uploading" role="status">正在上传附件…</p>
      <button
        class="button primary"
        :disabled="saving || uploading || uploadFailed || !selectedItem"
      >
        提交评价
      </button>
    </form>
    <template v-else-if="kind === 'open-shop'"
      ><section v-if="data.application?.status === '待审核'" class="trade-section">
        <h2>申请已提交，等待审核</h2>
        <p>店铺：{{ data.application.name }}</p>
        <RouterLink to="/" class="button">返回商城</RouterLink>
      </section>
      <form v-else class="service-form trade-section" @submit.prevent="submit">
        <h2>店铺信息</h2>
        <label>店铺名称<input v-model="form.name" maxlength="30" required /></label
        ><label>联系人<input v-model="form.contact" required /></label
        ><label
          >联系电话<input v-model="form.phone" type="tel" pattern="1[0-9]{10}" required /></label
        ><label
          >经营类目<select v-model="form.category">
            <option>数码配件</option>
            <option>居家生活</option>
            <option>服饰鞋包</option>
            <option>美妆个护</option>
            <option>食品饮品</option>
          </select></label
        ><label>店铺介绍<textarea v-model="form.description" rows="4" /></label
        ><label
          >营业资质<input
            type="file"
            accept="image/jpeg,image/png,application/pdf"
            @change="files" /></label
        ><label class="check-label"
          ><input type="checkbox" required />我已阅读入驻规则并确认资料准确</label
        >
        <p v-if="uploading" role="status">正在上传附件…</p>
        <button class="button primary" :disabled="saving || uploading || uploadFailed">
          提交入驻申请
        </button>
      </form></template
    ><PageState v-else title="暂无相关记录"
      ><RouterLink to="/orders" class="button">返回订单</RouterLink></PageState
    ></template
  >
</template>
