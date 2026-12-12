# Linux 部署

这里部署现有十二应用及原定中间件，三站使用正式静态产物。Linux 实际启动尚未验收；Windows 本地业务结果不能替代 Linux 验收。

需要 Linux x86_64、Docker Engine/Compose v2、PowerShell 7、Python 3（安装 `infra/local/requirements.txt`）、可用镜像源及足够内存。应用采用 host 网络，仅绑定回环地址；对外访问通过自有 TLS 入口转发。与其他环境同时部署时应使用不同主机，不能只改 Compose 项目名后共用相同端口。

在 Windows 已完成构建和运行指纹核验后打包：

```powershell
python infra/linux/package-release.py --runtime infra/local/.runtime/complete-local --output infra/local/.runtime/releases/candidate-20261211
python infra/local/.runtime/releases/candidate-20261211/infra/linux/manage.py verify
```

将整个产物目录传至 `/opt/morrow/releases/<版本>`，保留 `release-manifest.json`。配置和持久化目录放在产物外，例如 `/etc/morrow/runtime.env`、`/srv/morrow/runtime`。生成配置后手动填写宿主机容器可达 IPv4；不能直接使用示例地址。生成工具不会覆盖已有文件：

```bash
pwsh -NoProfile -File infra/local/scripts/new-env.ps1 -OutputPath /etc/morrow/runtime.env
chmod 600 /etc/morrow/runtime.env
python3 infra/linux/manage.py verify
python3 infra/linux/manage.py init --env /etc/morrow/runtime.env --runtime /srv/morrow/runtime
python3 infra/linux/manage.py start --env /etc/morrow/runtime.env --runtime /srv/morrow/runtime
python3 infra/linux/manage.py status --env /etc/morrow/runtime.env --runtime /srv/morrow/runtime
python3 infra/linux/manage.py logs --env /etc/morrow/runtime.env --runtime /srv/morrow/runtime --service order
python3 infra/linux/manage.py stop --env /etc/morrow/runtime.env --runtime /srv/morrow/runtime
```

`init` 还准备独立合成管理角色及缺失的本地公开配置/协议，私有凭据写到环境文件同目录。它复用原迁移、Nacos、MinIO/ClamAV、ES、Canal、RocketMQ、Seata 初始化；新空库建表，已有库按 registry 检查摘要后增量迁移，不清库。`start` 也执行这些初始化检查，再依序启动应用并等待受保护健康读数。测试支付、短信收件箱、余额测试入账及活动事务默认关闭；仅在专用演示环境按交付记录启用。

应用升级前使用[现有加密备份流程](../backup/README.md)，将 `MORROW_COMPOSE_FILE` 指向运行目录中 mode 0600 的 `compose.resolved.json`，其项目名与环境一致。备份遍历十二数据库全部表，因此包含会员、账户、活动、兑换、入驻及恢复新增表。需要独立保存 age 私钥和备份恢复材料。

升级或回滚选择已经核验的产物路径：

```bash
python3 infra/linux/manage.py upgrade --env /etc/morrow/runtime.env --runtime /srv/morrow/runtime --release /opt/morrow/releases/new --backup-settings /etc/morrow/backup-settings
python3 infra/linux/manage.py rollback --env /etc/morrow/runtime.env --runtime /srv/morrow/runtime --release /opt/morrow/releases/compatible-previous --backup-settings /etc/morrow/backup-settings
```

操作先验证文件摘要及目标迁移声明，并成功执行现有加密备份，才切换应用。回滚只允许兼容当前迁移的代码产物，不自动撤销数据库结构；缺少迁移的旧版本会被拒绝。数据库恢复仍走隔离恢复流程并先核对金融、库存和恢复台账。停止不删除命名卷。
