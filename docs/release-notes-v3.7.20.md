# GenTV TV v3.7.20 更新日志

电视版 `com.gentv.tv` · 版本 3.7.20 / code42 · 最低 Android 4.2（API 17）· 沿用正式签名证书。手机版版本不变。

## 更新内容

### 首页图标样式

- GenTV 设置新增「图标形状」，用图形选择：圆角矩形（应用的电视横幅）、圆角正方形（应用原生图标）、圆形（原生图标裁成圆形）。首页图块、聚焦光圈、程序坞底板、文件夹图块和打开的文件夹都随形状变化。
- 新增「圆角大小」：0、16、22、30、40，默认 16。圆形图标没有圆角，此项在选择圆形时不可用。
- 新增「图标间距」：1–4 档，默认 4 即原有间距。间距越小，首页第一行整体越短并居中，图标大小不变。
- 「每行应用数量」新增 8。
- 移除「程序坞下方行数」设置项，行数由主题决定（默认 0）；此前在电视上选择的行数不再生效。

### 文件夹与系统应用

- 文件夹图块改为 2 × 2 四格：圆角矩形下显示四个长图标（应用横幅），正方形和圆形下显示对应形状的应用图标；四格圆角与文件夹外框同心，四周留出边距。
- 打开文件夹后，应用按首页的形状显示：横幅小卡片、圆角方块或圆形图标。
- 系统应用自动整理到首页末尾的「系统应用」文件夹。程序坞中的常用应用、卡片和已放入自建文件夹的应用不受影响。
- 首页不再把 30 个以后的应用收进「更多应用」，「更多应用」按钮及顶栏应用库按钮一并移除。

### 传文件到电视

- 新增局域网传文件：手机或电脑在同一网络的浏览器中打开电视显示的「IP:端口」（默认端口 8686，被占用时换用其他 4 位端口）即可上传文件；页面含二维码、地址和实时状态，收到的文件按类型列出。
- 入口位于控制中心工具区，紧跟「分享码」；「关于 GenTV」移到第四行。

### Gen 扩展与桌面内容

- Gen 扩展页改为读取 GenTV 服务的扩展目录和真实截图，离线时显示上次获取的目录；移除内置示例条目。
- Gen 插件桌面内容的媒体行改为玻璃卡片（封面、标题、副标题），支持可选条目图标；Gen 天气的桌面内容只展示、不再占用焦点。

### 修复

- 工具箱返回时保留状态，触摸打开时保持焦点，方向键焦点对齐。
- 对话框焦点与按钮裁切修复；壁纸请求及时释放；工具箱文字本地化。

## 发布信息

正式签名 APK 为 6,656,122 字节，SHA-256 为 `14cac3df657298b3b59a62837f4372e9120ec62bab04c1a11ade11ccfebeba7f`，证书 SHA-256 与既有正式证书一致。此更新为可选更新，`forceUpdate=false`。正式版单元测试、lintRelease、仓库与品牌检查通过；正式签名包在 Google TV 16 模拟器上全新安装并启动通过。图标形状、圆角、间距、文件夹与系统应用文件夹在 Android TV 模拟器上逐项验证，当贝 DBB3 Pro 上验证的是同源码的调试签名包。正式签名包的实机覆盖升级、Android 4.2 真机和完整自更新流程仍待验证。

English summary: GenTV TV 3.7.20 (code 42) adds tile shape (banner, rounded square or circle with the app's own icon), corner radius and tile spacing settings and 8 apps per row; folders show their apps in the Home shape, system apps gather in a System apps folder at the end of Home, and More apps is gone. It also adds LAN file transfer to the TV, a Gen Extensions page from the server catalogue, glass media cards for plugin content and toolbox and dialog focus fixes. Rows below the dock is no longer a setting. The phone app is unchanged.
