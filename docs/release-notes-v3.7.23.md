# GenTV TV v3.7.23 更新日志

电视版 `com.gentv.tv` · 版本 3.7.23 / code45 · 最低 Android 4.2（API 17）· 沿用正式签名证书。手机版版本不变。

## 更新内容

### 友盟统计恢复

- 3.7.19 至 3.7.22 的正式包构建时没有带上友盟 AppKey，友盟统计没有上报。3.7.23 使用新的友盟 AppKey，恢复上报。
- 没有 AppKey 的构建（本地和 CI 构建）不再以空 AppKey 启动友盟；发布工具会核对正式包内带有配置的 AppKey，缺少时拒绝发布。
- 隐私说明更新为当前行为：正式版的 GenTV 使用统计和友盟统计始终开启，设置中没有关闭开关（自 3.7.21 起）。

### 友盟埋点补全

- 页面统计：每个界面进入和离开时记录页面名，友盟「页面分析」和「页面路径」有数据；原来只区分 4 个页面，现在区分 14 个。
- 功能事件：长按菜单、控制中心、顶栏、分享码、Gen 扩展、首页内容卡片、软件更新、内存清理、传文件、壁纸与屏保、儿童模式、GenTV 设置、设为默认桌面，记录各步骤的开始、成功和失败原因，可以做功能使用率和漏斗分析。
- 崩溃统计：崩溃时只记录异常类型和第一个 GenTV 代码位置，下次启动时上报；不使用友盟原生崩溃组件，安装包不因此增加约 1 MB。
- 调试包改用 `GenTV_TV_debug` 渠道，测试数据可以在友盟后台筛掉。
- 事件只包含固定标识和数量，不含应用名称、包名、分享码、链接、文件名、输入的文字或报错信息；完整清单见[电视端友盟统计事件](analytics-events.md)。发往 GenTV 自建服务端的统计不变。

## 发布信息

此更新为可选更新，`forceUpdate=false`。正式签名 APK 的大小、SHA-256 与验证结果在发布时补充。

English summary: GenTV TV 3.7.23 (code 45) restores Umeng U-App analytics with a new AppKey; release builds 3.7.19 to 3.7.22 were built without one and reported nothing. Builds without an AppKey no longer start Umeng, and the release publisher refuses an APK that lacks the configured AppKey. It also adds Umeng page tracking for 14 screens, feature events with results and failure reasons (menus, Control Center, share codes, Gen Extensions, home content cards, updates, memory cleanup, file transfer, wallpapers and screensaver, child mode, settings, default Home) and a lightweight crash record reported on the next launch; debug builds report under their own channel. Events carry fixed identifiers and counts only (see docs/analytics-events.md). The privacy notice now describes the always-on GenTV and Umeng statistics and these events. The phone app is unchanged.
