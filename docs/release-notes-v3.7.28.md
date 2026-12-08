# GenTV TV v3.7.28 更新日志

电视版 `com.gentv.tv` · 版本 3.7.28 / code50 · 最低 Android 4.2（API 17）· 沿用正式签名证书。手机版版本不变。

## 更新内容

- 修复「软件更新」页、文件夹和菜单在部分电视上闪退的问题。Android 5.0 及以下读不到 GenTV 自带的字体，3.7.25、3.7.26 在收到新版本提示后会反复闪退；现在这些系统能正常显示自带字体，任何字体加载失败时也会改用系统字体，不再闪退。
- Android 7.1 以下的电视可以正常连接 GenTV 服务，检查更新、在线壁纸和应用图标不再因证书不受信任而失败；Android 4.2～4.4 继续启用 TLS 1.2。
- 修复 Android 5.x 上首页在壁纸或图标下载途中切到后台时闪退的问题。
- 修复 Android 5～8 上没有电视信号源服务的盒子，按遥控器信号源键或点输入源按钮时首页闪退并反复重启的问题。
- Android 4.2～4.4 打开儿童模式不再闪退（那里没有 Material 弹窗主题，改用 Holo）；Android 8.0 以下现在可以设置和验证家长密码，之前系统缺少所需算法，密码永远设不上。已设置的密码不受影响。
- 修复 Android 4.2～5.1 上遥控器静音键导致首页闪退的问题。
- 其他应用用不规范的 `market:` 链接打开 GenTV 时不再闪退。
- Android 5.0～6.0 上 GenTV 图标改用位图，不再因读不出矢量图标而在部分桌面或安装界面出错。
- 视频壁纸只启动和关闭一次；数据损坏或内存不足时，输入源图标、自定义图片和壁纸模糊不再导致闪退。
- Android 4.2～6.0 上，应用内更新、分享码安装和接收到的 APK 现在可以正常打开系统安装界面，之前下载校验完成后无法安装。
- 软件更新提醒分为四档（小红点、标准、持续、强制），由更新清单的 `updatePrompt` 决定；开机后立即弹出的提醒会等首页就绪再显示，不再被跳过一天。
- 从应用或扩展内容返回首页后，焦点回到原来的位置。
- 开机后自动恢复受保护的默认桌面，并提升桌面守护的稳定性。
- 限制横幅图和屏保的内存占用。

## 发布信息

正式签名 APK 为 5,617,526 字节，SHA-256 为 `baae028eeec65a1a0e92f96c1f034238f40ed7d45d7c0605bcee271777efd4b0`。此更新为可选更新，`forceUpdate=false`。Release 单元测试、lintRelease 和仓库检查已通过。字体修复已在 Android 5.0 模拟器上验证：3.7.26 打开控制中心即闪退，3.7.28 的控制中心和软件更新页正常并显示自带字体。在同一台模拟器上，不规范的 `market:` 链接不再导致闪退；APK 资源里矢量图标只给 Android 7.0 及以上使用。家长密码算法由单元测试对照标准向量和系统实现验证；儿童模式弹窗和静音键在 Android 4.2～5.1 上尚未实机验证。旧系统上检查更新的 HTTPS 连接和 Android 4.2 真机兼容仍待设备验证。

English summary: GenTV TV 3.7.28 (code 50) fixes crashes of the Software update page, folders and menus on Android 5.0 and older (the bundled font could not load there, and 3.7.25/3.7.26 crashed in a loop once a newer release was offered) and falls back to a system font if a font ever fails. On Android 7.0 and older it now trusts the GenTV API's certificate, no longer crashes when Home pauses during a download on Android 5.x, keeps Home from crashing in a loop when the Input key is pressed on Android 5-8 boxes without a TV input service, fixes child mode on Android 4.2-4.4 and parent PINs below Android 8, the mute key on Android 4.2-5.1, malformed market: links and the launcher icon on Android 5.0-6.0, and installs updates and received APKs on Android 4.2-6.0. It also adds four update reminder levels, restores focus after returning to Home, restores the guarded default Home after boot and bounds banner and screensaver memory. The phone companion is unchanged.
