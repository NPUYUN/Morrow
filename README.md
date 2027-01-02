# 鑫动商城 · Morrow

**[复现北京演示商城](infra/display/README.md)** · 仓库内含 864 款展示商品、24 家店铺、首页轮播和精选配置、1,148 份去重图片及自动导入工具。克隆后在仓库根目录运行 `python -B infra/display/import_display.py check` 可离线校验。启动三站和后端后按说明导入，直接运行原型或只启动服务不会加载这套目录。

2026-12-30 已完成第六轮单机云端 TEST 验收。9 单及 50 单双击取消均无新增死锁或重复退款，200 单模拟付款与退款各 39,800 元并完成库存、积分核账。100 用户持续 20 分钟读取通过。

当前验收证据见[第六轮云端验收记录](docs/testing/第六轮云端验收记录-2026-12-30.md)，后续按[第七轮专项计划](docs/testing/第七轮专项验收计划-2026-12-30.md)补齐共享库存争抢、混合并发、营销退款、真实注册及持续交易写入。本轮结果限已测试范围。

## 历史交付记录

2026-12-08交付范围：消费者Web、原生微信小程序、手机App；商家与平台仅Web。小程序真实接入优先；远端8d10608已核查、待同步，详见[任务与计划](docs/testing/后端更新与后续任务-2026-12-08.md)。

2026-12-08 版本记录为 Web0.16.0 / 消费者原生小程序0.2.1。后端aeddf1a已同步（含MyBatis-Plus3.5.12），商家退款/验货凭证/回复幂等接入见[交接](docs/api/商家管理增量接入-v0.16.md)；[演示路径](docs/演示路径.md)、[微信CLI](docs/微信小程序CLI开发.md)、[本轮任务](docs/任务清单.md)。原生小程序仍离线，管理演示账号及课程剩余项按清单跟踪。

基于Mall4Cloud 3.4的互联网课程项目。消费者、商家、平台已拆为三个独立网页工程，沿用已确认的白色顶栏和橙红操作体系；后端按完整v1契约协作开发。

## 打开三个网站

Node 22.20+、pnpm 11.25.0，在仓库根目录运行：

```powershell
pnpm install --frozen-lockfile
pnpm prototype:sites
```

| 网站 | 原型地址 | 工程 |
| --- | --- | --- |
| 消费者商城 | http://127.0.0.1:5190 | frontend/morrow-consumer |
| 商家后台 | http://127.0.0.1:5191 | frontend/morrow-merchant |
| 平台后台 | http://127.0.0.1:5192 | frontend/morrow-platform |

三站按正式页面展示，不显示预览工具、角色切换或页面目录；业务入口使用各自导航。原型数据各站独立保存于浏览器会话，付款不产生真实资金操作。旧统一预览仍可用pnpm prototype:legacy在5174打开。

## 后端模式与构建

复制各工程.env.example为.env.local，填写网关地址后：

```powershell
pnpm dev:sites
pnpm build:sites
pnpm check:sites
```

后端模式分别使用5180/5181/5182，默认/api代理到本机8000网关。也可使用pnpm dev:consumer、dev:merchant或dev:platform单独启动。各站dist独立发布；身份、会话与路由分开，组件和设计规范共享。详细命令、配置、部署模板、边界及验证见[三站开发说明](docs/三站前端开发.md)。

前端 v0.15.0 历史接入记录如下。商家售后审核/逐行验货、退货地址、买家评价回复和平台评价审核已接入专用API，保留消费者地址管理、订单快照及退款结果查询。436项前端检查、26项脚本保护与三站构建/隔离通过；Java业务源码仍为a62023e，后端基线532测试通过，当前CI见PR #2。真实TEST退款与三端联动结果见[本轮验收](docs/testing/商家售后与评价接入-v0.15.md)，请求字段、权限及后端三项缺口见[接口交接](docs/api/商家售后与评价管理接入-v0.15.md)。正式短信/协议、正式支付退款渠道与移动端继续跟踪。

消费者原生微信小程序v0.2离线前端位于[工程目录](frontend/morrow-consumer-miniprogram/README.md)，可直接导入微信开发者工具。首批9页、四个底部标签及本机购物车已实现，无需Docker；新页面待用户手动编译检查，真实接口待接，测试号本机配置不提交。

界面历史：[正式页面清理](docs/testing/正式页面清理-v0.5.1.md)、[商家体验修订](docs/testing/商家体验修订-v0.7.md)、[消费者体验修订](docs/testing/消费者体验修订-v0.6.md)。

## 协作入口

- [任务清单](docs/任务清单.md) · [当前进度](docs/progress.md)
- [三站开发说明](docs/三站前端开发.md) · [三站验收](docs/testing/三站拆分验收-v0.5.md)
- [完整接口v1](docs/api/接口开发总约定-v1.md)：274操作、262模型、请求/响应/错误/权限/幂等与OpenAPI/Postman。
- [后端实施清单](docs/api/后端接口实施清单-v1.md) · [前端迁移表](docs/api/前端接口迁移-v1.md)
- [设计优化v0.4](docs/testing/前端设计优化-v0.4.md) · [协作约定](docs/协作开发.md)
- [课程与项目资料](docs/README.md)

每轮提交更新任务、接口和验证记录，并在PR通知@Zxt-NWPU。源码、根锁文件、测试、配置模板、共享文档和选定截图提交；提示词、本机配置、凭据、缓存、node_modules、dist及临时测试报告排除。

## 目录

| 路径 | 内容 |
| --- | --- |
| frontend/morrow-consumer | 独立消费者网站 |
| frontend/morrow-merchant | 独立商家网站 |
| frontend/morrow-platform | 独立平台网站 |
| frontend/morrow-web | 三站共享组件、业务页面、请求、样式、测试及旧统一预览 |
| frontend/mall4cloud-uniapp | 上游H5/微信，待适配 |
| frontend/mall4cloud-multishop、mall4cloud-platform | 保留的上游管理端基线，当前新网页开发使用morrow-*工程 |
| backend | 12个应用服务及common/api聚合模块 |
| database | 初始化SQL与后续项目迁移 |
| infra | 环境与部署模板 |
| docs | 需求、设计、接口、任务、证据与来源 |

共享Vue 3 / TypeScript / Vite / Pinia / Element Plus版本精确锁定于根pnpm-lock.yaml；三个上游工程不加入新workspace。

## 来源

固定上游Mall4Cloud 3.4，commit ddbf6321b5cc05e08914817dd2ba9d03ef24104f。保留[LICENSE](LICENSE)与版权，详见[源码审计](docs/04-源码基线与差异审计.md)。课程PDF/PPTX保留原件。

本轮[三站体验修订](docs/testing/三站体验修订-v0.8.md)与[接口交接](docs/api/三站体验接口交接-v0.8.md)记录订单绑定、文件上传、手机及后台修订与剩余联调项。

交付范围：消费者、商家各有Web、微信小程序和App，管理员仅Web。当前网页可体验，移动端工程与安装包按[多端准备](docs/多端交付与打包准备.md)推进；[本轮复查修订](docs/testing/复查修订-v0.9.md)记录六项修复。
