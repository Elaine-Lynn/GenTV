# GenTV TV v3.7.29 更新日志

电视版 `com.gentv.tv` · 版本 3.7.29 / code51 · 最低 Android 4.2（API 17）· 沿用正式签名证书。手机版版本不变。

## 更新内容

- 首页焦点移动更快、更稳：焦点动画缩短，每次按键约 0.3 秒就停稳；即将显示的横幅图会提前在后台解码，冷启动后第一次向下移动不再卡顿。
- Android 5.0 及以上接入友盟 U-APM，记录崩溃、无响应（ANR）和卡顿，以便更快定位问题；网络、内存、页面、耗电和内存泄漏监测保持关闭。Android 4.x 继续使用原有的轻量崩溃记录。[隐私说明](../PRIVACY.zh-CN.md)已写明崩溃报告包含的内容。
- 应用内更新、局域网传文件、分享码和 Gen 扩展改用同一套安装流程。安装会话和系统安装界面之间会自动互为备用，任一种打不开时改用另一种。修复 Android 4.x 上局域网收到的 APK 无法安装，以及 Android 5.0 以下页面套用壁纸背景后边距消失的问题。
- 加强 Android 4.x 兼容：
  - Android 4.2 上不再启用需要 4.3 的按键服务；桌面守护和按键映射会说明可用范围。
  - Gen 扩展在 Android 5.0 以下提示需要 5.0 或更高版本。
  - Android 4.x 和越南语改用系统字体。
  - 视频壁纸和航拍壁纸缓冲占用的内存更少。
- 打开系统设置统一走 Android 标准入口和厂商入口，打不开时不再闪退；移除 XGH-A01 的专用设置跳转。
- 最近任务键改为打开 Android 系统的最近任务界面。
- 首页顶部显示 GenTV 标识。
- 首页扩展内容随首页一起滚动，修复宫格图标显示问题；`media_grid` 模板右侧的两张卡片可以显示封面标题。

## 发布信息

正式签名 APK 为 6,193,395 字节，SHA-256 为 `4827b72eafda353ee93bc1aaf6338d4d9d64fc23b032a93f5a0cff0978892c32`。此更新为可选更新，`forceUpdate=false`。主更新清单写明最低 API 17。按服务端策略，GitHub 备用清单写最低 API 24，3.7.28 之前的旧版本只会在 Android 7.0 及以上收到这次更新。

Release 单元测试、lintRelease 和仓库检查已通过。

以下实机和模拟器验证用的都是同源码构建（版本号除外）：

- **Android 4.4.2（海思 Hi3798MV310 盒子）**：冷启动、按键导航和菜单都没有闪退。U-APM 只初始化，不加载原生崩溃库。
- **Android 5.0、6.0、9 模拟器**：都能抓到原生崩溃；Android 9 上 Java 崩溃和 ANR 也已上报。
- **Android 9 盒子（DBB3 Pro）**：慢速按键掉帧 0–0.9%，连按掉帧 0%，单帧耗时中位数约 4.5 ms。

3.7.29 正式包的完整自更新流程和 Android 4.2 真机兼容仍待验证。

English summary: GenTV TV 3.7.29 (code 51) makes focus moves faster and steadier: focus settles in about 0.3 s, and banners decode in the background before they are shown, so the first move down after a cold start no longer stalls. On Android 5.0 and later it reports crashes, ANRs and jank through Umeng U-APM, with its network, memory, page, power and leak monitors off. Android 4.x keeps the lightweight crash record, and the privacy notes list what a report contains. Updates, LAN transfers, share codes and Gen extensions now share one installer that falls back between an install session and the system install screen. This fixes LAN APK installs on Android 4.x and lost page padding below Android 5.0. Android 4.x compatibility is hardened: services that need 4.3 stay off on 4.2, Gen extensions explain that they need 5.0, system fonts are used on 4.x and in Vietnamese, and video and aerial wallpapers buffer less. Settings now open through standard and vendor entry points without crashing, the Recents key opens Android's own recents screen, the home header shows the GenTV mark, extension content scrolls with Home, and `media_grid` stacked cards can show cover captions. The phone companion is unchanged.
