/**
 * 消费者端运营层配置（预留接口）
 *
 * 目的：把「券 / 服务承诺 / 凑单门槛 / 秒杀」这类运营内容从视图里抽出来，
 * 让后端就绪时只需要替换数据源，不必改动页面结构。
 *
 * 后端接入约定（后续实现时按此字段对齐即可）：
 * - servicePromises：商品详情页的服务保障条；返回 [] 则整条不渲染。
 * - productCoupons：商品可用券；返回 [] 则券条不渲染。
 * - cartThreshold：购物车凑单门槛；null 则不显示凑单提示。
 * - flashSale：首页秒杀；null 则不显示秒杀楼层（当前未启用）。
 *
 * 当前：原型模式使用 demo 配置以展示视觉效果；正式模式全部为空，
 * 等后端接口就绪后在此处接入，视图会自动隐藏/显示对应模块。
 */
import { prototypeMode } from '../lib/mode'

export interface ServicePromise {
  label: string
  /** 复用 ShopIcon 的图标名 */
  icon: string
}

export interface ProductCoupon {
  id: string
  label: string
  /** 面额（分） */
  amount: number
  /** 使用门槛（分），0 表示无门槛 */
  threshold: number
}

export interface CartThreshold {
  /** 门槛金额（分） */
  amount: number
  /** 达标可减金额（分） */
  discount: number
}

export interface FlashSale {
  endsAt: string
  spuIds: string[]
}

export interface ConsumerPromotions {
  servicePromises: ServicePromise[]
  productCoupons: ProductCoupon[]
  cartThreshold: CartThreshold | null
  flashSale: FlashSale | null
}

const empty: ConsumerPromotions = {
  servicePromises: [],
  productCoupons: [],
  cartThreshold: null,
  flashSale: null,
}

/** 仅用于原型演示；正式环境不应出现这些写死的权益 */
const demo: ConsumerPromotions = {
  servicePromises: [
    { label: '满 99 元包邮', icon: 'truck' },
    { label: '7 天无理由退换', icon: 'return' },
    { label: '支持开具发票', icon: 'check' },
    { label: '7×12 在线客服', icon: 'service' },
  ],
  productCoupons: [
    { id: 'demo-c1', label: '满 199 减 20', amount: 2000, threshold: 19900 },
    { id: 'demo-c2', label: '无门槛 10 元', amount: 1000, threshold: 0 },
  ],
  cartThreshold: { amount: 199900, discount: 10000 },
  flashSale: null,
}

export const consumerPromotions: ConsumerPromotions = prototypeMode ? demo : empty

/** 分转元，保留两位；用于券面额与凑单差额 */
export function fen(value: number): string {
  return (value / 100).toFixed(2).replace(/\.00$/, '')
}
