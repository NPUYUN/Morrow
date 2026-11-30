<script setup lang="ts">
import { merchantResources, platformResources } from '../portal/schema'
const consumerPages = [
  ['首页', '/'],
  ['商品分类', '/categories'],
  ['搜索与筛选', '/search'],
  ['商品详情', '/products/100'],
  ['店铺首页', '/shops/1'],
  ['购物车', '/cart'],
  ['结算确认', '/checkout'],
  ['收银台', '/payment/G901'],
  ['订单列表', '/orders'],
  ['订单详情', '/orders/903'],
  ['物流轨迹', '/orders/903/logistics'],
  ['申请售后', '/aftersales/apply/903'],
  ['售后记录', '/aftersales'],
  ['售后进度', '/aftersales/AS20261128001'],
  ['评价与晒单', '/orders/904/review'],
  ['会员中心', '/account'],
  ['个人资料', '/account/profile'],
  ['收货地址', '/account/addresses'],
  ['积分与签到', '/account/points'],
  ['我的优惠券', '/account/coupons'],
  ['收藏商品', '/account/favorites'],
  ['我的评价', '/account/reviews'],
  ['消息通知', '/account/messages'],
  ['账户安全', '/account/security'],
  ['限时活动', '/promotions'],
  ['活动详情', '/promotions/1'],
  ['领券中心', '/coupons'],
  ['登录', '/login'],
  ['注册', '/register'],
  ['找回密码', '/forgot-password'],
  ['开店申请', '/open-shop'],
  ['无权限', '/errors/403'],
  ['页面不存在', '/errors/404'],
  ['服务失败', '/errors/503'],
]
</script>
<template>
  <section class="prototype-directory">
    <div class="directory-heading">
      <h1>鑫动商城页面原型</h1>
      <p>查看三端页面与操作流程。数据保存在本次浏览器会话中，可随时重置。</p>
    </div>
    <section>
      <h2>消费者</h2>
      <nav>
        <RouterLink v-for="[label, path] in consumerPages" :key="path" :to="path"
          ><span>{{ label }}</span
          ><small>{{ path }}</small></RouterLink
        >
      </nav>
    </section>
    <section
      v-for="[role, title, resources] in [
        ['merchant', '商家', merchantResources],
        ['platform', '平台', platformResources],
      ] as const"
      :key="role"
    >
      <h2>{{ title }}</h2>
      <nav>
        <RouterLink :to="`/${role}`"
          ><span>工作台</span><small>/{{ role }}</small></RouterLink
        ><RouterLink :to="`/${role}/login`"
          ><span>{{ title }}登录</span><small>/{{ role }}/login</small></RouterLink
        ><RouterLink
          v-for="resource in resources"
          :key="resource.key"
          :to="`/${role}/${resource.key}`"
          ><span>{{ resource.title }}</span
          ><small>/{{ role }}/{{ resource.key }}</small></RouterLink
        ><RouterLink v-if="role === 'merchant'" to="/merchant/products/new"
          ><span>商品发布向导</span><small>/merchant/products/new</small></RouterLink
        >
      </nav>
    </section>
  </section>
</template>
