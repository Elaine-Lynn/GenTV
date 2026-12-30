# GenTV TV v3.7.39 更新日志

电视版 `com.gentv.tv` · 3.7.39 / code61 · 标准可选更新。

## 弹窗与本地化

- 电视端弹窗统一采用毛玻璃样式。应用菜单、文件夹和全屏设置页的背景虚化兼容 Android 4.2–14（API 17–34），播放视频壁纸时也能虚化背景。
- 补齐菜单、选项列表和复数提示的翻译。含默认英语在内，29 个语言和地区版本的界面文案现已齐全。

## 首页与控制中心

- 控制中心的「GenTV 设置」新增 NEW 角标，打开后消失。「壁纸与屏保」和「Gen 扩展」卡片分别显示新增壁纸和扩展的数量。
- 选择「替换为其他应用」时，列表随焦点居中滚动。在「GenTV 设置」里可以查看并恢复从首页移除的应用（#118）。
- 优化首页和壁纸画廊的滚动，减少快速切换时的掉帧。

## 软件更新

- 「GenTV 设置」新增「新版本弹窗提示」开关，默认开启。关闭后，可选更新不再自动弹窗，仍可手动检查更新（#150）。
- 服务端要求强制更新，或当前版本低于最低支持版本时，即使关闭提示也会弹窗。安装前会再次核对更新要求，避免安装已被替换的旧版本。

## 兼容性与稳定性

- 修复两种时钟布局下农历日期可能不显示的问题（#152）。
- 适配知麻 Z2 的系统安装器，修复打开 APK 时无法进入安装界面的问题（#151）。
- 修复开机时指定应用漏启动或重复启动的问题。设备解锁且首页获得焦点后，指定应用每次开机只启动一次（#149）。
- 正确识别 Gen 扩展要求的最低 Android 版本，避免将系统版本过低误报为安装包损坏（#104）。
- 在线视频壁纸和屏保视频共用 480 MiB 缓存，优先清理最久未使用的视频，保留自行导入的文件（#85）。
- 修复局域网连续上传文件时，下一次上传可能误报忙的问题。

## English summary

TV dialogs now share a frosted glass design. Background blur works across Android 4.2–14 (API 17–34), including over video wallpapers. Interface translations are complete across all 29 locales.

Control Center marks new features and shows how many wallpapers and Gen Extensions have been added. The app replacement list scrolls to keep the focused app centered. You can restore apps removed from Home in GenTV settings.

You can turn off automatic pop-ups for optional updates and still check manually. Mandatory updates take priority over this setting. Before installation, GenTV verifies that the downloaded package still matches the current update policy.

This release fixes lunar date display, APK installation on the Zhima Z2, app startup after reboot, extension compatibility messages and back-to-back file transfers over the local network. Online wallpaper and screensaver videos share a 480 MiB cache. Cleanup leaves your own imports untouched.
