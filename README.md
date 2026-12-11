# 鑫动商城 · Morrow

基于 Mall4Cloud 3.4 的互联网课程项目，2026-12-11 从后端`0874624`整合前端`581a41e`（Web0.18.0、原生消费者小程序0.4.0），直接在 Morrow 修改。已接入运营、消息/TEST取件、会员与支付基础、入驻、兑换等源码，并修复汇总、权限、缓存及交易恢复问题。Java822项、前端176项回归、44项真实整合检查及新构建的9项取消回归通过，库存自动恢复；活动/兑换/零现金等金融全链路尚未全部验收，营销成交保持关闭。查看[当前进度](docs/progress.md)、[任务清单](docs/任务清单.md)与[本轮记录](docs/testing/581a41e整合与后端修复-2026-12-11.md)。交付范围为消费者Web/小程序/App、商家和平台Web。

## 开始开发

Node 22.20+，pnpm 11.25.0。

```powershell
pnpm install --frozen-lockfile
pnpm dev:consumer
```

在仓库根目录执行。消费者、商家、平台分别通过`pnpm dev:consumer`、`pnpm dev:merchant`、`pnpm dev:platform`启动，端口为5180/5181/5182。代理默认请求本机8000网关；后端及本机私有配置按[运行说明](infra/local/README.md)初始化。共享兼容入口在`frontend/morrow-web`单独运行，端口5173。

根目录提供`pnpm build`、`pnpm test`、`pnpm test:e2e`和`pnpm test:sites`。依赖使用根目录共享锁文件；浏览器首次需`pnpm --dir frontend/morrow-web exec playwright install chromium`。

## 协作入口

- [任务清单](docs/任务清单.md)：每轮完成项、待办、依赖及交接。
- [前后端接口交接](docs/api/前后端接口交接.md)：当前字段、权限、幂等与各接口的交付边界。
- [协作开发](docs/协作开发.md)：分支、提交、运行配置及提交边界。
- [当前进度](docs/progress.md) · [最新整合记录](docs/testing/581a41e整合与后端修复-2026-12-11.md) · [MyBatis-Plus技术验收](docs/testing/MyBatis-Plus兼容接入验收-2026-12-07.md) · [演示路径](docs/演示路径.md)
- [课程与项目文档](docs/README.md)

当前主工作树包含消费者地址CRUD、商家验货凭证及评价回复幂等等增量。最新前端目录仅作只读参考；其中按旧分支记载的待办不覆盖Morrow现有源码和验收记录。各轮测试、真实接口检查和夹具结果分别记录在任务清单与专项验收中。

## 目录

| 路径 | 内容 |
| --- | --- |
| `frontend/morrow-web` | 新消费者 PC 前端，Vue 3 / TypeScript / Vite / Pinia / Element Plus |
| `frontend/morrow-consumer-miniprogram` | 原生消费者小程序0.4.0，含17页与接口接入，真机发布尚未验收 |
| `frontend/mall4cloud-uniapp` | 上游 H5、微信小程序 |
| `frontend/mall4cloud-multishop` | 上游商家后台 |
| `frontend/mall4cloud-platform` | 上游平台后台 |
| `backend` | 12 个应用服务及 common/api 聚合模块 |
| `database` | 上游初始化 SQL，项目迁移在此维护 |
| `docs` | 需求、设计、接口、任务、验证和来源材料 |
| `.github` | PR 模板和消费者前端 CI |

## 当前能力

消费者 PC 已有搜索、分类导航、价格/库存筛选、排序分页、商品详情、多 SKU、登录恢复、购物车和地址管理。所有业务请求经网关，未加入应用内 Mock。Playwright 使用隔离的接口夹具验证前端契约；地址的真实HTTP及页面CRUD另外有历史本机分项记录。

结算、拆单订单、TEST支付、履约、售后和评价已有代码及本机分项验证；官方支付/退款渠道、积分券回退、完整平台仲裁、会员营销、移动渠道和课程最终交付仍未完成。MP后已重建并启动12服务，真实MySQL地址104项检查通过；本轮管理数据明确使用合成TEST订单，真实HTTP、MinIO/ClamAV、退款及评价操作另有记录。完整Seata故障注入、正式渠道及小程序真实联网未在本轮验收。

源码、锁文件、测试、CI、配置模板和共享文档提交 Git；提示词、本机配置、凭据、依赖缓存和构建产物排除。上游公开默认配置不用于本项目部署。

## 来源

固定上游 Mall4Cloud `3.4`，commit `ddbf6321b5cc05e08914817dd2ba9d03ef24104f`。保留 [LICENSE](LICENSE) 及版权，详见 [源码审计](docs/04-源码基线与差异审计.md)。课程 PDF/PPTX 保存在 `docs`，不改原件。
