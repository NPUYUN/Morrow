<script setup lang="ts">
import { vLoadingImage } from '../lib/loadingImage'
import { computed, onMounted, ref, watch, nextTick } from 'vue'
import { useRoute } from 'vue-router'
import { ElDialog, ElMessageBox } from 'element-plus'
import 'element-plus/es/components/dialog/style/css'
import 'element-plus/es/components/message-box/style/css'
import { memberLinks } from './schema'
import { portalApi } from './api'
import { errorMessage } from '../api/client'
import { canAppendReview } from '../lib/review'
import { money } from '../lib/money'
import ProductImage from '../components/ProductImage.vue'
import PageState from '../components/PageState.vue'
import ShopIcon from '../components/ShopIcon.vue'
import StatusBadge from '../components/StatusBadge.vue'
const route = useRoute(),
  section = computed(() => String(route.params.section || 'overview'))
const title = computed(() => memberLinks.find(([key]) => key === section.value)?.[1] || '会员中心')
const data = ref<Record<string, any>>({}),
  loading = ref(true),
  error = ref(''),
  notice = ref(''),
  saving = ref(false),
  tab = ref('可使用'),
  dialog = ref(false),
  addressError = ref(''),
  addressAlert = ref<HTMLElement>(),
  address = ref<Record<string, any>>({}),
  profile = ref<Record<string, any>>({}),
  security = ref({ current: '', password: '', confirm: '' })
