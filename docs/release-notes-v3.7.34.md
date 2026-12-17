# GenTV TV v3.7.34 更新日志

电视版 `com.gentv.tv` · 3.7.34 / code56 · 标准可选更新。

- Gen 扩展的「已安装」和「可更新」列表会将焦点行滚向屏幕中部，首尾按可滚动范围停住。
- 控制中心和首页滚动时的虚化背景跟随当前壁纸。修正部分旧设备应用视频壁纸后停在静态预览、控制中心未恢复的问题。
- 支持兼容投屏扩展在首页展示实时预览和连接状态。
- 系统 DNS 无法解析 GenTV 服务时，尝试通过 HTTPS 解析或使用上次成功的地址。
- 减少首页切换时的磁盘等待，修复部分电视固件的依赖冲突造成的启动失败。

## English summary

Gen Extensions centers the focused row in scrollable Installed and Updates lists. Wallpaper blur follows the image or video shown on Home. Older devices can resume the video wallpaper and Control Center after a wallpaper change. Compatible casting extensions can show a live preview on Home. GenTV also adds DNS fallback for its service and fixes a startup crash caused by dependencies bundled in some TV firmware.
