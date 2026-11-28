# 消费者 PC 前端首批范围

模式：Operate。使用场景：日常室内光线下，消费者快速检索、比较商品，选择规格并管理购物车。

## Direction contract

THESIS：遵循用户指定的 Shopee 购物布局，搜索和商品先行。品牌为鑫动商城；课程首批页面围绕浏览、选规格、登录、购物车组织。

OWN-WORLD：橙红顶栏、白色内容、浅灰页面；1200px 内容区，桌面五列结果网格，中文系统字体。价格与交易动作使用深橙红以保证可读性。

STORY：输入关键词或进入分类，按价格与库存筛选，进入商品详情选择 SKU，登录后加购。所有业务请求走网关。

FIRST VIEWPORT：顶部精简登录行，第二行品牌、大搜索框与购物车。首页有后台配置时显示轮播和分类；搜索页左侧 180px 筛选、右侧排序与图片优先的商品网格。

FORM：搜索优先的商城目录，用户于本轮明确指定参考 Shopee，按既定布局实施。code-led；seed: none (user-specified layout)。选规格时更新价格、库存和主图。

FINISH：unreviewed and undocumented is unfinished; this build ends with the finish review, the verdict, DESIGN.md, and every shipping raster carrying its provenance

## 参考与边界

2026-11-28 访问 https://shopee.sg/，浏览器观察到橙红搜索顶栏、左右分栏活动区及分类区；随后进入验证码，未继续。公开页面文本可读取搜索、活动、分类和商品价格。仅借鉴结构，不复制品牌、营销承诺和商品图片。

首批不接结算、支付、退款，也不把上游登录与购物车当作已满足完整课程规则。上游购物车接口缺库存校验、商品详情缺显式可售状态，列入后端下一阶段修复。
