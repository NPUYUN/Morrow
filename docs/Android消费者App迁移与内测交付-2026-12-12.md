# Android消费者App迁移与内测交付（2026-12-12）

**2026-12-13更新**：店铺公开字段适配更新后已重建APK，当前SHA-256为`40782CFC05F177AFBAD8243E89D88C06929C1DB7CB4663983469809FBCED477E`，路径为`infra/local/.runtime/regression-20261213-aa558337/android-delivery/morrow-consumer-0.1.0-debug.apk`。本次在Android14模拟器安装、正式资源启动及原生桥接2项通过；以下17项完整业务记录对应12日包。新包与本轮实际范围见[补充结果](testing/本机补充测试结果-2026-12-13.md)。

“鑫动商城”Android内测包已构建、安装并完成本机模拟器验证。独立工程`frontend/morrow-consumer-app`复用消费者Vue正式资源和真实接口，未重写第三套业务，也没有使用Vite server.url。上游uni-app来源保留在`docs/upstream`，本轮薄容器路线按用户提示词执行。

| 项目 | 实际值 |
| --- | --- |
| applicationId | `cn.morrow.consumer` |
| 版本 | `0.1.0` / versionCode `1` / debug |
| Capacitor | core/android/cli `8.7.1`，根pnpm-lock锁定 |
| Java | Android JBR21.0.8；后端继续JDK17.0.16 |
| Android工具 | Studio2025.2.1；SDK36，min24、target36，build-tools36.1.0 |
| Gradle / AGP | 8.14.3 / 8.13.0，wrapper SHA256强校验 |
| Gradle ZIP摘要 | `bd71102213493060956ec229d946beee57158dbd89d0e62b91bca0fa2c5f3531` |
| 默认API | `http://127.0.0.1:8000`，通过adb reverse；正式资源来源`https://app.morrow.local` |
| 最终APK SHA256 | `CA738AD795682BD6F1718EA0D7D0A8CDE09809FC1A37FA54A4A8C7932D0DA5FB` |
| 实测设备 | 自建`emulator-5580`，Android14/API34/x86_64，WHPX，1024MiB；无物理设备 |
| 签名 | 本机debug证书，apksigner验证v2通过；签名私钥未入仓库 |

APK绝对路径：

`D:/桌面文件/20262/互联网/Morrow/infra/local/.runtime/regression-20261212-7c6064d2/android-delivery/morrow-consumer-0.1.0-debug.apk`

## 构建与安装

```powershell
./frontend/morrow-consumer-app/build-android.ps1 -OutputDirectory '<本机交付目录>'
& 'D:/Android/SDk/platform-tools/adb.exe' -s <设备> reverse tcp:8000 tcp:8000
& 'D:/Android/SDk/platform-tools/adb.exe' -s <设备> reverse tcp:9000 tcp:9000
& 'D:/Android/SDk/platform-tools/adb.exe' -s <设备> install -r '<APK绝对路径>'
```

构建脚本仅在子进程内设置JBR/SDK及VITE_API_BASE_URL，恢复原环境与临时debug网络文件；后端Java版本不变。只构建assembleDebug，内测签名不作为上架签名。默认工具路径见脚本参数；Node22.20及以上、已锁定pnpm依赖、JBR21和SDK36须可用。wrapper使用官方distribution及摘要校验，若网络代理存在由显式本地代理转发，不关闭TLS验证。

USB真机使用上述reverse；物理手机的127地址是手机自身。局域网可用`-Gateway http://<本机RFC1918地址>:8000`构建，并使用`infra/local/scripts/android-lan-relay.py --help`按明确分配的私网地址启动8000/9000本地转发，按`MORROW_FILE_PUBLIC_ORIGIN`重新发布可访问的MinIO公共地址；已经落库存储的旧127图片地址需要逐项迁移/重新发布，不能只改网关就宣称真机可用。转发器拒绝公网/通配地址，不改防火墙。本轮未连接局域网真机，相关路径仅实现、未实机验收。

远端使用`-Gateway https://<已授权域名>`，网关CORS精确允许`https://app.morrow.local`；恶意来源预检403，本地来源预检200。正式base网络配置禁用明文；HTTP例外只在debug中为指定本地/私网主机生成，不全局忽略证书。源码未包含账号、密钥或签名密码；包检查确认consumer/production/prototype=false，无server.url、无敏感文件名。

## 已实际验证

最终SHA对应`android-acceptance.json`17项全部PASS：正式资源启动、真实密码登录、目录/搜索、规格选择与加购、收货地址及服务端运费报价、原幂等提交、深链不能伪造付款成功、TEST支付宝原状态确认、商品90元+运费5元订单快照、原单取消退款90元及完成、13个普通消费路由、真实Token刷新、Keystore密文、进程重启恢复、退出跨重启并保护私有路由。保存18张WebView截图，原生全屏安全区/键盘截图另留存。

另外最终包实际打开Android系统选图，仅选择本轮合成图片，上传经MinIO/扫描到READY后保存头像成功；键盘显示使viewport从843缩至548，状态栏/底部安全区可见。清空测试日志后真实登录/上传再核对，无accessToken/refreshToken/Authorization桥接日志字段。`android-native-extra.json`、`android-upload.json`、`android-artifact-check.json`和签名/badging日志留在本轮证据目录。

会话用Android Keystore AES-GCM密钥加密，非明文Web存储，关闭系统备份；敏感桥接日志关闭。写入串行并在登录/刷新/退出等待落盘。读桥接超时有限重试，失败有重新加载入口。返回键遵从路由栈、根页最小化；应用恢复和`morrow://payment-return`仅触发原服务查询，不读取success参数决定终态。权限仅INTERNET，选图使用系统授权，不申请广泛媒体/文件读取权限。

此前候选暴露售后父页不刷新及桥接启动问题，失败记录按候选保留；最终包另跑17项，未跨SHA累计。原售后132也在用户明确授权后恢复完成。物理设备、真实支付外跳、正式HTTPS部署及商店发布尚未执行。

工具链依据[Capacitor v8环境要求](https://capacitorjs.com/docs/v8/getting-started/environment-setup)及[v8配置](https://capacitorjs.com/docs/v8/config)核对；仓库锁定8.7.1，不跟随网站默认v9升级。业务及其余限制见[本轮测试结果](testing/本地整体测试结果-2026-12-12.md)。
