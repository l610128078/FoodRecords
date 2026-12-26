# FoodRecords / 小冰箱 · 社区版 — 项目交接

> 更新：2026-12-26（小票识别测试版发布后）。每次提交重要改动、修复安全问题或发布新版时更新本文。本文是公开的工程交接，不包含密码、私钥、访问令牌、临时登录地址或个人服务器数据。

## 项目和当前版本

- 仓库：https://github.com/l610128078/FoodRecords
- 原项目：https://github.com/NielsLee/FoodRecords ，Apache License 2.0；保留原作者版权与许可，详见 LICENSE、NOTICE；APK 内也保留许可及修改声明。
- 目标：离线优先的 Android 小冰箱社区版；不替代或覆盖原作者签名的 APP。
- 当前已发布测试版：[`v2.2.11-beta.2`](https://github.com/l610128078/FoodRecords/releases/tag/v2.2.11-beta.2)，GitHub 标记 prerelease，不是正式稳定版。
- APK：[FoodRecords-2.2.11-beta.2.apk](https://github.com/l610128078/FoodRecords/releases/download/v2.2.11-beta.2/FoodRecords-2.2.11-beta.2.apk)，61,397,361 bytes（随包内置 OCR 模型）。
- SHA-256：`c1f53ee5428d2f27f512a5ee49f92f0c0cbab78edf81fba0abc0ce6091385f02`。
- Android `applicationId`：`io.github.l610128078.foodrecords`；debug 独立 `.debug`；minSdk 26、target/compileSdk 36；当前 versionCode 26。
- 长期签名证书 SHA-256（公钥指纹）：`9c8c050ca09739f46acbb4a1f410f1879fbc8753647548eefa5e5e06395beb35`。私钥与恢复口令由所有者私下备份，文件名 `FoodRecords-Release.p12` 和 `FoodRecords-Recovery.txt`（不得提交仓库或公开分享）。后续升级必须使用同一证书和递增 versionCode。签名流程详见 `docs/release-signing.md`。
- 原版用户保留原版安装和 CSV 备份；安装社区版后导入，不要为了签名冲突卸载原 APP。

## 分支和审核状态

| 范围 | 版本/提交 | 状态 |
|---|---|---|
| 首版离线功能、发布安全修复 | PR #1；审查候选 `b70795e72974355d71d93c27272c889eba0b357f`；发布源码 `63efe7f8cc6d6b3ca64379587b793b28c7de0e61`，tree `ddb2415cecb9866510b5cdf1182e9fe64f287cba` | 主支合并、已发布 |
| 家庭共享服务端 | `dev/family-backend`，候选 `371b95c9cc5bc0ce310b255f5c3af95687945673` | 独立复验 9 项 HTTP 测试及 Gunicorn smoke 通过；仅允许集成审查，未生产部署 |
| Android 家庭共享 | `dev/family-android`，候选 `d2c83d593826f0ebdba549d435e72d1fec8e12bf` | 独立 Android CI 和实际 Android emulator 10 项 SQLite/Keystore 测试通过；等待与小票/目录合并复验和真实 HTTPS |
| 小票拍照录入 | PR #3；审查提交 `72f2023073c18b4b9cd076c13d688df0f907e84d`；集成候选 `9fce9d58c03c0817a67c9f2664743a624ec0b3b8`；发布源码 `29e490efd649fb84f680b0340ec29cfd0009a721` | beta.2 已发布，物理手机 OCR 待测试 |
| 食材保存参考目录 | `dev/food-catalog-android` 候选 `8817d96641157b47233264779545e54339554a9c`；后端目录候选 `ee98babd9fbd45997b7cca500fe68c73812923dd` | 105 条带政府来源的参考数据，Android 6 项及后端 15 项测试通过；等待合并复验，只允许经审核的随包参考参与提醒 |
| 签名 APK 上传临时分支 | `release/v2.2.11-beta.1-staging`，`5a837fef98514cc038810e5359e39fd4b3ea9569`；`release/v2.2.11-beta.2-staging`，`46c737f2fba212e9b19ab6a35354cbad79b5a755` | 一次性上传流程已完成；二进制分块不合入 main |

候选分支可能有后续提交；开始工作先查询真实 HEAD，确认树、版本、主支、CI 与审查结果，不直接使用旧 SHA 发布。多人开发分支隔离，统一审查反馈由对应开发者修正，再复验确切提交。新版本通过审查及测试后走 PR 正常合并并由审查者发布；不跳过主支保护或混入未验证功能。

## 已实现与后续

- 离线：扫码商品条码及本地商品名称记忆；临期通知按日历日期及条目去重；GitHub 手动检查更新支持测试版筛选；GBK CSV 导入整批校验、事务写入、重复拒绝；移除原版联网诊断统计。
- 联网读取：手动检查 GitHub 更新；只识别匹配版本名称的已公开、已上传非空社区 APK。内置 OCR SDK 可能发送使用或性能指标（已披露），识别输入输出在设备端处理，应用无上传小票图片或全文的功能。
- 家庭云同步尚未正式发布：独立数据库和可选连接，个人库存默认不上传，元数据/数量同步，不同步照片；后端候选为 Python WSGI/Gunicorn + SQLite WAL、短期单次邀请、限定家庭授权、可撤销凭证、幂等日志和冲突/墓碑。实际 HTTPS 域名、TLS、资源容量核对、两客户端真实验证和备份恢复流程均为部署前验收项。服务应独立低资源并仅监听环回，由专用 HTTPS 反代接入；不改动既有站点、数据库或容器。详见候选分支 `server/README.md` 和主支 `docs/cloud-sync-plan.md`。
- 食材保存参考目录尚未正式发布：内置可离线参考数据及可选只读更新，不替代食品包装上实际日期或专业安全建议。
- 小票录入 beta.2 已发布：设备端中文/英文 OCR、拍照/相册/粘贴文本、用户逐行编辑和选择、实际到期日期需确认；购买日期仅备注，取消识别不写库存，整批原子导入；不持久保存完整小票或上传图像。实机识别准确率及无 Google 服务设备兼容性仍待测。
- 已知限制：本次 beta 尚未在物理手机上安装测试，不保证所有厂商后台策略都能准点提醒。导入上限 32 MiB CSV、5 MiB/图片、5000 条；没有原版签名覆盖安装。云同步和食材参考目录尚未包含在已发布 beta.2 中；OCR 实机表现尚待用户测试。

## 构建、测试和发布验收

- Gradle Wrapper + JDK 17 + Android SDK 36 / build-tools 36.0.0，`./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease`。
- GitHub Actions Android Verification 上传独立 debug 测试包和 unsigned-release，CI 不存放发布私钥。无签名的 release APK 只作审核输入，不提供给用户安装。
- 首次 beta 已复验：5 项纯 JVM 逻辑测试独立通过；Android 全部单元测试及 Debug/Release 编译通过，CI [51964997931](https://github.com/l610128078/FoodRecords/actions/runs/51964997931)，最终 push [51965506078](https://github.com/l610128078/FoodRecords/actions/runs/51965506078)、PR [51965511207](https://github.com/l610128078/FoodRecords/actions/runs/51965511207) 均成功；未经签名 artifact 17918399568。
- 确切 artifact ZIP 摘要、包名/版本/许可、zipalign (16 KiB)、apksigner v2/v3 证书检查通过；[一次性发布工作流 51966425658](https://github.com/l610128078/FoodRecords/actions/runs/51966425658) 成功，API 验证 prerelease 非草稿、tag 指向已批准 main 源码、APK/NOTICE/LICENSE/SHA256SUMS 已上传，外部公开 APK 完整下载逐字节及 SHA256 一致。
- beta.2 已复验：9 项独立小票 parser/draft JVM 测试通过，开发 CI [51967051830](https://github.com/l610128078/FoodRecords/actions/runs/51967051830)，集成 push [51967554447](https://github.com/l610128078/FoodRecords/actions/runs/51967554447)、PR [51967596883](https://github.com/l610128078/FoodRecords/actions/runs/51967596883) 均成功；unsigned artifact 17919652414。正式签名 APK 使用相同证书。发布工作流 [51969061149](https://github.com/l610128078/FoodRecords/actions/runs/51969061149) 全部成功：校验 APK SHA/证书/身份/许可证及16 KiB zip alignment；在真实 API30 模拟器先安装并启动签名 beta.1（code25），再 `adb install -r` beta.2（code26）成功、首次安装时间及 userId 不变、启动成功且进程存活，未卸载；随后发布 prerelease（非草稿），tag 指向 main `29e490efd649fb84f680b0340ec29cfd0009a721`，4项资产齐全，外部完整 APK 下载逐字节与本地签名后的已验成品一致（SHA-256 一致）。此处只证明模拟器安装/升级/启动，不等同于物理手机 OCR 或实际用户数据迁移验证。
- 下一版本至少 versionCode 27；以匹配 tag `v<version>` 和 `FoodRecords-<version>.apk` 命名，始终验明证书、APK SHA、包名和版本，再发布；物理设备及升级测试必须明确说明是否已做。不要把 debug APK、无签名 APK 或临时签名 APK 标为正式测试发布。
