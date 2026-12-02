# GenTV TV v3.7.24 更新日志

电视版 `com.gentv.tv` · 版本 3.7.24 / code46 · 最低 Android 4.2（API 17）· 沿用正式签名证书。手机版版本不变。

## 更新内容

### 首页编辑

- 下方应用的长按菜单新增「添加到首页」：首页（首行）缩小，后面出现圆形「＋」，选中即增加一格，应用放在最后，「每行应用数量」同步更新（最多 8 个）；也可以直接选一个位置替换。首行应用的菜单为「替换为其他应用」，格数不变。
- 编辑模式下隐藏顶部时间和右上角图标，左上角显示「编辑模式」，避免不知道自己在编辑、按键像没反应。
- 系统自带应用默认收进末尾的「系统应用」文件夹，可以从文件夹放回首页或「放回系统应用」；GenTV 设置中可以关闭这个文件夹。
- 长按菜单去掉「桌面内容」入口（仍可从设置菜单进入）；列表弹窗更窄、更通透，选项文字加大。
- 首页刷新不再黑屏：文件夹、改名、换图等改动原地刷新图标；修改设置等需要整页重建时保留原画面过渡，首行直接出现在原位，不再从屏幕中间落下。

### 设为主屏幕与桌面守护

- 控制中心的「设为主屏幕」改为统一的设置弹窗：设为系统桌面、桌面守护开关和进程恢复权限。
- 桌面守护默认开启：按 Home 或系统桌面被拉起时返回 GenTV；正常打开的应用、系统设置和信号源不受影响。需要 GenTV 的 Home 按键服务；进程恢复需通过电脑完成一次性授权。

### 按键映射

- GenTV 设置新增「按键映射」：按机型配置档，把遥控器上的按键设为打开指定应用，每个机型最多 16 条；返回、Home、确认、方向键、菜单、设置、电源和音量键不能映射。用户映射优先于机型和主题的预设。需要开启按键服务。

### 分享码

- 支持粘贴的 GitHub 链接：带引号、缺协议或协议拼错、`raw.githubusercontent.com` 地址，以及 releases、tree、blob 页面地址都能识别。

## 发布信息

正式签名 APK 为 6,815,227 字节，SHA-256 为 `ed0e899d77e12062d211d0ae0d5dd1fa838c292225260578fca7f907933ae2fd`，证书 SHA-256 与既有正式证书一致，包内带有配置的友盟 AppKey。此更新为可选更新，`forceUpdate=false`。Release 单元测试、lintRelease、仓库与品牌检查及 GitHub CI 通过；主服务器、GitHub 附件与 ghfast.top 代理下载的 APK 均已匿名下载，核对大小、SHA-256 与正式签名，官网下载链接已更新。当贝 DBB3 Pro 上回归测试的是同源码调试签名包；正式签名包的实机覆盖升级与完整自更新流程仍待验证。

English summary: GenTV TV 3.7.24 (code 46). Home editing: "Add to Home" grows the top row by one place through a round + beside the shrunk row (Apps per row follows, up to 8) or replaces a place; edit mode hides the clock and top-right controls and says "Edit mode"; firmware apps collect into a System apps folder; lighter list menus; Home no longer blanks or drops its top row into place when it refreshes. The Control Center's "Set as Home" opens one setup dialog with the desktop guard, on by default, which returns to GenTV from the Home key or the stock launcher. Launcher settings add remote key mapping (up to 16 shortcuts per device profile). Share codes accept pasted GitHub links in more forms. The phone app is unchanged.
