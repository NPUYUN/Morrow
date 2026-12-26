import { h, type FunctionalComponent } from 'vue'
import sprite from './phosphor.svg?url'

// Keep the sprite local so the storefront works without an external CDN.
function glyph(id: string): FunctionalComponent {
  const icon: FunctionalComponent = (_, { attrs }) =>
    h(
      'svg',
      {
        viewBox: '0 0 256 256',
        width: '1em',
        fill: 'currentColor',
        'aria-hidden': 'true',
        ...attrs,
      },
      [h('use', { href: sprite + '#' + id })],
    )
  icon.inheritAttrs = false
  return icon
}
export const House = glyph('house-line') // 首页
export const Grid = glyph('squares-four') // 分类
export const Timer = glyph('timer') // 限时活动
export const Ticket = glyph('ticket') // 领券中心
export const Calendar = glyph('calendar-check') // 签到
export const StarFilled = glyph('star') // 我的收藏
export const Present = glyph('gift') // 积分兑换
export const Shop = glyph('storefront') // 店铺
export const ShoppingCart = glyph('shopping-cart') // 购物车
export const Star = glyph('bookmark-simple') // 收藏夹
export const ChatDotRound = glyph('chats') // 消息
export const ArrowUpBold = glyph('arrow-line-up') // 回顶
export const User = glyph('user-circle') // 我的
export const UserFilled = glyph('user-circle-gear') // 账户
export const Headset = glyph('headphones') // 客服/耳机
export const DeviceMobile = glyph('device-mobile') // 手机数码
export const Monitor = glyph('desktop') // 电脑办公
export const Refrigerator = glyph('washing-machine') // 家用电器
export const Watch = glyph('watch') // 穿戴
export const TShirt = glyph('t-shirt') // 服饰配饰
export const Handbag = glyph('handbag-simple') // 包袋鞋靴
export const Basketball = glyph('basketball') // 运动户外
export const MagicStick = glyph('magic-wand') // 美妆洗护
export const Bowl = glyph('bowl-food') // 厨具日用
export const Pizza = glyph('pizza') // 食品生鲜
export const Coffee = glyph('coffee') // 饮品
export const PawPrint = glyph('paw-print') // 宠物生活
export const Baby = glyph('baby') // 母婴玩具
export const Sunny = glyph('sun') // 日用
export const Refresh = glyph('arrows-clockwise') // 换一批
export const Wallet = glyph('wallet') // 待付款
export const Box = glyph('package') // 待发货
export const Van = glyph('truck') // 待收货
export const CircleCheck = glyph('check-circle') // 完成
export const ChatDotSquare = glyph('chat-centered-text') // 评价
export const RefreshLeft = glyph('arrow-u-up-left') // 退换
export const Warning = glyph('warning-circle') // 警告
export const Search = glyph('magnifying-glass') // 搜索
export const Picture = glyph('image-broken') // 图片异常
export const Filter = glyph('sliders-horizontal') // 筛选
export const ArrowRight = glyph('caret-right') // 向右
export const ArrowLeft = glyph('caret-left') // 向左
export const Close = glyph('x') // 关闭
export const Plus = glyph('plus-circle') // 新建
export const Heart = glyph('heart') // 收藏商品
export const Share = glyph('share-network') // 分享
export const Check = glyph('receipt') // 订单
export const Shield = glyph('shield-check') // 保障
export const Bag = glyph('shopping-bag-open') // 购物
export const Address = glyph('map-pin-area') // 收货地址
export const Lock = glyph('lock-key-open') // 账户安全
export const Coins = glyph('coins') // 积分
export const Card = glyph('credit-card') // 支付
export const Truck = glyph('truck-trailer') // 退货寄回
export const Review = glyph('note-pencil') // 晒单
export const Refund = glyph('currency-circle-dollar') // 退款
export const Clock = glyph('clock-countdown') // 处理中
export const Expand = glyph('corners-out') // 放大
export const Delete = glyph('trash') // 删除
export const Contact = glyph('identification-card') // 个人资料
export const Magnify = glyph('binoculars') // 浏览
export const Eye = glyph('eye') // 显示密码
export const EyeSlash = glyph('eye-slash') // 隐藏密码
