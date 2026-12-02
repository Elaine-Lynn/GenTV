# GenTV TV v3.7.22 更新日志

电视版 `com.gentv.tv` · 版本 3.7.22 / code44 · 最低 Android 4.2（API 17）· 沿用正式签名证书。手机版版本不变。

## 更新内容

### 卸载应用

- 焦点在应用上长按确认键，菜单最后一行新增「卸载」，打开系统的卸载确认；只对自己安装的应用显示，系统预装应用和没有卸载界面的固件不显示。

### Gen 扩展一键安装

- Gen 扩展目录中提供安装包的应用显示「下载并安装」：下载后按目录核对文件大小、SHA-256、包名和签名证书，通过系统安装会话安装。
- 社区作品显示 GitHub 仓库地址、仓库简介、星标与分叉数、最近更新和最新发布版本，安装包直接取自该仓库的最新发布。
- 首批提供 Gen 天气（GenTV 正式签名）和 Tivplay（earthpanda/Tivplay）。
- 系统要求时先引导允许 GenTV 安装应用；没有该设置页的固件（如部分当贝盒子）会先下载好，授权后即可安装。

### GitHub 下载加速

- 所有从 GitHub 下载的内容（分享码应用、Tivplay、Gen 扩展、自更新备用源）默认依次经过 ghfast.top、ghproxy.com、ghproxy.net 代理，最后才直连 GitHub；文件仍按固定哈希和签名校验。
- 正在下载的线路断开后原线路续传，后续线路失败会回到之前最快的线路，明显过慢时切回更快的线路。

### 首页内容宫格

- Gen 扩展可在首页显示四栏宫格（`media_grid`，最多 9 项）：一张竖版主卡、两张上下叠放的卡片，以及最多两个带标题的三行列表。只向声明支持的 GenTV 提供，旧版仍显示单行。
- 上下键在本栏内移动（向上到顶栏、向下回程序坞），左右键跳到相邻栏高度最接近的卡片；从程序坞进入时落在主卡。
- 首页内容可点击时，从顶栏按下键回到刚才向上离开的卡片；只显示信息的内容和频道预览仍回到来源图标。

### 内存清理

- Android 13 及以下不再需要开启网络调试，直接关闭后台应用并显示释放的内存；Android 14 及以上仍通过本机 ADB，并兼容以 root 运行的 adbd。
- 清理成功的火箭动画：在底座停留后加速飞出，全程约 3 秒；只有 ADB 方式失败时才提示开启网络调试。

## 发布信息

正式签名 APK 为 6,697,088 字节，SHA-256 为 `062864425f691de632ab2e6608eead2fcc8aa261c3649b4fab38d1e1366ffe2a`，证书 SHA-256 与既有正式证书一致。此更新为可选更新，`forceUpdate=false`。正式版单元测试、lintRelease、仓库与品牌检查及 GitHub CI 通过；主服务器、GitHub 附件与 ghfast.top 代理下载的 APK 均已匿名下载，核对大小、SHA-256 与正式签名。当贝 DBB3 Pro 上验证的是同源码的调试签名包（卸载菜单、Gen 扩展下载安装、内存清理；宫格模板由星选 TV 扩展验证）。正式签名包的实机覆盖升级、Android 4.2 真机和完整自更新流程仍待验证。

English summary: GenTV TV 3.7.22 (code 44) adds Uninstall to the tile menu for apps the user installed, one-step download and install for Gen Extensions (hash, package and signing certificate checked; community entries show their GitHub repository and latest release), a four-column media_grid home-content template for Gen Extensions (Down from the top bar re-enters actionable content), GitHub downloads through ghfast.top, ghproxy.com and ghproxy.net with smarter route switching, and memory cleanup without ADB on Android 13 and earlier with a quicker rocket. The phone app is unchanged.
