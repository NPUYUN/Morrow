# Morrow Consumer

消费者原生微信小程序，v0.2.1离线前端。采用微信开发者工具的TypeScript + Sass编译插件。Docker和后端关闭时仍可浏览商品、搜索、选择规格、收藏和操作本机购物车。

## 打开与检查

微信开发者工具打开**本目录**，项目名`Morrow Consumer`，源码根为`miniprogram/`。点击“编译”后应出现鑫动商城首页。九页已通过官方SDK自动导航和原生渲染检查（390×762，基础库2.32.3）；本轮布局修正见设计记录。真机及其他尺寸待验收。

已有本机`project.config.json`时直接使用。新协作者先复制`project.config.example.json`为`project.config.json`，再选择自己的测试号。共享模板使用`touristappid`，本机实际AppID和工具偏好不提交。

仓库根目录执行：

```powershell
pnpm install --frozen-lockfile
pnpm check:mini:consumer
```

检查页面/组件文件、JSON、资源与导航、事件处理函数、SCSS编译、严格TypeScript和7项模型/导航检查。复用根锁中的TypeScript 5.9.3、Sass；本工程无运行时npm依赖，无独立锁文件。静态检查不代替开发者工具编译或真机验收。

## CLI 开发

安装后在仓库根执行 `pnpm mini:consumer -- start`，再用 `status`、`page /pages/categories/categories`、`inspect <选择器>`、`tap <选择器>`、`capture <名称>` 和 `smoke`。使用官方 miniprogram-automator 0.13.0，仅为开发依赖，不进入小程序运行时。Windows启动依赖PowerShell 7；默认自动化端口19420。CLI路径可通过WECHAT_DEVTOOLS_CLI覆盖。详见[CLI开发说明](../../docs/微信小程序CLI开发.md)。

截图与巡检JSON位于本目录.runtime/devtools，默认忽略；本机AppID和私有配置仍不提交。页面巡检完成后返回首页。

## 页面与数据

| 页面 | 当前交互 |
| --- | --- |
| 首页 / 分类 | 四个原生底部标签、分类切换、本地商品浏览 |
| 搜索 | 关键词、分类条件、价格排序、最近搜索、收藏列表 |
| 商品详情 | 本地规格/价格/数量、缺货规格禁选、收藏、加购、直购入口 |
| 购物车 | 分店展示、勾选/全选、数量、确认移除、商品小计 |
| 我的 | 未登录状态、购物车/收藏数量、订单入口 |
| 结算 | 已选商品和小计；地址、配送和报价待接；提交按钮禁用 |
| 订单 | 状态切换与空态，暂不读取账号订单 |
| 登录 | 表单校验与离线反馈；不发送或保存密码，不创建会话 |

6件商品、18个规格、店铺、价格和可选数量均为合成示例。[素材来源](ASSETS.md)保留图片与图标出处。代码不调用wx.request、wx.login、上传或支付，不发起真实订单。商品视图模型不是v1服务端DTO，后续由适配层转换。

本地键仅使用`morrow.consumerMini.prototype.{cart,favorites,search}.v1`。购物车仅保存规格、数量和选择，价格来自本地目录；这些数据不会直接上传为真实交易，也不与Web会话混用。

接口映射和待接数据见[交接文档](../../docs/api/消费者小程序离线前端-v0.2.md)，后续页面见[任务清单](../../docs/任务清单.md)。消费者App与商家移动端另建和验收，当前原生小程序不是App安装包。

## 提交边界

提交源码、资源、类型、检查脚本、配置模板和文档。忽略实际/私有项目配置、依赖、缓存、构建产物与设计提示记录。类型文件保留腾讯MIT版权；GetApp泛型约束与[官方声明](https://github.com/wechat-miniprogram/api-typings/blob/master/types/wx/lib.wx.app.d.ts)一致。当前使用WebView渲染以适配Grid布局；基础库版本沿用本机2.32.3，未调整用户工具设置。
