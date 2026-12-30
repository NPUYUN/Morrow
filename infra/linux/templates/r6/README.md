# 第六轮测试的源码模板

此目录保存生成第六轮测试脚本所需的源码，不包含账号清单、环境文件、密钥、JAR、部署归档或原始运行日志。

`prepare_r6_transactions.py` 从此处读取 7 个 R5p 测试模板，生成 9 个 R6 脚本，并一同输出 5 个运行依赖。全部脚本使用 LF 换行，索引中的 SHA256 与实际写出的字节对应。干净克隆无需事先拥有 `.runtime` 的历史源码文件。

```powershell
python -B infra/linux/prepare_r6_transactions.py --check
python -B infra/linux/prepare_r6_tests.py --seal 实际第六轮构建标识
python -B infra/linux/prepare_r6_transactions.py
```

默认输出仍为 Git 忽略的 `infra/local/.runtime`。可用 `--output-dir` 指定独立生成目录。构建摘要只证明文件对应，实际部署和业务结果需另行验收。

## 依赖范围

- `cloud_r5p_users/goods/checkout/dupes/readorders/diag/export.py` 是生成器输入。
- `cloud_load_trade_recheck.py` 为基础 HTTP、业务请求及核账辅助代码。
- `cloud_r3_candidate.py`、`cloud_r4_candidate.py`、`cloud_r5_candidate.py`、`cloud_r5p_candidate.py` 为既有云端版本的验证及回退依赖。
- `paid-cancel-baseline.java.txt` 为重复取消 MySQL 回归使用的旧版源码测试材料。它不参与生产编译，用于保留对照语义，不能被解释为本地一定复现死锁。

旧 candidate helper 保留既有主机、部署根目录和 TEST 模式约束。`deploy_r6_update.py` 仅用于既有课程主机，还需要该主机私有的 R5 基础发布目录、R5p 增量归档、覆盖配置和前一版本 JAR。Git 中没有这些运行状态，也不应上传账号和私有配置。全新主机请走 `ECS-TEST.md` 的完整安装流程。

## 本地取消 MySQL 专项

Windows 上准备好 JDK 17、MySQL 8 的原生工具和 Maven。MySQL 与 Maven 命令需可由 PATH 找到，设置 JAVA_HOME 指向 JDK 17。运行器只启动一个绑定 127.0.0.1 随机端口、随机账号口令的临时 MySQL，不访问现有数据库或云端。

```powershell
$env:JAVA_HOME = 'D:/JAVA/jdk17'
python -B infra/linux/test_cancel_mysql.py
```

若本机限制 Mockito 自附加，可通过 `MORROW_TEST_JAVA_AGENT` 指定已安装的 Byte Buddy agent JAR。该路径不写入源码。

运行器调用 Maven 的 test 阶段，不重新封装现有 JAR。它使用本目录的 baseline 测试材料执行 17 项取消和互斥测试，输出最新的 `cancel-mysql-verify.json/.log` 到 `.runtime`。临时 MySQL 在完成或失败后停止，临时数据目录经归属校验后清理。

本次分发修正仅补齐源码依赖闭包，9 个核心 R6 脚本与已在云端验收的版本逐字节一致。离线克隆生成检查和本地 17 项 MySQL 回归通过。修改后的分发入口没有重新连接云端复验。
