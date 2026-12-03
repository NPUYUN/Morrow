# Morrow Consumer

消费者原生微信小程序，基础工程v0.1.0。使用微信开发者工具的TypeScript + Sass编译插件；当前保留官方起始页，商城页面和真实接口尚未迁移。Web工程位于相邻的morrow-consumer目录。

## 导入

微信开发者工具导入**本目录**，项目名称为`Morrow Consumer`，小程序源码根为`miniprogram/`。此工程直接由开发者工具编译，不需要先生成uni-app的dist目录。

已有本机project.config.json时直接打开。新协作者先将project.config.example.json复制为project.config.json，再在开发者工具中选择自己的测试号。示例AppID为touristappid；本机实际测试号和工具偏好保存在忽略的project.config.json/project.private.config.json，不覆盖已有配置。

当前使用开发者工具2.02.2608060及基础库2.32.3完成起始页环境检查。测试号先用于本地页面开发；真机、微信身份换取商城会话、支付和发布另行验收。

## 检查

在仓库根目录安装根workspace依赖后运行：

```powershell
pnpm install --frozen-lockfile
pnpm check:mini:consumer
```

检查覆盖共享配置、页面/组件资源引用、JSON和TypeScript。编译器使用根锁中现有TypeScript 5.9.3；小程序没有独立依赖安装或锁文件，也没有运行时npm依赖。微信开发者工具负责编译.ts和.scss，CI静态通过不等于真机通过。

typings由创建工程时的微信模板提供，保留腾讯MIT版权说明。GetApp泛型补上IAnyObject约束，与[官方当前类型声明](https://github.com/wechat-miniprogram/api-typings/blob/master/types/wx/lib.wx.app.d.ts)一致，支持严格类型检查；没有启用skipLibCheck。

## 当前边界

- index与logs是起始模板页面，头像昵称不代表商城登录。
- 已移除启动时自动wx.login和登录code输出，待显式接入AUTH-013/014。
- 已移除当前基础库不识别的tagNameStyleIsolation选项；保留用户选择的基础库版本。
- 提交源代码、类型、共享配置模板及文档；忽略本机配置、miniprogram_npm、依赖、缓存和构建产物。

后续页面和接口适配按[任务清单](../../docs/任务清单.md)、[多端计划](../../docs/多端交付与打包准备.md)推进。
