<script setup lang="ts">
import { siteResources } from '@site/resources'
import { siteRole } from '../lib/site'
const consumers = [
  ['首页', '/'],
  ['商品分类', '/categories'],
  ['搜索', '/search'],
  ['商品详情', '/products/100'],
  ['店铺首页', '/shops/1'],
  ['购物车', '/cart'],
  ['确认订单', '/checkout'],
  ['收银台', '/payment/701'],
  ['订单列表', '/orders'],
  ['订单详情', '/orders/903'],
  ['物流轨迹', '/orders/903/logistics'],
  ['申请售后', '/aftersales/apply/903'],
  ['售后记录', '/aftersales'],
  ['售后进度', '/aftersales/AS20261128001'],
  ['评价晒单', '/orders/904/review'],
  ['会员中心', '/account'],
  ['个人资料', '/account/profile'],
  ['收货地址', '/account/addresses'],
  ['积分与签到', '/account/points'],
  ['我的优惠券', '/account/coupons'],
  ['我的收藏', '/account/favorites'],
  ['我的评价', '/account/reviews'],
  ['消息通知', '/account/messages'],
  ['账户安全', '/account/security'],
  ['限时活动', '/promotions'],
  ['活动详情', '/promotions/1'],
  ['领券中心', '/coupons'],
  ['登录', '/login'],
  ['注册', '/register'],
  ['找回密码', '/forgot-password'],
  ['申请开店', '/open-shop'],
  ['无权限', '/errors/403'],
  ['页面不存在', '/errors/404'],
  ['服务失败', '/errors/503'],
]
const pages =
  siteRole === 'consumer'
    ? consumers
    : [
        ['工作台', '/'],
        ['登录', '/login'],
        ...siteResources(siteRole === 'merchant' ? 'merchant' : 'platform').map((resource) => [
          resource.title,
          '/' + resource.key,
        ]),
        ...(siteRole === 'merchant'
          ? [
              ['发布商品', '/products/new'],
              ['编辑商品', '/products/1001/edit'],
            ]
          : []),
      ]
const title = siteRole === 'consumer' ? '消费者' : siteRole === 'merchant' ? '商家' : '平台'
</script>
<template>
  <section class="prototype-directory">
    <div class="directory-heading">
      <h1>{{ title }}页面目录</h1>
    </div>
    <section>
      <nav>
        <RouterLink v-for="[label, path] in pages" :key="path" :to="path"
          ><span>{{ label }}</span
          ><small>{{ path }}</small></RouterLink
        >
      </nav>
    </section>
  </section>
</template>
