# Trove

**Trove** 是基于 **Kotlin Multiplatform** 的现代化跨平台应用商店，支持 **Android** 与 **Desktop (JVM)**。采用 **miuix** 设计语言，拥有流畅优雅的视觉交互，聚合多家主流应用源。

当前版本 **4.0.1（252）**。[更新日志](.github/release-notes/v4.0.1.md)

>
[![Kotlin](https://img.shields.io/badge/Kotlin-2.4.21-blue.svg?logo=kotlin)](https://kotlinlang.org)
[![Compose Multiplatform](https://img.shields.io/badge/Compose%20Multiplatform-1.13.0-blue?logo=jetpackcompose)](https://github.com/JetBrains/compose-multiplatform)
[![miuix](https://img.shields.io/badge/UI-miuix-FF6900.svg)](https://github.com/compose-miuix-ui/miuix)
[![Platform](https://img.shields.io/badge/Platform-Android%20%7C%20Desktop-green.svg)](https://github.com/BeiChen-CN/Trove)
[![Android Min SDK](<https://img.shields.io/badge/Android-8.0%2B%20(API%2026%2B)-brightgreen.svg?logo=android>)](https://android.com)
[![JDK](https://img.shields.io/badge/JDK-21-orange.svg?logo=openjdk)](https://openjdk.org)
[![License: GPL-3.0-or-later](https://img.shields.io/badge/License-GPL--3.0--or--later-blue.svg)](LICENSE)

---

## 更多项目推荐

- **[声笺 (CallJot)](https://github.com/BeiChen-CN/CallJot)** - 适用于 Windows 11 的微信通话录音、波形回听和本地 Whisper 转写工具，基于 WinUI 3 与 .NET 10。
- **[Stellarc](https://github.com/BeiChen-CN/Stellarc)** - 一款基于 Electron 开发的轻量、炫酷且功能强大的课堂点名与评价工具，专为老师设计，让课堂互动更公平、更有趣。

---

> [!IMPORTANT]
>
> ### 免责与分发来源声明
>
> 1. **零中转服务器**：本应用是一个**纯客户端工具**，本项目**不设立、不运营、不持有任何用于存储、托管或分发第三方应用安装包的服务器**。
> 2. **数据源直连**：应用内展示的所有应用信息、元数据、图标截图、评论以及 APK 安装包 / 增量差分补丁，**全部直接源自对应应用源**。
> 3. **原包与安全**：客户端不对提供的任何应用进行二次打包、注入或篡改；增量更新（差分补丁）均在用户本地与已安装的原版 APK 完成合成。
> 4. **版权与合规**：所有应用、图标、商标等的版权均归各自原厂商/开发者所有。用户需自行判断应用的合法性，并遵守应用源的服务条款与版权规范。

---

## 目录

- [Trove](#trove)
  - [更多项目推荐](#更多项目推荐)
  - [目录](#目录)
  - [特性概览](#特性概览)
  - [支持的应用源](#支持的应用源)
  - [安装方式与安装器](#安装方式与安装器)
  - [编译与开发](#编译与开发)
    - [环境要求](#环境要求)
    - [常用命令](#常用命令)
      - [Desktop 端](#desktop-端)
      - [Android 端](#android-端)
  - [运行要求](#运行要求)
  - [开源引用](#开源引用)
  - [开源许可证](#开源许可证)
  - [免责声明](#免责声明)

---

## 特性概览

- **聚合更新**：可选择参与来源、调整来源优先级、是否包含测试版及单来源检查超时，并为应用固定更新来源；支持检查进度、取消与仅重试失败来源。下载跟随实际来源，GitHub / GitLab 需先关联仓库。
- **更新列表多选**：在更新页长按任一条目进入多选，点按条目增减选择。底部操作条可批量更新所选应用，或只忽略所选应用的当前版本。
- **忽略更新**：Android 在「设置 → 更新 → 忽略的更新」可查看、恢复忽略项。点「添加永久忽略」后，按应用名或包名搜索已安装应用即可添加。
- **Android 后台检查更新**：在「设置 → 更新」开启后，系统约每天调度一次检查，可限制为非计费网络。通知尊重更新来源和忽略设置，点击打开可用更新。
- **4399 游戏盒**：支持搜索、详情和官网游戏链接。部分游戏需通过官方游戏盒获取，可从详情页打开官网。该来源不参与聚合更新。
- **APKPure**：支持搜索和官网详情链接。确认包名和版本的单 APK 可直接下载，XAPK 或需要访问验证时可从详情页打开官网。
- **F-Droid 镜像**：官方索引不可用时会尝试从清华或南京大学镜像获取并校验索引。手动选择高校镜像时只使用所选节点。
- **自建 F-Droid 仓库**：在「设置 → 来源与内容」输入 HTTPS 仓库地址与 SHA-256 证书指纹，也支持带指纹参数的链接。校验签名入口和索引后可启停、移除、手动同步，并选择「自建 F-Droid 仓库」搜索或检查更新。
- **安装包来源与签名**：可在详情查看来源，在更新候选中查看签名状态。F-Droid 索引提供数据时，详情同时展示仓库标注的特性和该版本声明的权限。
- **GitHub 开源发现**：分类页的 GitHub 榜单可按星标或仓库最近更新时间排序，并为可见条目查询最新正式发布的 APK。选择 GitHub 后，非计费网络下会预取首屏或下一页，缓存 5 分钟。可手动刷新。仓库发布页可手选 APK，下载前仍核对包名、版本及设备架构。
- **收藏与订阅**：在应用详情的菜单中收藏应用；「设置 → 数据与关于 → 收藏与订阅」集中查看收藏、已关联的 GitHub / GitLab 仓库，并可逐条移除。收藏随配置备份一起迁移。
- **独立评论来源**：可在设置选择「跟随应用来源」、小米、好游快爆、TapTap、应用宝、应用汇或 360 手机助手，也可在应用详情右上角的图标快捷切换，不影响下载来源和原商店的评分统计。
- **多源推荐**：推荐页采用封面渐变与应用信息卡片，右上角可切换小米、vivo、OPPO、TapTap 或好游快爆；与设置中的「推荐来源」同步，支持下拉刷新、分来源缓存与浏览位置恢复。
- **多源聚合与自由定制**：支持独立为「搜索来源」、「更新来源」以及「推荐来源」指定不同的商店源，各取所长。
- **搜索页多源同搜**：在搜索页右上角或设置中选择多个来源，同一包名合并为一条结果。打开「对比来源」可查看各来源的版本、包大小与下载状态，并进入对应详情。搜索页来源胶囊仍可快速切到单个来源。支持精确匹配与内存搜索诊断。
- **流量下载提醒**：Android 在移动数据或计费网络下开始下载前提示确认，显示应用数量和预计大小；可继续或取消；也可开启「仅非计费网络下载」，切换到计费网络时暂停并保留续传数据。
- **开源应用与仓库订阅**：支持 F-Droid、IzzyOnDroid，以及 GitHub / GitLab 公开 Release 中的 APK，关联仓库后可检查应用更新。设置页可登录 GitHub 账号，把 API 限额从匿名每小时 60 次提升到 5000 次。
- **配置导入与导出**：在「设置 → 数据与关于 → 导入与导出配置」通过 JSON 文件迁移 GitHub／GitLab 仓库绑定、APK 筛选规则、忽略更新、固定来源和搜索／更新来源选择。导入前预览新增与冲突，默认保留本机的冲突项。备份排除登录凭据。
- **切换震动反馈**：底栏与侧栏切换时提供轻触震动，重复点击当前页不触发。
- **纯客户端增量更新**：内置多套差分算法还原引擎，可用时下载补丁包并于本地合成为完整 APK，节省 70%~90% 流量。
- **全场景安装器支持**：支持系统标准 PackageInstaller、Shizuku 与 Dhizuku 免 Root 静默安装、Root 静默安装以及第三方安装器交接。
- **纯净体验与结果净化**：
  - **去除推广应用**：自动隐藏搜索结果中的广告推广。
  - **过滤快应用**：一键隐藏免安装快应用结果。
  - **过滤预约应用**：过滤尚未上线的预注册应用。
  - **优化应用名称**：智能裁剪应用名称后携带的营销副标题与推广宣传语。
- **商店链接识别与分享**：可解析小米、华为、vivo、OPPO、荣耀、三星、TapTap、豌豆荚等商店链接；启动时识别剪贴板中的分享文案，详情页可分享统一格式链接。
- **游戏 / 应用分区**：应用和游戏可分别选择小米、华为或 OPPO 来源，游戏还支持 TapTap 榜单；不同来源展示各自的分类或排行。
- **主题自定义**：支持 AMOLED 纯黑、自定义种子色、九种 Material 调色盘风格与 2021 / 2025 色彩规范。
- **设置项搜索**：设置页支持即时搜索常用开关、来源与页面入口。
- **应用语言**：Android 和 Desktop 可在设置中选择跟随系统、简体中文、台湾繁体、香港繁体或英文。
- **按需翻译**：应用介绍、更新说明、GitHub README 和发布说明默认使用 Google 翻译。可在设置中改用 Microsoft Translator 或兼容 OpenAI 的服务。点击翻译后才向所选服务发送正文，保留常见 Markdown 链接、图片、代码和换行结构。密钥保存在本机偏好设置中，未额外加密，不随设置备份导出。
- **来源代理**：在设置中填写 HTTP 或 SOCKS5 代理主机和端口，勾选需要使用代理的商店。默认关闭。切换后新请求生效，已开始的连接保持原路径。
- **诊断日志**：默认关闭。开启后仅在本机记录事件时间、模块、类型和 HTTP 状态码，可手动清空。单个文件最多 128 KiB，合计最多 1 MiB，最多保留 7 天。
- **页面离线回看**：支持缓存部分来源的应用详情及匿名访问的 GitHub 仓库 README、发布列表。页面先展示已有内容，再联网刷新；离线时可回看最多七天内的缓存。缓存最多 128 条、共 16 MiB。下载仍需联网重新取得并校验元数据。
- **历史版本回退**：接入海量应用历史库，支持按版本追溯并下载历史版本 APK，详情页与历史版本页均可直接切换版本来源。
- **下载队列**：每项显示来源、实时速度和进度。Android 启用多连接下载时，可查看各分片进度，红色标出异常分片。支持调整并发数，批量暂停、恢复或取消。
- **系统下载器**：Android 可选用系统下载器处理普通 HTTPS 单包。暂停系统任务后恢复会从头下载。需要按来源代理、专用请求头、增量补丁、分包或特殊跳转的任务继续使用内置下载器。两种方式都沿用安装前校验。
- **底栏自定义**：默认显示推荐、搜索和设置，设置始终可见。更新和下载隐藏时可从顶栏左侧打开。下载入口会显示进行中任务的进度。
- **设备指纹与机型模拟**：内置预设及自定义 `MarketProfile`（机型、Android 版本、SDK、分辨率、区域等），解决特定厂商或生态专属应用不可见问题。
- **系统生态深度优化**：支持小米 HyperOS 超级岛优化、焦点通知优化等。
- **设置分组**：一级设置包含「来源与内容」「更新」「下载与安装」「外观与交互」「数据与关于」，点击后进入对应页面。
- **跨平台一致体验**：基于 Compose Multiplatform 打造，同时支持 Android 移动端与桌面端（Windows / macOS / Linux）。

---

## 支持的应用源

| 应用源                     |    标识     | 搜索 / 详情 | 更新检查 | 增量更新 | 历史版本 |  推荐内容   | 真实评论 | 区域切换 | 过滤净化 |
| :------------------------- | :---------: | :---------: | :------: | :------: | :------: | :---------: | :------: | :------: | :------: |
| **小米应用商店** (Xiaomi)  |  `xiaomi`   |     ✅      |    ✅    |    ✅    |    ❌    | ✅ (金米奖) |    ✅    |    —     |    ✅    |
| **vivo 应用商店** (vivo)   |   `vivo`    |     ✅      |    ✅    |    ✅    |    ❌    | ✅ (极光奖) |    ❌    |    —     |    ✅    |
| **OPPO 软件商店** (OPPO)   |   `oppo`    |     ✅      |    ✅    |    ✅    |    ❌    | ✅ (至美奖) |    ✅    |    ✅    |    ✅    |
| **TapTap**                 |  `taptap`   |     ✅      |    ✅    |    ✅    |    ❌    | ✅ (推荐流) |    ✅    |    —     |    —     |
| **华为应用市场** (Huawei)  |  `huawei`   |     ✅      |    ✅    |    ❌    |    ❌    |     ❌      |    ❌    |    —     |    ✅    |
| **联想应用商店** (Lenovo)  |  `lenovo`   |     ✅      |    ✅    |    ❌    |    ❌    |     ❌      |    ❌    |    —     |    —     |
| **努比亚应用中心** (Nubia) |   `nubia`   |     ✅      |    ✅    |    ❌    |    ❌    |     ❌      |    ❌    |    —     |    —     |
| **荣耀应用市场** (Honor)   |   `honor`   |     ✅      |    ✅    |    ✅    |    ❌    |     ❌      |    ❌    |    —     |    ✅    |
| **三星应用商店** (Samsung) |  `samsung`  |     ✅      |    ✅    |    ❌    |    ❌    |     ❌      |    ❌    |    ✅    |    —     |
| **豌豆荚** (Wandoujia)     | `wandoujia` |     ✅      |    ✅    |    ❌    |    ✅    |     ❌      |    ❌    |    —     |    —     |
| **7723 游戏盒** (7723)      |   `7723`    |     ✅      |   ✅\*   |    ❌    |    ❌    |     ❌      |    ❌    |    —     |    —     |
| **4399 游戏盒**            |   `4399`    |     ✅      |    ❌    |    ❌    |    ❌    |     ❌      |    ❌    |    —     |    —     |
| **好游快爆** (Kuaibao)     | `kuaibao`   |     ✅      |   ✅\*   |    ❌    |    ❌    | ✅ (推荐流) |    ✅    |    —     |    —     |
| **应用汇** (AppChina)      | `appchina`  |     ✅      | ✅\*\*\*\*\* |    ❌    |    ✅    |     ❌      |    ✅    |    —     |    —     |
| **F-Droid**                |  `fdroid`   |     ✅      |  ✅\*\*  |    ❌    |    ✅    |     ❌      |    ❌    |    —     |    —     |
| **F-Droid（清华镜像）**    | `fdroid_tuna` |   镜像设置 |  ✅\*\*  |    ❌    |    ✅    |     ❌      |    ❌    |    —     |    —     |
| **应用宝** (Tencent)      |  `tencent`  |     ✅      |    ✅    |    ❌    |    ❌    |     ❌      |    ✅    |    —     |    —     |
| **酷安** (CoolApk)         |  `coolapk`  |     ✅      |    ✅    |    ❌    |    ❌    |     ❌      |    ❌    |    —     |    —     |
| **IzzyOnDroid**            | `izzyondroid` |   ✅      |    ✅    |    ❌    |    ✅    |     ❌      |    ❌    |    —     |    —     |
| **GitHub**                 |  `github`   |     ✅      |   ✅\*\*\* |   ❌   |    ❌    |     ❌      |    ❌    |    —     |    —     |
| **GitLab**                 |  `gitlab`   |     ✅      |   ✅\*\*\* |   ❌   |    ❌    |     ❌      |    ❌    |    —     |    —     |
| **LSPosed 模块仓库**       |  `lsposed`  |     ✅      |   ✅\*\*\*\* |  ❌   |    ❌    |     ❌      |    ❌    |    —     |    —     |
| **360 手机助手** (360)     |   `360`     |     ✅      |   ✅\*   |    ❌    |    ❌    |     ❌      |    ✅    |    —     |    —     |
| **手机乐园** (Shouji)      |  `shouji`   |     ✅      |   ✅\*   |    ❌    |    ❌    |     ❌      |    ❌    |    —     |    —     |
| **HAIS 应用存档**          |   `hais`    |     ✅      |   ✅\*   |    ❌    |    ✅    |     ❌      |    ❌    |    —     |    —     |
| **Google Play**            |  `google`   |     ✅      |    ✅    |    ❌    |    ✅    |     ❌      |    ❌    |    —     |    —     |
| **Aptoide**                |  `aptoide`  |     ✅      |    ❌    |    ❌    |    ❌    |     ❌      |    ❌    |    —     |    —     |
| **APKPure**                |  `apkpure`  | 网页来源，受站点访问验证影响 | ❌ | ❌ | ❌ | ❌ | ❌ | — | — |
| **葫芦侠** (Huluxia)       |  `huluxia`  |     ✅      |    ❌    |    ❌    |    ❌    |     ❌      |    ❌    |    —     |    —     |
| **虫虫助手** (Ccplay)      |  `ccplay`   |     ✅      |    ❌    |    ❌    |    ❌    |     ❌      |    ❌    |    —     |    —     |
| **光环助手** (Ghzs)        |   `ghzs`    |     ✅      |    ❌    |    ❌    |    ❌    |     ❌      |    ❌    |    —     |    —     |

---

## 安装方式与安装器

1. **标准安装 (Standard)**：
   - 调用系统原生 `PackageInstaller` 确认界面。
   - 兼容性最佳，无需任何特殊权限，开箱即用。
2. **Shizuku 静默安装 (Shizuku)**：
   - 借助 [Shizuku](https://shizuku.rikka.app/) 服务在免 Root 情况下获取系统级安装权限。
   - 无需手动点击系统安装弹窗，后台静默无感完成更新与安装。
3. **Root 静默安装 (Root)**：
   - 适用于已获取 Root 权限（KernelSU / Magisk / APatch）的设备。
   - 直接通过底层特权指令高速完成静默安装。
4. **Dhizuku 静默安装**：
   - 适用于已通过 [Dhizuku](https://github.com/iamr0s/Dhizuku) 激活设备或工作资料所有者权限的 Android 环境。
   - 在「设置 → 安装器」中选择 Dhizuku。首次使用时按 Dhizuku 提示授权 Trove。
5. **第三方包安装器 (Third-party)**：
   - 支持自定义交接给系统内其他第三方安装器或分发应用处理。

---

## 编译与开发

### 环境要求

- **JDK 21** 或更高版本
- **Android SDK**（编译 Android 客户端需要，`compileSdk = 37`, `minSdk = 26`）
- **Gradle**（推荐使用项目自带的 Gradle Wrapper）

### 常用命令

#### Desktop 端

```bash
# 快速编译检查桌面端与公共共享模块
./gradlew :app:shared:compileKotlinDesktop

# 本地直接运行桌面端客户端
./gradlew :app:desktop:run

# 打包当前操作系统格式的桌面安装包（dmg / deb / msi）
./gradlew :app:desktop:packageDistributionForCurrentOS
```

#### Android 端

```bash
# 编译 Android 共享模块
./gradlew :app:shared:compileAndroidMain

# 构建 Android Debug APK
./gradlew :app:android:assembleDebug

# 构建 Android Release APK
./gradlew :app:android:assembleRelease
```

---

## 运行要求

| 平台        | 最低要求                                   | 推荐配置                                     |
| :---------- | :----------------------------------------- | :------------------------------------------- |
| **Android** | Android 8.0 (API 26) 以上                  | Android 10+，已授权 Shizuku 或具备 Root 权限 |
| **Windows** | Windows 10 x64 / ARM64                     | 安装 JRE/JDK 21+                             |
| **macOS**   | macOS 12 Monterey 以上                     | Apple Silicon (M系列) 或 Intel x86_64        |
| **Linux**   | 主流现代发行版（Ubuntu 20.04+、Fedora 等） | 带有 X11 或 Wayland 环境                     |

---

## 开源引用

- [Compose Multiplatform](https://github.com/JetBrains/compose-multiplatform) - JetBrains 推出的声明式跨平台 UI 框架
- [miuix](https://github.com/compose-miuix-ui/miuix) - 遵循 MIUI / HyperOS 设计风格的 Compose Multiplatform UI 库
- [Ktor](https://github.com/ktorio/ktor) - 现代化异步多平台 HTTP 客户端
- [Koin](https://github.com/InsertKoinIO/koin) - 轻量级依赖注入框架
- [Coil](https://github.com/coil-kt/coil) - Kotlin Multiplatform 异步图片加载库
- [Shizuku](https://github.com/RikkaApps/Shizuku) - Android 系统级 API 免 Root 调用框架
- [HiddenApiBypass](https://github.com/LSPosed/AndroidHiddenApiBypass) - Android 非公开 API 限制绕过方案
- [HDiffPatch](https://github.com/sisong/HDiffPatch) - 高性能差分与补丁还原库
- [HyperNotification](https://github.com/xzakota/HyperNotification) - 小米澎湃焦点通知与超级岛适配支持
- [Obtainium](https://github.com/ImranR98/Obtainium) - 酷安与应用宝来源接入参考
- [gplayapi](https://gitlab.com/AuroraOSS/gplayapi) 4.0.0 - Google Play 协议客户端，采用 GPL-3.0-or-later；发行时须核对许可兼容性并提供相应许可声明和源码。


## Star History

<a href="https://www.star-history.com/?repos=beichen-cn%2Ftrove&type=date&legend=top-left">
 <picture>
   <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/chart?repos=beichen-cn/trove&type=date&theme=dark&legend=top-left" />
   <source media="(prefers-color-scheme: light)" srcset="https://api.star-history.com/chart?repos=beichen-cn/trove&type=date&legend=top-left" />
   <img alt="Star History Chart" src="https://api.star-history.com/chart?repos=beichen-cn/trove&type=date&legend=top-left" />
 </picture>
</a>

---

## 开源许可证

本项目基于 **[GNU General Public License v3.0 or later (GPL-3.0-or-later)](LICENSE)** 开源发布。

---

## 免责声明

1. **第三方数据源免责**：本项目为纯客户端聚合工具，不存储、不托管也不分发第三方应用安装包。所有应用元数据、下载链接、图标、评论等均直接来自对应第三方应用源，其可用性、安全性与合法性由对应来源负责，使用者需自行评估并遵守相关来源的服务条款及法律法规。
2. **商标与版权**：文中提及的 Xiaomi、vivo、OPPO、Honor、Huawei、Samsung、TapTap、豌豆荚、好游快爆、360 手机助手、手机乐园、HAIS、F-Droid、Google Play 等商标及产品名称，其商标权与著作权均归其合法所有者所有。
