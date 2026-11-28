---
name: 鑫动商城
description: 搜索与商品先行的消费者商城
colors:
  brand: "#ee4d2d"
  action: "#c6381b"
  action-hover: "#ab2f16"
  search-hover: "#a72e16"
  header-bottom: "#d34325"
  header-top: "#ca321e"
  ink: "#262626"
  muted: "#666"
  line: "#e5e7eb"
  page: "#f5f5f5"
  surface: "#fff"
  soft-surface: "#fafafa"
  sort-surface: "#eaeaea"
  image-fallback: "#f0f0f0"
  placeholder: "#737373"
  field-border: "#c9c9c9"
  button-border: "#d4d4d4"
  subtle-surface: "#fff0eb"
  subtle-border: "#e8b4a7"
  selected-surface: "#fff4f0"
  divider: "#f1f1f1"
  filter-divider: "#ddd"
  skeleton: "#e9e9e9"
  focus: "#145ea8"
  error: "#b62620"
  notice: "#b22a1e"
  success: "#15733b"
typography:
  body:
    fontFamily: '"Microsoft YaHei", "PingFang SC", "Noto Sans SC", system-ui, sans-serif'
    fontSize: "14px"
    fontWeight: 400
    lineHeight: 1.6
  heading:
    fontSize: "22px"
    fontWeight: 600
    lineHeight: 1.5
  section:
    fontSize: "18px"
    fontWeight: 500
  product-name:
    fontSize: "13px"
    fontWeight: 500
    lineHeight: 1.6
  price:
    fontSize: "18px"
    fontWeight: 500
  detail-price:
    fontSize: "32px"
    fontWeight: 500
  utility:
    fontSize: "12px"
  brand:
    fontSize: "27px"
    fontWeight: 500
    letterSpacing: "1px"
rounded:
  compact: "2px"
  control: "3px"
  login: "4px"
spacing:
  xs: "4px"
  sm: "8px"
  card: "10px"
  grid: "12px"
  md: "16px"
  lg: "20px"
  section: "24px"
  xl: "32px"
  page-bottom: "48px"
components:
  button:
    backgroundColor: "{colors.surface}"
    textColor: "{colors.ink}"
    rounded: "{rounded.control}"
    padding: "8px 20px"
  button-primary:
    backgroundColor: "{colors.action}"
    textColor: "{colors.surface}"
    rounded: "{rounded.control}"
    padding: "8px 20px"
  button-primary-hover:
    backgroundColor: "{colors.action-hover}"
    textColor: "{colors.surface}"
  button-subtle:
    backgroundColor: "{colors.subtle-surface}"
    textColor: "{colors.action}"
    rounded: "{rounded.control}"
    padding: "8px 20px"
    width: "100%"
  input:
    backgroundColor: "{colors.surface}"
    textColor: "{colors.ink}"
    rounded: "{rounded.control}"
    padding: "10px 12px"
  sku-selected:
    backgroundColor: "{colors.selected-surface}"
    textColor: "{colors.action}"
    rounded: "{rounded.compact}"
    padding: "9px 16px"
  product-card:
    backgroundColor: "{colors.surface}"
  sort-active:
    backgroundColor: "{colors.action}"
    textColor: "{colors.surface}"
    rounded: "{rounded.compact}"
    padding: "5px 18px"
---

# Design System: 鑫动商城

## Overview

沿用用户指定的 Shopee 购物布局：橙红搜索顶栏、白色商品内容、浅灰页面。搜索、价格、规格与购物车构成界面重点。品牌名称固定为“鑫动商城”，内容由业务数据驱动。

本文件记录 `frontend/morrow-web/src/styles.scss` 与当前 Vue 组件。商品图由接口提供；缺图使用“暂无图片”组件。应用没有随包交付的栅格素材，`docs/testing/screenshots` 是测试证据。

## Colors

`brand` 用于商品卡片悬停边框和页脚顶线；价格、主操作、选中项使用较深的 `action`。顶栏为 `linear-gradient(0deg, #d34325, #ca321e)`，文字为白色。

正文使用 `ink`，辅助信息使用 `muted`，分隔线使用 `line`。规格选中背景为 `selected-surface`，筛选确认和桌面登录背景为 `subtle-surface`。表单错误、全局提示和加购成功分别使用 `error`、`notice`、`success`。

