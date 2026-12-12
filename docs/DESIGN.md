---
name: 鑫动商城
description: 商品与操作优先的白色商城
colors:
  brand: "#ed573e"
  action: "#bd3d26"
  action-hover: "#9f301c"
  brand-soft: "#fff1eb"
  brand-line: "#edc1b5"
  ink: "#20272e"
  muted: "#606b76"
  line: "#e1e6eb"
  page: "#f4f6f8"
  surface: "#fff"
  soft: "#f7f8fa"
  field-border: "#bdc6cf"
  error: "#b42318"
  success: "#176b42"
typography:
  body:
    fontFamily: '"Morrow UI", "Noto Sans SC", "Microsoft YaHei UI", "Microsoft YaHei", "PingFang SC", system-ui, sans-serif'
    fontSize: "14px"
    fontWeight: 400
    lineHeight: 1.6
  heading:
    fontSize: "26px"
    fontWeight: 600
    lineHeight: 1.4
  section:
    fontSize: "20px"
    fontWeight: 600
  title:
    fontSize: "16px"
    fontWeight: 600
  product-name:
    fontSize: "13px"
    fontWeight: 600
    lineHeight: 1.6
  price:
    fontSize: "18px"
    fontWeight: 600
  detail-price:
    fontSize: "34px"
    fontWeight: 600
  utility:
    fontSize: "12px"
rounded:
  xs: "6px"
  sm: "10px"
  md: "12px"
  lg: "16px"
  xl: "20px"
  hero: "24px"
  pill: "999px"
spacing:
  xs: "4px"
  sm: "8px"
  grid: "16px"
  md: "20px"
  section: "24px"
  xl: "32px"
  page-bottom: "48px"
components:
  button-primary:
    backgroundColor: "{colors.action}"
    textColor: "{colors.surface}"
    rounded: "{rounded.md}"
    padding: "8px 20px"
  button-secondary:
    backgroundColor: "{colors.surface}"
    textColor: "{colors.ink}"
    rounded: "{rounded.md}"
    padding: "8px 20px"
  input:
    backgroundColor: "{colors.surface}"
    textColor: "{colors.ink}"
    rounded: "{rounded.sm}"
    padding: "10px 12px"
  navigation:
    backgroundColor: "{colors.surface}"
    textColor: "{colors.ink}"
    padding: "10px 0"
  status-pill:
    rounded: "{rounded.pill}"
    padding: "3px 8px"
  product-card:
    backgroundColor: "{colors.surface}"
    rounded: "{rounded.lg}"
  admin-surface:
    backgroundColor: "{colors.surface}"
    rounded: "{rounded.lg}"
    padding: "24px"
---

# Design System: 鑫动商城

## Overview

商品与操作优先，白色界面承载橙红品牌。保留Shopee参考的信息组织、1200px商品容器和图片主导的网格；用户于2026-11-29明确将橙红大顶栏调整为白色顶栏，橙红集中用于品牌、价格和主操作。

消费者购物、会员和两套管理工作区共用字体、控件、状态和形状规则。设计模式为Operate，清晰的价格、规格、允许动作和任务状态优先于装饰。当前v0.4更新基于用户的页面设计评审，采纳与调整记录见[验证文档](testing/前端设计优化-v0.4.md)。

## Colors

品牌色用于标记与细顶线，操作色用于主按钮、价格、选中与焦点。两者有明确角色；不重新引入红色大面积渐变或有色阴影。浅品牌底承载选中状态，仍配合原生radio、勾选或aria状态。

页面与白色内容之间使用中性边框建立边界，不要求单靠底色差区分。错误、成功、待办与处理中有各自颜色和状态文字。禁用控件使用不透明的中性底与文字，不通过整体半透明制造粉色按钮。

## Typography

字体栈见frontmatter。Morrow UI以本机Noto Sans SC建立100—900可变字重映射，避免只匹配到Thin字重；缺少该字体时回退系统中文字体。无外部字体请求，未分发系统字体文件。实际命中字体现于本轮字体证据，不把一台机器的安装视为所有环境。

页面、区块、小标题、正文和商品标题各有职责。金额、数量与待办数字采用等宽数字；工作台待办34px。详情标题桌面26px、手机20px；手机金额28px、页面标题18px。商品卡名称保持两行与稳定高度，避免卡片因文案长短跳动。商品说明最长75ch，长ID和地址允许换行。

## Layout

消费者容器宽度为min(1200px,100%−48px)，760px以下两侧各14px。搜索顶栏保留品牌、搜索与购物车三列，手机搜索单独一行。活动区桌面264px高、1.75:1分栏，8px图片间隔；手机160px，仅显示主图。快捷入口桌面8列、手机4列两行。少量分类与商品标题同行，最多三个快捷项并保留全部分类入口；手机通过主导航、快捷入口或筛选选择分类。

