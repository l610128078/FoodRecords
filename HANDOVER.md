# FoodRecords / 小冰箱 · 社区版 — 项目交接

> 更新：2026-12-26（首次社区测试版发布后）。每次提交重要改动、修复安全问题或发布新版时更新本文。本文是公开的工程交接，不包含密码、私钥、访问令牌、临时登录地址或个人服务器数据。

## 项目和当前版本

- 仓库：https://github.com/l610128078/FoodRecords
- 原项目：https://github.com/NielsLee/FoodRecords ，Apache License 2.0；保留原作者版权与许可，详见 LICENSE、NOTICE；APK 内也保留许可及修改声明。
- 目标：离线优先的 Android 小冰箱社区版；不替代或覆盖原作者签名的 APP。
- 当前已发布测试版：[`v2.2.11-beta.1`](https://github.com/l610128078/FoodRecords/releases/tag/v2.2.11-beta.1)，GitHub 标记 prerelease，不是正式稳定版。
- APK：[FoodRecords-2.2.11-beta.1.apk](https://github.com/l610128078/FoodRecords/releases/download/v2.2.11-beta.1/FoodRecords-2.2.11-beta.1.apk)，17,476,073 bytes。
- SHA-256：`40226da8273f95c546f56e9a9c269931cee427479d57e6608e9b55d48f285acc`。
- Android `applicationId`：`io.github.l610128078.foodrecords`；debug 独立 `.debug`；minSdk 26、target/compileSdk 36；当前 versionCode 25。
- 长期签名证书 SHA-256（公钥指纹）：`9c8c050ca09739f46acbb4a1f410f1879fbc8753647548eefa5e5e06395beb35`。私钥与恢复口令由所有者私下备份，文件名 `FoodRecords-Release.p12` 和 `FoodRecords-Recovery.txt`（不得提交仓库或公开分享）。后续升级必须使用同一证书和递增 versionCode。签名流程详见 `docs/release-signing.md`。
- 原版用户保留原版安装和 CSV 备份；安装社区版后导入，不要为了签名冲突卸载原 APP。

## 分支和审核状态

| 范围 | 版本/提交 | 状态 |
|---|---|---|
| 首版离线功能、发布安全修复 | PR #1；审查候选 `b70795e72974355d71d93c27272c889eba0b357f`；发布源码 `63efe7f8cc6d6b3ca64379587b793b28c7de0e61`，tree `ddb2415cecb9866510b5cdf1182e9fe64f287cba` | 主支合并、已发布 |
| 家庭共享服务端 | `dev/family-backend`，候选 `371b95c9cc5bc0ce310b255f5c3af95687945673` | 独立复验 9 项 HTTP 测试及 Gunicorn smoke 通过；仅允许集成审查，未生产部署 |
| Android 家庭共享 | `dev/family-android`，候选 `3ce460105874efc9ad75dda7ea8ec3d8fdd1ce6f` | 复验中；等待 Android CI 与 SQLite emulator instrumentation 测试 |
| 小票拍照录入 | `dev/receipt-import`，候选 `2d4c775814fd9cd17bfd798d4681bd97c8c84534` | 开发及复验中；需验证离线中文 OCR、可编辑选择后导入、家庭库存授权及重复/无效输入 |
| 食材保存参考目录 | `dev/food-catalog-android` 候选 `7807572d92f6afa7a06002716114efa608edd8eb` | 开发及复验中；保存状态/温度和真实起始日期应由用户确认，不能替代包装实际保质期 |
| 签名 APK 上传临时分支 | `release/v2.2.11-beta.1-staging`，`5a837fef98514cc038810e5359e39fd4b3ea9569` | 一次性上传流程已完成；二进制分块不合入 main |

候选分支可能有后续提交；开始工作先查询真实 HEAD，确认树、版本、主支、CI 与审查结果，不直接使用旧 SHA 发布。多人开发分支隔离，统一审查反馈由对应开发者修正，再复验确切提交。新版本通过审查及测试后走 PR 正常合并并由审查者发布；不跳过主支保护或混入未验证功能。

## 已实现与后续

- 离线：扫码商品条码及本地商品名称记忆；临期通知按日历日期及条目去重；GitHub 手动检查更新支持测试版筛选；GBK CSV 导入整批校验、事务写入、重复拒绝；移除原版联网诊断统计。
- 联网读取：目前主支只在用户手动检查 GitHub 更新时联网；只识别匹配版本名称的已公开、已上传非空社区 APK。
- 家庭云同步尚未正式发布：独立数据库和可选连接，个人库存默认不上传，元数据/数量同步，不同步照片；后端候选为 Python WSGI/Gunicorn + SQLite WAL、短期单次邀请、限定家庭授权、可撤销凭证、幂等日志和冲突/墓碑。实际 HTTPS 域名、TLS、资源容量核对、两客户端真实验证和备份恢复流程均为部署前验收项。服务应独立低资源并仅监听环回，由专用 HTTPS 反代接入；不改动既有站点、数据库或容器。详见候选分支 `server/README.md` 和主支 `docs/cloud-sync-plan.md`。
- 食材保存参考目录尚未正式发布：内置可离线参考数据及可选只读更新，不替代食品包装上实际日期或专业安全建议。
- 小票录入尚未正式发布：设备端 OCR + 用户确认，必须允许修正、筛选和取消；不能猜测保质期，不保存小票或上传图像。
- 已知限制：本次 beta 尚未在物理手机上安装测试，不保证所有厂商后台策略都能准点提醒。导入上限 32 MiB CSV、5 MiB/图片、5000 条；没有原版签名覆盖安装。云同步和 OCR 尚未包含在已发布 beta 中。

## 构建、测试和发布验收

- Gradle Wrapper + JDK 17 + Android SDK 36 / build-tools 36.0.0，`./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease`。
- GitHub Actions Android Verification 上传独立 debug 测试包和 unsigned-release，CI 不存放发布私钥。无签名的 release APK 只作审核输入，不提供给用户安装。
- 首次 beta 已复验：5 项纯 JVM 逻辑测试独立通过；Android 全部单元测试及 Debug/Release 编译通过，CI [51964997931](https://github.com/l610128078/FoodRecords/actions/runs/51964997931)，最终 push [51965506078](https://github.com/l610128078/FoodRecords/actions/runs/51965506078)、PR [51965511207](https://github.com/l610128078/FoodRecords/actions/runs/51965511207) 均成功；未经签名 artifact 17918399568。
- 确切 artifact ZIP 摘要、包名/版本/许可、zipalign (16 KiB)、apksigner v2/v3 证书检查通过；[一次性发布工作流 51966425658](https://github.com/l610128078/FoodRecords/actions/runs/51966425658) 成功，API 验证 prerelease 非草稿、tag 指向已批准 main 源码、APK/NOTICE/LICENSE/SHA256SUMS 已上传，外部公开 APK 完整下载逐字节及 SHA256 一致。
- 下一版本至少 versionCode 26；以匹配 tag `v<version>` 和 `FoodRecords-<version>.apk` 命名，始终验明证书、APK SHA、包名和版本，再发布；物理设备及升级测试必须明确说明是否已做。不要把 debug APK、无签名 APK 或临时签名 APK 标为正式测试发布。