## Typography

全站使用 frontmatter 中的中文系统字体栈，无自定义字体文件。Windows 渲染证据 `testing/rendered-fonts.json` 确认品牌、价格和标题实际使用 Microsoft YaHei。

正文 14px / 1.6；页面标题 22px / 1.5、600；分区标题 18px、500。商品卡标题 13px / 1.6，限制两行、固定 42px 高。价格 18px，详情价格 32px，金额与页码使用等宽数字。详情标题桌面 23px，移动端 20px；移动端页面标题 18px、详情价格 28px。顶栏品牌桌面 27px、字距 1px，移动端 22px。

## Layout

内容容器为 `min(1200px, calc(100% - 48px))`。桌面顶栏由 205px 品牌、弹性搜索、95px 购物车三列组成，间隔 30px。目录为 180px 筛选栏与弹性结果区，间隔 28px；商品五列、间隔 12px。分类区八列；活动区为 2:1 两列，首项跨两行，仅在后台有配置时显示。

在 `max-width: 1100px`，商品改为四列，筛选栏 160px，目录间隔 20px。在 `max-width: 760px`，容器两侧各留 14px；搜索移到顶栏第二行，购物车仅显示图标；商品两列、间隔 10px，分类四列，活动仅显示首项。筛选由按钮展开到结果上方。

详情桌面为最多 450px 图库与弹性购买区，间隔 42px、内边距 24px；移动端单列、间隔 24px、内边距 16px。购物车按店铺分组，汇总栏粘在视口底部并在移动端换行。桌面登录为品牌与 430px 表单两列；移动端隐藏品牌区。常用间距为 8、12、16、20、24px；主内容桌面上下留白为 24px / 48px，移动端为 18px / 32px。

## Elevation & Depth

商品卡与内容区以白底、浅灰页面和细边框分层，不使用浮起动效。阴影只出现在搜索框（`0 2px 4px #99240c26`）、登录表单（`0 6px 22px #99321012`）和购物车汇总栏（`0 -2px 8px #00000008`）。商品卡仅过渡边框颜色：`150ms ease`；减少动态效果偏好下关闭过渡和动画。

## Shapes

内容区和商品卡采用直角；排序、搜索按钮和规格按钮为 2px 圆角，常规按钮和输入框为 3px，登录表单为 4px。边框通常为 1px。商品图为正方形，默认 `object-fit: contain`；活动图使用 `cover`。

## Components

- 按钮：默认最小高度 40px、内边距 8px 20px。白底按钮悬停时边框与文字变为 `action`；主按钮悬停使用 `action-hover`。禁用态透明度为 .5，光标为 `not-allowed`。加购按钮最小高度 48px，移动端占满宽度。
- 输入框：白底、`field-border` 边框、10px 12px 内边距。搜索框采用白色外壳、3px 内边距和 64px 操作按钮；其悬停背景为 `search-hover`。所有可聚焦元素使用 3px `focus` 实线轮廓，外偏移 3px；页面提供跳到主要内容的链接。
- 排序与筛选：排序栏浅灰底，选中项深橙红底白字；分类选中项使用深橙红和 600 字重。移动端筛选按钮通过 `aria-expanded` 表达展开状态。
- 商品卡：正方形图片，内容内边距 10px，两行名称，价格与销量/缺货信息并排；悬停边框为 `brand`。缺图区域为浅灰底、32px 图标和 12px“暂无图片”。
- 规格：按钮 9px 16px 内边距、1px 边框；选中后使用 `action` 边框与文字、浅橙背景，以 `aria-pressed` 表达状态。缺货项禁用，切换规格更新价格、库存与主图。
- 状态：加载使用静态浅灰骨架；空态和错误态居中置于白色区域，最小高度 340px。错误使用 `alert` 并提供重试；普通状态和加购成功使用 `status`。数量控件沿用 Element Plus，主色与基础圆角由根变量覆盖。

## Do's and Don'ts

- 保留搜索优先、桌面筛选侧栏与图片优先的商品网格。
- 保留规格、库存、价格、校验和操作反馈所需信息。
- 不添加只用于解释布局的副标题、标签和营销描述。
- 不复制参考站品牌、营销承诺或商品图片；不以测试截图中的缺图占位作为商品素材。