商品区180px筛选栏加弹性结果区，网格5列/16px间隔；1100px以下4列，760px以下2列/10px间隔。筛选在手机展开到结果上方。导航在溢出时为轨道保留前后按钮空间，不以页面横向溢出换取可达性。

详情为最大450px图库和弹性购买区，手机单列。选规格、数量、加购保持业务顺序。购物车一店一容器，多件才补充单价；结算费用栏桌面300px并粘在顶部，手机进入正常文档流。分店留言折叠。

管理端保留218px侧栏、最大1680px主区和24px面板内边距；1100px以下侧栏195px，待办2列；手机使用焦点受控的侧栏菜单、16px面板内边距；商家工作台和两套后台的业务列表在手机使用带字段名的卡片，状态与操作可直接找到；平台工作台表格仍限制在容器内横向滚动。商家侧栏采用分组折叠，商品/交易/权限及当前分组展开。会员侧栏在手机横向滚动。登录采用最大440px居中表单，不设置空品牌大面板。

## Elevation & Depth

以1px边框为主，低强度中性阴影区分卡片、弹层和粘性汇总。shadow-xs为0 1px 3px #172b3a08；shadow-sm为0 3px 12px #172b3a08,0 1px 3px #172b3a05；shadow-md为0 10px 28px #172b3a12,0 2px 6px #172b3a08。禁止用红色发光代替层级。

只有精细指针设备上的商品卡悬停抬升3px并加深阴影。路由只做180ms进入反馈，旧页面立即退出，避免旧表单、错误或支付动作滞留。颜色和边框140ms，位移与阴影220ms；菜单打开180ms。减少动态效果时禁用过渡/动画及悬停位移，不做整页卡片交错入场。

## Shapes

使用frontmatter的形状刻度：小标签6、输入/步进器10、按钮12、商品卡16、交易面板/弹窗20、活动容器24。胶囊仅用于分类入口和状态。搜索外框14px，含1px边框与4px内边距，内部按钮9px，保持弧线协调。商品图片正方形并contain；活动图cover。头像与分享/收藏图标按钮为圆形。

## Components

- 按钮：最小40px，主加购48px；白底次按钮、深色主按钮与中性禁用态，按压下移1px。2px操作色焦点环外偏移3px，不能因悬停或动画消失。
- 输入与数量器：有清晰边界、占位和禁用状态；数量器42px，启用加减深色、禁用仍可辨。输入、校验、保存和反馈分别呈现，业务错误不隐藏在颜色中。
- 购物导航：轨道保留全部入口，溢出时出现前后按钮；到末尾禁用当前按钮，避免失焦。快捷入口统一为1.65px描边SVG和浅色底座。
- 商品卡：细边框、16px柔角、轻阴影，图片与文字有淡分隔。名称两行，价格600字重，销量/缺货为次要信息。卡片进入无交错动画。
- 商品详情：价格/原价与销量分组；规格显式选择；分享/收藏是有名称的44px图标按钮，收藏具有aria-pressed及成功/失败反馈；店铺和评价为文字链接。
- 地址：原生radio、浅色选中底和勾选徽标共同表达状态；默认标识不代替选中标识。订单地址与金额仍由业务快照/报价决定。
- 表格与状态：内部滚动、圆角外框、中性表头与悬停行。待审核/待付款等用待办色，处理中/待收货用信息色，失败/驳回用错误色，停用/过期用灰色；始终保留状态文字。
- 工作台：显示v1 Dashboard的实际队列数字；0降为中性，失败/未返回显示未知，不填假环比或假0。卡片目标与队列保持关联。
- 预览工具：仅prototype模式有32px角色条；数据状态和重置收进工具菜单，支持Escape、外部点击和焦点恢复。手机目录入口在菜单内，正常构建不含演示数据。
- 加载/错误/空态：复用PageState与静态骨架。错误给出可执行的恢复动作，不展示接口登记、验收备注、明文验证码等工程文案。演示支付、物流及寄件仍明确标识。

## Do's and Don'ts

- 让商品、金额、规格和用户任务形成层级。
- 新页面复用共享令牌、状态与控件，核对桌面/手机和键盘路径。
- 保留支付未知、丢响应恢复、权限和归属所需反馈。
- 不增加为布局辩解的标签、副标题、营销承诺和虚构统计。
- 不把每个区块包装成同一种卡片，不把所有元素变成胶囊。
- 不以字体文件名、CSS声明或原型截图代替实际字体/服务验证。
- 不把模拟付款和虚构收件信息包装成真实可执行交易。
