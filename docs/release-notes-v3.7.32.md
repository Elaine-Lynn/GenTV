# GenTV TV v3.7.32 更新日志

电视版 `com.gentv.tv` · 3.7.32 / code54 · 标准可选更新。

- 修复部分电视无法打开「允许安装未知应用」页面时，应用内更新卡在安装按钮的问题。授权页无法打开时，软件更新、Gen 扩展和传文件到电视会尝试调用系统安装界面。
- 「壁纸与屏保」分为两个标签。屏保页支持切换样式、查看实时预览、调整启动等待时间和全屏预览。
- 新增石墨、冰川、白瓷、晨光家居四款离线翻页时钟屏保，支持四档亮度。默认等待时间为 2 分钟，沿用设备已设置的时间。
- 「传文件到电视」为每个接收文件提供独立的打开和删除按钮。收到文件后可用「清空」批量删除。
- GenTV 支持下载与校验最大 256 MiB 的 Gen 扩展 APK。

## 构建验证

- Release 构建、lintRelease 和 703 项单元测试通过。
- 正式 APK 为 7,830,226 字节，使用原正式签名。

## English summary

 This optional TV update improves installation on firmware without the unknown-app authorization page, separates wallpaper and screensaver settings, adds four offline flip clocks, adds received-file deletion, and supports extension APKs up to 256 MiB.
