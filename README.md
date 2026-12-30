# 花哪了（HuaNaLe）· Android 个人本地记账工具

「花哪了」是一个个人自用的 Android 本地账本。一个 APK 同时打包了 **Jetpack Compose 应用 + 传统 Xposed 模块 + 系统通知监听 + 账单文件导入 + 本地中文 OCR**。不启用模块、不授予通知权限时，也可以作为普通记账 / 官方账单核对工具打开使用。

- 包名：`cn.huanale`
- 当前源码版本：`1.2.0`（versionCode `4`）
- 最低系统：Android 9（API 28），编译与目标 API 35
- 数据原则：账本数据只保存在本机；应用清单中显式移除了 `INTERNET` 与 `ACCESS_NETWORK_STATE` 权限

## 功能简介

- **五个主页面**：首页、账单、统计、核查、我的。
- **双通道自动记账（可独立开关）**：
  1. 系统通知监听（`NotificationListenerService`）：只处理微信（`com.tencent.mm`）和支付宝（`com.eg.android.AlipayGphone`）的通知，按标题与内容规则过滤支付结果。
  2. 传统 Xposed 模块（API 82，`assets/xposed_init` 指向 `cn.huanale.PaymentModule`）：在目标应用进程内同时观察公开的 Android 通知调用（`NotificationManager.notify`），以及 `DeepHook.kt` 中的支付消息路径。微信侧 hook WCDB `com.tencent.wcdb.database.SQLiteDatabase.insertWithOnConflict`，仅处理 `message` 表里来自微信支付（`gh_3dfda90e39d6`）和微信收款助手（`gh_f0a92aa7146c`）的入站消息；支付宝侧 hook `com.alipay.mobile.rome.longlinkservice.syncmodel.SyncMessage.getData`，从同步消息中提取含金额标记的文本。解析后的交易字段写入本地账本。模块不打开微信/支付宝的数据库文件做离线查询，但会在目标进程内读取上述支付相关消息写入/同步结果，因此比“只看系统通知”更深入，也更依赖目标应用内部类名与字段，版本变化可能导致失效。
- **去重与对账核查**：按摘要、通知标识、平台单号、时间窗口与商户/金额规则合并重复记录；区分退款、部分退款、跨月退款；支持导入微信/支付宝官方账单文件进行核对（新增、合并、跳过、仅官方、未对上官方）。
- **账单文件导入**：支持 UTF-8 / GB18030 CSV 和 XLSX（首个工作表）；也支持通过系统目录选择器（SAF）选定本机目录定期自动检查。不支持 PDF、加密 ZIP、旧版 XLS。
- **图片补记与本地 OCR**：手动裁剪后的付款截图用本地打包的 ML Kit 中文模型识别金额等字段，校对后保存，不调用云端 API。
- **预算、统计与小组件**：每月生活费预算与每日可用额度、月/年/周趋势与日历、商户/分类排行、周期扣费识别、大额/短时同额提醒、桌面「今日消费」小组件。
- **隐私保护**：可选生物识别应用锁（`BiometricPrompt`）、窗口 `FLAG_SECURE` 防截屏、关闭系统备份（`allowBackup=false`）、PBKDF2 + AES-256-GCM 的 `.hnl` 加密备份文件、新增支出后的悬浮分类选择器（依赖悬浮窗权限，拒绝授权则自动跳过）。

## 界面预览（模拟测试渲染）

| 首页预览 | 内页预览 |
|---|---|
| <img src="docs/verification/home.png" width="220"> | <img src="docs/verification/tab2.png" width="220"> |

> 图片来自 `docs/verification/` 下 Robolectric 模拟渲染产物，为无预置交易的样例画面。更多预览图见该目录。

## 下载与安装