const pendingReviews = computed(() =>
  (data.value.orders || [])
    .filter((order: any) => order.status === 5)
    .flatMap((order: any) =>
      (order.orderItems || [])
        .filter((item: any) => item.reviewable === true)
        .map((item: any) => ({ orderId: order.orderId, item })),
    ),
)
async function load() {
  loading.value = true
  error.value = ''
  try {
    data.value = await portalApi.member(section.value)
    profile.value = { ...data.value.profile }
  } catch (e) {
    error.value = errorMessage(e)
  } finally {
    loading.value = false
  }
}
async function update(key: string, body: object, message = '已保存') {
  saving.value = true
  notice.value = ''
  try {
    await portalApi.updateMember(key, body)
    notice.value = message
    dialog.value = false
    await load()
  } catch (e) {
    if (key === 'addresses' && dialog.value) {
      addressError.value = errorMessage(e)
      await nextTick()
      addressAlert.value?.focus()
    } else notice.value = errorMessage(e)
  } finally {
    saving.value = false
  }
}
function avatar(event: Event) {
  const file = (event.target as HTMLInputElement).files?.[0]
  if (!file) return
  if (!file.type.startsWith('image/') || file.size > 1024 * 1024) {
    notice.value = '请选择不超过 1MB 的图片。'
    return
  }
  const reader = new FileReader()
  reader.onload = () => {
    profile.value.avatar = String(reader.result)
  }
  reader.readAsDataURL(file)
}
function editAddress(value?: Record<string, any>) {
  addressError.value = ''
  address.value = value
    ? { ...value }
    : {
        consignee: '',
        mobile: '',
        province: '陕西省',
        city: '西安市',
        area: '',
        addr: '',
        isDefault: 0,
      }
  dialog.value = true
}
async function removeAddress(id: string) {
  try {
    await ElMessageBox.confirm('删除这个收货地址？', '删除地址', {
      confirmButtonText: '删除',
      cancelButtonText: '保留',
    })
    await update('addresses', { addrId: id, remove: true }, '地址已删除')
  } catch {}
}
function changePassword() {
  if (security.value.password !== security.value.confirm) {
    notice.value = '两次输入的密码不一致。'
    return
  }
  update('security', security.value, '密码修改申请已提交')
}
watch(section, () => {
  tab.value = '可使用'
  notice.value = ''
  load()
})
onMounted(load)
</script>
<template>
  <div class="account-layout">
    <aside class="account-sidebar">
      <div class="account-person">
        <span class="avatar-letter">{{
          String(data.profile?.nickname || '我').slice(0, 1)
        }}</span><strong>{{ data.profile?.nickname || '我的账户' }}</strong>
      </div>
      <nav>
        <RouterLink
          v-for="[key, label, path] in memberLinks"
          :key="key"
          :to="path"
          :class="{ active: section === key }"
          >{{ label }}</RouterLink
        >
      </nav>
    </aside>
    <section class="account-content">
      <div class="results-heading">
        <h1>{{ title }}</h1>
        <button v-if="section === 'addresses'" class="button primary" @click="editAddress()">
          新增地址
        </button>
      </div>
      <p v-if="notice" class="inline-notice" role="status">
        {{ notice }}<button @click="notice = ''">关闭</button>
      </p>
      <div v-if="loading" class="detail-loading" role="status">正在加载…</div>
      <PageState
        v-else-if="error"
        title="内容暂时无法加载"
        :message="error"
        error
        @retry="load"
      /><template v-else>
        <template v-if="section === 'overview'"
          ><section class="member-welcome">
            <span class="avatar-letter large">{{
              String(data.profile?.nickname || '我').slice(0, 1)
            }}</span>
            <div>
              <h2>{{ data.profile?.nickname }}</h2>
              <p>{{ data.profile?.phone }}</p>
              <RouterLink to="/account/profile">编辑资料</RouterLink>
            </div>
            <RouterLink to="/account/points" class="button">{{
              data.profile?.signed ? '今日已签到' : '去签到'
            }}</RouterLink>
          </section>
          <section class="member-assets">
            <RouterLink to="/account/points"
              ><span>我的积分</span><strong>{{ data.profile?.points || 0 }}</strong></RouterLink
            ><RouterLink to="/account/coupons"
              ><span>优惠券</span
              ><strong>{{
                data.coupons?.filter((c: any) => c.status === '可使用').length || 0
              }}</strong></RouterLink
            >
            <div>
              <span>账户余额</span><strong>{{ money(data.profile?.balanceFee) }}</strong>
            </div>
          </section>
          <section class="trade-section">
            <div class="surface-heading">
              <h2>我的订单</h2>
              <RouterLink to="/orders">查看全部</RouterLink>
            </div>
            <div class="member-order-states">
              <RouterLink
                v-for="[status, label] in [
                  ['1', '待付款'],
                  ['2', '待发货'],
                  ['3', '待收货'],
                  ['5', '待评价'],
                ]"
                :key="status"
                :to="{ path: '/orders', query: { status } }"
                :class="{ 'pending-payment': status === '1' }"
                ><strong>{{
                  data.orders?.filter((o: any) => String(o.status) === status).length || 0
                }}</strong
                >{{ label }}</RouterLink
              >
            </div>
          </section>
          <section class="trade-section">
            <h2>常用服务</h2>
            <div class="quick-actions">
              <RouterLink to="/account/addresses" class="button">收货地址</RouterLink
              ><RouterLink to="/aftersales" class="button">售后记录</RouterLink
              ><RouterLink to="/account/favorites" class="button">我的收藏</RouterLink
              ><RouterLink to="/account/messages" class="button">消息通知</RouterLink>
            </div>
          </section></template
        >
        <form
          v-else-if="section === 'profile'"
          class="trade-section member-form"
          @submit.prevent="update('profile', profile)"
        >
          <label
            >头像
            <div class="avatar-edit">
              <img
                v-loading-image
                v-if="profile.avatar"
                :src="profile.avatar"
                class="avatar-letter large"
                alt="头像预览"
              /><span v-else class="avatar-letter large">{{
                String(profile.nickname || '我').slice(0, 1)
              }}</span
              ><input
                type="file"
                accept="image/*"
                aria-label="上传头像"
                @change="avatar"
              /></div></label
          ><label>昵称<input v-model="profile.nickname" maxlength="20" required /></label
          ><label>手机号<input :value="profile.phone" readonly /></label
          ><label
            >性别<select v-model="profile.gender">
              <option>不公开</option>
              <option>男</option>
              <option>女</option>
            </select></label
          ><label>生日<input v-model="profile.birthday" type="date" /></label
          ><label>邮箱<input v-model="profile.email" type="email" /></label
          ><button class="button primary" :disabled="saving">保存资料</button>
        </form>
        <template v-else-if="section === 'addresses'"
          ><div v-if="data.addresses?.length" class="address-grid">
            <article v-for="item in data.addresses" :key="item.addrId" class="address-card">
              <header>
                <strong>{{ item.consignee }}</strong><span>{{ item.mobile }}</span
                ><span v-if="item.isDefault" class="status-pill">默认地址</span>
              </header>
              <p>{{ item.province }} {{ item.city }} {{ item.area }} {{ item.addr }}</p>
              <footer>
                <button class="text-button" @click="editAddress(item)">编辑</button
                ><button
                  v-if="!item.isDefault"
                  class="text-button"
                  @click="update('addresses', { ...item, isDefault: 1 })"
                >
                  设为默认</button
                ><button class="text-button" @click="removeAddress(item.addrId)">删除</button>
              </footer>
            </article>
          </div>
          <PageState v-else title="还没有收货地址"
            ><button class="button primary" @click="editAddress()">新增地址</button></PageState
          ></template
        >
        <template v-else-if="section === 'points'"
          ><section class="points-summary">
            <div>
              <span>可用积分</span><strong>{{ data.profile?.points || 0 }}</strong>
            </div>
            <button
              class="button primary"
              :disabled="saving || data.profile?.signed"
              @click="update('points', {}, '签到成功，积分已更新')"
            >
              {{ data.profile?.signed ? '今日已签到' : '每日签到' }}
            </button>
          </section>
          <nav class="order-tabs">
            <button class="selected">积分明细</button
            ><RouterLink to="/promotions" class="tab-link">积分好物</RouterLink>
          </nav>
          <section class="trade-section">
            <div class="table-scroll">
              <table class="data-table">
                <thead>
                  <tr>
                    <th>来源</th>
                    <th>积分变化</th>
                    <th>时间</th>
                    <th>剩余积分</th>
                  </tr>
                </thead>
                <tbody>
                  <tr v-for="item in data.points || []" :key="item.id">
                    <td>{{ item.name }}</td>
                    <td :class="item.value > 0 ? 'success-text' : ''">
                      {{ item.value > 0 ? '+' : '' }}{{ item.value }}
                    </td>
                    <td>{{ item.date }}</td>
                    <td>{{ item.balance }}</td>
                  </tr>
                </tbody>
              </table>
              <p v-if="!data.points?.length" class="table-empty">暂无积分记录</p>
            </div>
          </section></template
        >
        <template v-else-if="section === 'coupons'"
          ><nav class="order-tabs">
            <button
              v-for="name in ['可使用', '已使用', '已过期']"
              :key="name"
              :class="{ selected: tab === name }"
              @click="tab = name"
            >
              {{ name }}</button><RouterLink to="/coupons" class="tab-link">领券中心</RouterLink>
          </nav>
          <div class="coupon-grid">
            <article
              v-for="coupon in (data.coupons || []).filter((item: any) => item.status === tab)"
              :key="coupon.id"
              class="coupon-card"
            >
              <div class="coupon-value">
                <strong>¥{{ coupon.amount }}</strong
                ><span>满 {{ coupon.threshold }} 元可用</span>
              </div>
              <div>
                <h2>{{ coupon.name }}</h2>
                <p>{{ coupon.scope }}</p>
                <p>有效期至 {{ coupon.expiry }}</p>
                <RouterLink v-if="tab === '可使用'" to="/search" class="button">去使用</RouterLink>
              </div>
            </article>
          </div>
          <PageState
            v-if="!(data.coupons || []).some((item: any) => item.status === tab)"
            title="暂无优惠券"
            ><RouterLink to="/coupons" class="button">去领券</RouterLink></PageState
          ></template
        >
        <template v-else-if="section === 'favorites'"
          ><div class="product-grid favorite-grid">
            <article
              v-for="item in (data.products || []).filter((p: any) =>
                data.favorites?.includes(p.spuId),
              )"
              :key="item.spuId"
              class="product-card"
            >
              <RouterLink :to="`/products/${item.spuId}`"
                ><ProductImage :src="item.mainImgUrl" :alt="item.name" />
                <div class="product-card-body">
                  <h2>{{ item.name }}</h2>
                  <strong class="price">{{ money(item.priceFee) }}</strong>
                </div></RouterLink
              ><button
                class="button icon-action favorite-action favorite-remove"
                aria-label="取消收藏"
                aria-pressed="true"
                :disabled="saving"
                @click="update('favorites', { id: item.spuId, selected: false }, '已取消收藏')"
              >
                <ShopIcon name="heart" />
              </button>
            </article>
          </div>
          <PageState v-if="!data.favorites?.length" title="还没有收藏的商品"
            ><RouterLink to="/" class="button">去逛逛</RouterLink></PageState
          ></template
        >
        <template v-else-if="section === 'reviews'"
          ><section v-if="pendingReviews.length" class="trade-section">
            <h2>待评价商品</h2>
            <div
              v-for="entry in pendingReviews"
              :key="entry.item.orderItemId"
              class="review-pending"
            >
              <span>{{ entry.item.spuName }}</span><RouterLink
                :to="`/orders/${entry.orderId}/review?item=${entry.item.orderItemId}`"
                class="button"
                >去评价</RouterLink
              >
            </div>
          </section>
          <article v-for="review in data.reviews || []" :key="review.id" class="trade-section">
            <div class="surface-heading">
              <h2>{{ review.product }}</h2>
              <StatusBadge :value="review.status" />
            </div>
            <p class="rating-text">评分 {{ review.rating }} / 5</p>
            <p>{{ review.content }}</p>
            <p class="muted">{{ review.date }}</p>
            <p v-if="review.append || review.appendContent" class="review-reply">
              追加评价：{{ review.append?.content || review.appendContent }}
            </p>
            <p v-if="review.reply" class="review-reply">商家回复：{{ review.reply }}</p>
            <RouterLink
              v-if="canAppendReview(review)"
              :to="`/orders/${review.orderId}/review?append=${review.id}&item=${review.orderItemId}`"
              class="text-button"
              >追加评价</RouterLink
            >
          </article></template
        >
        <template v-else-if="section === 'messages'"
          ><div class="message-toolbar">
            <button class="button" @click="update('messages', {}, '已全部标为已读')">
              全部已读
            </button>
          </div>
          <article
            v-for="message in data.messages || []"
            :key="message.id"
            class="message-row"
            :class="{ 'message-read': message.read }"
          >
            <div>
              <h2><span v-if="!message.read" class="unread-dot" />{{ message.name }}</h2>
              <p>{{ message.content }}</p>
              <time>{{ message.date }}</time>
            </div>
            <RouterLink
              v-if="message.orderId"
              :to="`/orders/${message.orderId}/logistics`"
              class="text-button"
              >查看物流</RouterLink
            >
          </article>
          <PageState v-if="!data.messages?.length" title="暂无消息"
        /></template>
        <form
          v-else-if="section === 'security'"
          class="trade-section member-form"
          @submit.prevent="changePassword"
        >
          <h2>修改登录密码</h2>
          <label
            >当前密码<input
              v-model="security.current"
              type="password"
              autocomplete="current-password"
              required /></label
          ><label
            >新密码<input
              v-model="security.password"
              type="password"
              autocomplete="new-password"
              minlength="6"
              maxlength="20"
              required /></label
          ><label
            >确认新密码<input
              v-model="security.confirm"
              type="password"
              autocomplete="new-password"
              required /></label
          ><button class="button primary" :disabled="saving">保存密码</button>
        </form>
        <PageState v-else title="页面不存在"
          ><RouterLink to="/account" class="button">返回会员中心</RouterLink></PageState
        ></template
      >
    </section>
  </div>
  <ElDialog v-model="dialog" :title="address.addrId ? '编辑收货地址' : '新增收货地址'" width="560px"
    ><form
      class="member-form address-form"
      @submit.prevent="update('addresses', address)"
      :aria-describedby="addressError ? 'address-error' : undefined"
    >
      <p
        v-if="addressError"
        id="address-error"
        ref="addressAlert"
        class="field-error"
        role="alert"
        tabindex="-1"
      >
        {{ addressError }}
      </p>
      <label>收货人<input v-model="address.consignee" maxlength="20" required /></label
      ><label
        >手机号<input
          v-model="address.mobile"
          type="tel"
          pattern="1[0-9]{10}"
          maxlength="11"
          required
      /></label>
      <div class="region-fields">
        <label>省份<input v-model="address.province" required /></label
        ><label>城市<input v-model="address.city" required /></label
        ><label>区县<input v-model="address.area" required /></label>
      </div>
      <label>详细地址<textarea v-model="address.addr" rows="3" maxlength="100" required /></label
      ><label class="check-label"
        ><input
          v-model="address.isDefault"
          type="checkbox"
          :true-value="1"
          :false-value="0"
        />设为默认收货地址</label
      >
      <footer class="dialog-actions">
        <button class="button" type="button" @click="dialog = false">取消</button
        ><button class="button primary" :disabled="saving">保存地址</button>
      </footer>
    </form></ElDialog
  >
</template>
