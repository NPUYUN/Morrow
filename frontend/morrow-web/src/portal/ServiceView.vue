<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { StarFilled } from '@element-plus/icons-vue'
import { prototypePortalApi } from './prototype-api'
import { errorMessage } from '../api/client'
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
  order = computed(
    () =>
      data.value.orders?.find((o: any) => o.orderId === String(route.params.id)) ||
      data.value.orders?.[0],
  ),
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
async function load() {
  loading.value = true
  error.value = ''
  try {
    data.value = await prototypePortalApi.member(kind.value)
    if (order.value) form.value.amount = String(order.value.actualTotal / 100)
    if (kind.value === 'open-shop') form.value = { ...form.value, ...data.value.application }
  } catch (e) {
    error.value = errorMessage(e)
  } finally {
    loading.value = false
  }
}
function files(event: Event) {
  const list = Array.from((event.target as HTMLInputElement).files || [])
  if (list.some((file) => file.size > 10 * 1024 * 1024)) {
    notice.value = '单个文件不能超过 10MB。'
    return
  }
  form.value.files = list.map((file) => file.name)
  previews.value = list
    .filter((file) => file.type.startsWith('image/'))
    .map((file) => URL.createObjectURL(file))
}
async function submit() {
  saving.value = true
  notice.value = ''
  try {
    if (kind.value === 'refund-apply') {
      const cents = toCents(form.value.amount)
      if (cents === undefined || cents <= 0 || cents > order.value.actualTotal) {
        notice.value = '退款金额需大于 0 且不超过实付金额。'
        return
      }
      await prototypePortalApi.updateMember('aftersales', {
        ...form.value,
        orderId: order.value.orderId,
        product: order.value.orderItems[0].spuName,
        image: order.value.orderItems[0].pic,
        amountFee: cents,
      })
      router.push('/aftersales')
    } else if (kind.value === 'review') {
      await prototypePortalApi.updateMember('reviews', {
        ...form.value,
        product: order.value.orderItems[0].spuName,
      })
      router.push('/account/reviews')
    } else if (kind.value === 'open-shop') {
      await prototypePortalApi.updateMember('application', form.value)
      notice.value = '申请已提交'
      await load()
    } else if (kind.value === 'refund-detail') {
      await prototypePortalApi.updateMember('aftersales', {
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
const logistics = computed(() => data.value.logistics || [])
onMounted(load)
</script>
<template>
  <nav class="breadcrumb">
    <RouterLink :to="kind === 'open-shop' ? '/' : '/orders'">{{
      kind === 'open-shop' ? '商城首页' : '我的订单'
    }}</RouterLink><span>/</span><span>{{ route.meta.title }}</span>
  </nav>
  <h1>{{ route.meta.title }}</h1>
  <p v-if="notice" class="inline-notice" role="status">{{ notice }}</p>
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
      <div class="trade-item">
        <ProductImage :src="order.orderItems[0]?.pic" :alt="order.orderItems[0]?.spuName" />
        <div>
          <h2>{{ order.orderItems[0]?.spuName }}</h2>
          <p>{{ order.orderItems[0]?.skuName }}</p>
        </div>
        <span>实付 {{ money(order.actualTotal) }}</span>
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
        <img v-for="src in previews" :key="src" :src="src" alt="凭证预览" />
      </div>
      <button class="button primary" :disabled="saving">提交售后申请</button>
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
        ><button class="button primary" :disabled="saving">提交寄回信息</button>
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
      <h2>{{ data.logisticsInfo?.carrier || '承运信息' }}</h2>
      <p v-if="data.logisticsInfo?.tracking">物流单号 {{ data.logisticsInfo.tracking }}</p>
      <ol class="process-timeline">
        <li
          v-for="(item, index) in logistics"
          :key="item.date"
          :class="{ current: index === 0, done: index > 0 }"
        >
          <span />
          <div>
            <strong>{{ item.name }}</strong>
            <p>{{ item.content }}</p>
            <time>{{ item.date }}</time>
          </div>
        </li>
      </ol>
      <PageState v-if="!logistics.length" title="暂无物流信息" />
    </section>
    <form
      v-else-if="kind === 'review' && order"
      class="service-form trade-section"
      @submit.prevent="submit"
    >
      <div class="trade-item">
        <ProductImage :src="order.orderItems[0]?.pic" :alt="order.orderItems[0]?.spuName" />
        <div>
          <h2>{{ order.orderItems[0]?.spuName }}</h2>
          <p>{{ order.orderItems[0]?.skuName }}</p>
        </div>
      </div>
      <fieldset class="rating-picker">
        <legend>{{ route.query.append ? '追加评价' : '商品评分' }}</legend>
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
        <img v-for="src in previews" :key="src" :src="src" alt="评价图片预览" />
      </div>
      <label class="check-label"><input v-model="form.anonymous" type="checkbox" />匿名评价</label
      ><button class="button primary" :disabled="saving">提交评价</button>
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
        ><button class="button primary" :disabled="saving">提交入驻申请</button>
      </form></template
    ><PageState v-else title="暂无相关记录"
      ><RouterLink to="/orders" class="button">返回订单</RouterLink></PageState
    ></template
  >
</template>