已编译并签名的安装包见 **[Releases → v1.2.0](https://github.com/PamelaMarques22/HuaNaLe-android/releases/tag/v1.2.0)**：

- 文件：`HuaNaLe-1.2.0-release-signed.apk`
- 大小：65,217,592 字节（约 62.2 MiB）
- SHA-256：`3ce45d6aea86093c255a6c2486bb2da9d0415d64863198cc4f716fbf6d184b87`
- 构建环境：Gradle 8.11.1、AGP 8.9.1、Kotlin 2.0.21、JDK 20、Android SDK 35 / Build Tools 35.0.0，执行 `:app:assembleRelease` 后使用 SDK `zipalign`（16 KiB 对齐）与 `apksigner`（v3 签名方案）处理，`apksigner verify` 校验通过。

### 关于签名的重要说明

源码包**不包含原作者交付版的签名私钥**。上述 Release APK 是由本次源码重新编译后使用**本地自签名证书**签名的：

- 证书 DN：`CN=HuaNaLe Local Build, OU=Personal, O=HuaNaLe, L=Local, ST=Local, C=CN`
- 证书 SHA-256：`ab9a4b1d9970c70c61abb92c5f9e0d6e5c6ad9a2d231ae607e88c073074f2290`
- 原交付版证书 SHA-256（来自 `docs/verification/signing.txt`）：`01679ac7d492a2663f95640f47a3ab5ef564151480888db30f1c50ebe3e393d1`

因此：

1. **如果手机上已经装有原版签名或其他自签名版本的「花哪了」，不能直接覆盖安装**。卸载会删除本机账本，请务必先在应用内「我的 → 加密备份」导出 `.hnl` 文件，再卸载安装，安装后用同一口令恢复备份。
2. 想以后都能直接覆盖更新，请使用**自己固定的签名密钥**自行编译签名。
3. 同包名但不同签名的 APK 也无法直接覆盖当前这个 Release 版本。

## 权限说明（重点）

最终 APK 中声明的系统权限只有 **3 项清单权限 + 1 个应用内部自定义权限**，另外涉及通知使用权、Xposed 框架作用域、SAF 文件/目录授权和包可见性声明等需要单独说明的能力。

### 1. 清单中声明的权限

| 权限 | 类型 | 用途（对应代码） | 不授予的影响 |
|---|---|---|---|
| `android.permission.USE_BIOMETRIC` | 普通权限（安装即授予） | 生物识别「应用锁」：进入应用前验证指纹等（`MainActivity.kt` 中 `BiometricPrompt`） | 无法开启应用锁，记账与导入不受影响 |
| `android.permission.RECEIVE_BOOT_COMPLETED` | 普通权限 | 接收开机完成与应用更新广播（`Listener.kt` 中 `BOOT_COMPLETED` / `MY_PACKAGE_REPLACED`），重启或升级后尝试重新绑定通知监听 | 重启后可能需手动打开一次应用才能恢复监听 |
| `android.permission.SYSTEM_ALERT_WINDOW` | 特殊权限，需用户在「显示在其他应用上层」设置里手动授予 | **悬浮分类选择器**：新记一笔支出后，在其他应用上方弹出一次分类小窗（`Picker.kt` 的 `TYPE_APPLICATION_OVERLAY` 窗口）；首次打开应用会跳转一次系统授权页（`MainActivity.kt`） | **完全不影响其他功能**：`Picker.kt` 检测未授权时直接跳过悬浮窗，应用内仍可正常记账 |
| `cn.huanale.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` | 应用自定义权限（由 AndroidX 自动生成） | 保护应用内部的非导出动态广播接收器，防止外部应用伪造广播 | 无需用户授予，普通用户无感知 |

> 其中 `SYSTEM_ALERT_WINDOW` 是 1.2.0 代码相比旧版测试报告（1.0.1）新增的清单权限，对应新增的悬浮分类选择器功能。

### 2. 显式移除、没有申请的权限

- **主动移除**：`AndroidManifest.xml` 中使用 `tools:node="remove"` 移除了依赖库可能带入的 `android.permission.INTERNET`（联网）和 `android.permission.ACCESS_NETWORK_STATE`（读取网络状态）。已用 `aapt2 dump badging` 核验最终 APK，**确认不含这两项权限，应用本身不联网**。
- **没有申请**：通讯录（`READ_CONTACTS`）、短信（`READ_SMS`）、通话记录、录音（`RECORD_AUDIO`）、相机（`CAMERA`）、精确定位、读取/管理外部存储（`READ_EXTERNAL_STORAGE` / `MANAGE_EXTERNAL_STORAGE`）、全量应用列表（`QUERY_ALL_PACKAGES`）、安装应用、无障碍服务等权限均未声明。
- **读文件不靠存储权限**：导入账单 CSV/XLSX、选图片做 OCR、读写 `.hnl` 加密备份，全部走系统文件选择器（SAF：`OpenDocument` / `CreateDocument`），只获得你所选文件（或目录）的访问授权。

### 3. 清单之外、需要你在系统/框架中单独授权的能力

| 能力 | 授权入口 | 实际作用范围 | 风险与边界说明 |
|---|---|---|---|
| **通知使用权**（读取通知权限） | 系统设置 → 通知使用权（应用内也有跳转按钮） | 继承自 `NotificationListenerService`。系统授权层面允许读取通知栏通知；应用代码限定只处理包名为微信、支付宝的通知，并排除聊天会话、可回复会话、汇总与非支付标题的通知，项目文档称不保存通知原文 | 系统弹窗提示的范围是「所有通知」，具体限制依赖应用自身代码。可在系统设置随时关闭 |
| **Xposed / LSPosed 模块注入** | LSPosed 管理器 → 模块 → 启用并勾选作用域 | 只需勾选微信（`com.tencent.mm`）和支付宝（`com.eg.android.AlipayGphone`），**无需**勾选系统框架、系统界面或其他应用。模块在目标进程内 hook `Application.attach`、`NotificationManager.notify`，并由 `DeepHook.kt` hook 微信 WCDB `SQLiteDatabase.insertWithOnConflict`（`message` 表中的微信支付/收款助手入站消息）以及支付宝 `SyncMessage.getData` | 属于向目标应用进程注入代码，且会接触目标应用内部支付消息路径，不只是系统通知栏。支付平台有自身风控与环境检测机制，内部 hook 也可能随微信/支付宝版本失效或被检测；是否影响正常使用**未在真机充分验证**，请自行评估风险。不授予该权限，应用仍可靠通知监听/文件导入使用。LSPosed 日志只应出现 hook 计数、未识别文本长度等诊断信息，不应包含商户名、金额或原始消息正文 |
| **包可见性 `<queries>`**（非权限） | 随清单自动生效 | 清单声明允许查询 `com.tencent.mm` 和 `com.eg.android.AlipayGphone` 这两个特定包 | 不等于获取「全量应用列表」，无法借此枚举其他已安装应用 |
| **导出写入桥 `Ingest` ContentProvider**（组件暴露面） | 随清单导出（`android:exported="true"`，authority 为 `cn.huanale.ingest`） | 供 Xposed 模块把解析出的支付信息跨进程写回应用。只实现 `call()` 的 `ready` / `payment` 两个方法；校验调用方包名必须是微信或支付宝，且 `Binder.getCallingUid()` 确实对应该包 UID；`query`/`insert`/`update`/`delete` 均不执行操作（直接返回 `null` 或 `0`） | 普通无 root 应用无法伪造微信/支付宝 UID；但**拥有 Root 权限的恶意软件**仍可伪造调用写入脏数据。它只提供写入接口，不开放读取、修改已有行或删除账本数据 |
| 其他导出组件 | 随清单声明 | `Listener` 服务受系统签名权限 `BIND_NOTIFICATION_LISTENER_SERVICE` 保护，`ImportJob` 受 `BIND_JOB_SERVICE` 保护，普通第三方应用无法直接调用；`ReconnectReceiver`、`SpendingWidget` 均设为 `exported="false"` | 风险较低 |

更完整的权限与隐私分析见 **[docs/权限说明.md](docs/权限说明.md)**。

## 激活与上手

1. 安装签名 APK，打开一次「花哪了」。
2. （可选）在 LSPosed 管理器启用模块，作用域只选当前用户的微信与支付宝；在没有支付时强制停止并重新打开微信、支付宝（或重启手机后首次解锁）。
3. （可选）在「我的 → 模块与来源」点击「系统通知监听」，跳转到系统设置允许读取通知。
4. 若希望新支出弹出分类小窗，允许一次「显示在其他应用上层」权限；不授予也可以正常使用。
5. 历史账单在「核查」页通过官方 CSV / XLSX 文件导入；「补记」支持手动记账或本地图片 OCR 补记。
6. 定期在「我的 → 加密备份」生成 `.hnl` 备份文件（口令至少 8 位，忘记口令无法恢复）。

## 从源码构建

- 要求：JDK 17 或 21（本次使用 JDK 20 也已验证通过）、Android SDK Platform 35 与 Build Tools 35.0.0。
- 设置 `ANDROID_HOME` 环境变量，或在 `local.properties` 中写入 `sdk.dir=/path/to/android-sdk`（`local.properties` 已被 `.gitignore` 忽略，请勿提交）。
- 项目使用 Gradle Wrapper 8.11.1：

```sh
./gradlew :app:assembleDebug
./gradlew :app:assembleRelease
# 运行单元与 Robolectric 测试、静态检查：
./gradlew :app:testDebugUnitTest :app:lintDebug
```

输出路径：

- Debug（自动用调试证书签名）：`app/build/outputs/apk/debug/app-debug.apk`
- Release（默认未签名）：`app/build/outputs/apk/release/app-release-unsigned.apk`

自行签名 Release 的流程（将路径与密钥信息换成自己的）：

```sh
$ANDROID_HOME/build-tools/35.0.0/zipalign -f -p 16384 \
  app/build/outputs/apk/release/app-release-unsigned.apk aligned.apk
$ANDROID_HOME/build-tools/35.0.0/apksigner sign \
  --ks your-release.jks --ks-key-alias your_alias \
  --v2-signing-enabled true --v3-signing-enabled true \
  --out HuaNaLe-signed.apk aligned.apk
$ANDROID_HOME/build-tools/35.0.0/apksigner verify --verbose HuaNaLe-signed.apk
```

> 网络受限环境下，如果 Maven Central（`repo.maven.apache.org`）连接超时或 TLS 握手失败，可在用户级 `~/.gradle/init.gradle` 中配置镜像仓库（例如国内镜像），并保留 Google Maven（`https://dl.google.com/dl/android/maven2/`）与 Xposed 仓库（`https://api.xposed.info/`）。
> 请勿将签名密钥（`*.jks` / `*.keystore`）或口令提交到仓库（`.gitignore` 已默认忽略）。

## 代码结构

- `PaymentModule.kt`、`DeepHook.kt`、`Capture.kt`、`Listener.kt`：Xposed 模块入口、微信/支付宝进程内支付消息 hook、模块内通知捕获与只写桥 `Ingest`、系统通知监听服务。
- `Parse.kt`、`Statement.kt`、`Ledger.kt`：支付通知规则、官方 CSV/XLSX 解码、交易建模、去重合并、退款与异常规则。
- `Store.kt`、`Archive.kt`、`Background.kt`：SQLite 存储事务、`.hnl` 加密容器、后台目录导入 Job 与桌面小组件。
- `Picker.kt`：悬浮分类选择器（使用 `SYSTEM_ALERT_WINDOW`）。
- `MainActivity.kt`、`Screens.kt`、`Charts.kt`、`Forms.kt`：Compose 界面、生物识别锁、文件/图片导入与五个导航页面。
- `app/src/test/`：规则、Android 模拟（Robolectric）与图形渲染单元测试。

## 已知限制与免责声明

- 项目为个人本地记账工具，未在真实手机和 LSPosed 真机注入环境做充分验收；Robolectric 测试不能代替实机表现。
- 微信、支付宝的通知模板、内部消息格式与版本差异很大：若平台不发系统通知、隐藏金额、折叠通知，或内部支付消息字段变化，通知通道和 `DeepHook` 通道都可能漏记，此时请使用官方账单导入核对。
- 模块通道涉及目标应用进程注入，并读取微信/支付宝进程内的支付相关消息，存在触发平台安全机制的可能。若怀疑影响支付或账号安全，请先在 LSPosed 中禁用本模块，改用纯通知监听或手动/文件记账。
- 规则置信度分值（72～100）只是字段完整度与来源参考，不代表统计准确率。

## 项目文档

- [使用说明](docs/使用说明.md)
- [激活与兼容性](docs/激活与兼容性.md)
- [权限说明](docs/权限说明.md)
- [源码研究与许可](docs/源码研究.md)
- [测试报告（1.2.0）](docs/测试报告.md)
