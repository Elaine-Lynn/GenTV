# GenTV TV v3.7.21 更新日志

电视版 `com.gentv.tv` · 版本 3.7.21 / code43 · 最低 Android 4.2（API 17）· 沿用正式签名证书。手机版版本不变。

## 更新内容

### 分享码

- 内置三个预设分享码：6666 直接作为 Tivplay 播放源打开，7777、8888 打开对应的应用列表。
- 解析分享链接改为在小窗中进行，解析时显示正在读取的 GitHub 地址；成功后再进入应用列表，列表下方说明内容实时读取自用户填写的 GitHub 地址。
- 分享应用可在面板内直接下载安装；修复打开 Tivplay 播放源时的交接问题，并恢复紧凑的 Tivplay 卡片。
- 去掉分享码页「长按删除」的提示；添加页的浏览器地址改为单行，地址较长时自动缩小字号。

### 传文件到电视

- 收到的 APK 在 Android 5.0 及以上通过系统安装会话安装，不再经过部分厂商的文件安装界面；会话无法使用时退回原有方式。

### 屏保与首页

- 退出屏保由 1 秒缩短为 0.25 秒；淡出期间按下的方向键等会在回到首页后继续生效，唤醒用的那一下不会误触首页。
- 从壁纸页返回时应用行不再位移；首页内容区滚动时，边缘卡片放大不再被裁切。
- 降低壁纸、扩展及二级页面图片的内存占用，离开页面后及时释放。

### 使用统计

- 设置中移除「隐私与使用统计」页面。配置了 GenTV 服务的正式版默认开启 GenTV 使用统计和友盟统计，不再提供关闭开关。

## 发布信息

正式签名 APK 为 6,671,086 字节，SHA-256 为 `14cb6748cc96eb02117235382685f7261f67a7688ad75d80a63af1c51c42c892`，证书 SHA-256 与既有正式证书一致。此更新为可选更新，`forceUpdate=false`。正式版单元测试、lintRelease、仓库与品牌检查及 GitHub CI 通过；主服务器与 GitHub 附件的 APK 均已匿名下载，核对大小、SHA-256 与正式签名。当贝 DBB3 Pro 上验证的是同源码的调试签名包（设置页不再显示「隐私与使用统计」，Home 交接正常）。正式签名包的实机覆盖升级、Android 4.2 真机和完整自更新流程仍待验证。

English summary: GenTV TV 3.7.21 (code 43) adds built-in share code presets, resolves share links in a compact dialog that shows the GitHub address being read, installs shared and transferred APKs in place (package sessions on Android 5.0+), leaves the screensaver in a quarter second without losing keys pressed during the fade, keeps focused edge cards from being clipped and lowers image memory use. The Privacy & usage statistics page is removed: release builds connected to the GenTV service now always share GenTV and Umeng usage statistics. The phone app is unchanged.
