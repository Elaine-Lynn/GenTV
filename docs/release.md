# GenTV 正式签名与发布

自更新的 GitHub APK 镜像、备用 `config.json` 和同步发布流程见 [TV 主备更新](tv-update-backup.md)。

电视包 `com.gentv.tv` 已通过 GitHub Release 和应用内主备更新通道发布 3.7.37 / code59。手机版 `com.gentv.mobile` 已发布 3.7.4 / code20。两者使用同一正式证书，应用身份与更新清单各自独立。

正式证书 SHA-256 指纹（已用 v3.7.0 发布的 `gentv-tv-3.7.0.apk` 和 `gentv-mobile-3.7.1.apk` 核对）：

```text
8D:5B:53:78:F9:05:68:80:F3:03:6D:44:BC:2F:4A:48:32:21:41:FB:B8:D8:BC:91:95:1D:61:A4:65:2D:99:7F
```

每次发布后用 `apksigner verify --print-certs` 核对公网 APK 的证书与此一致。更换证书时必须同步更新本文件、README 和安装指南中的指纹。

## 电视版 3.7.37

从合并提交 `5e48ff4` 推送 `v3.7.37`，CI 和标签发布工作流通过。正式 TV APK 为 8,175,903 字节，公网下载与 GitHub 附件的 APK、许可 ZIP 摘要一致。发布沿用标准可选更新，`updatePrompt=standard`、`forceUpdate=false`。[GitHub Release](https://github.com/Elaine-Lynn/GenTV/releases/tag/v3.7.37) · [发布目录](releases/v3.7.37/) · [更新日志](release-notes-v3.7.37.md)

公网主更新接口返回 3.7.37 / code59。GenTV 3.7.36 请求返回 `minSdk=17`，GenTV 3.7.27 请求返回 `minSdk=24`，3.6.x 兼容通道仍返回 3.6.1 / code21。`update-manifest` 的备用清单为同一 APK，`minSdk=24`。

官网和 EmotnStore 渠道包由同一提交构建，分别为 8,177,464 和 8,177,525 字节，`latest.json`、`latest.apk` 与公网下载摘要一致。

服务端部署至 `/srv/gentv/wallpaper/releases/20261223T032648-876028`。这次部署恢复了 `/tv/homepage/` 和 `/tv/emotnstore/`：此前线上 nginx 缺少这两段配置，官网的电视版下载返回 404。官网目录为 `/var/www/gentv/releases/20261223T040337Z-tv3737`。旧主清单保存在 `/var/lib/gentv-tv/update.json.bak-v3.7.36`。

正式包从 3.7.36 覆盖升级，在 Android 4.2、8.0、10、11 和 14 的七台真机上通过用例，没有崩溃或 ANR；Android 6.0 的小米电视只核对了首页和控制中心。首个候选包在 Android 4.2 上启动即崩溃：R8 把壁纸代码与 Android 4.3 才有的通知监听类型合并进同一个类。该包没有公开。`launcher/gradle.properties` 现已关闭 R8 横向类合并。以后发布前必须用正式包（不是 Debug 包）在 Android 4.x 上启动一次。

## 电视版 3.7.36 与 Gen 天气 1.0.3

从发布提交 `613b7c2` 推送 `v3.7.36`，CI 和标签发布工作流通过。正式 TV APK 为 8,115,731 字节。主站源站、公网下载与 GitHub 附件的 APK 摘要一致，许可 ZIP 摘要也一致。发布沿用标准可选更新，`updatePrompt=standard`、`forceUpdate=false`。 [GitHub Release](https://github.com/Elaine-Lynn/GenTV/releases/tag/v3.7.36) · [发布目录](releases/v3.7.36/) · [更新日志](release-notes-v3.7.36.md)

源站与公网的主更新接口均返回 3.7.36 / code58。GenTV 3.7.35 请求返回 `minSdk=17`，GenTV 3.7.27 请求返回 `minSdk=24`，3.6.x 兼容通道仍返回 3.6.1 / code21。GitHub 备用清单来自 `update-manifest` 的 `bf7ba91ffd4b1f8e79f2682e6ad490255bcfd59e`，同版 APK 摘要一致，`minSdk=24`。

以 `0f5ffc5` 的服务端目录部署至 `/srv/gentv/wallpaper/releases/20261221T123341-849656`，`gentv-wallpaper` 健康检查通过。源站与公网扩展目录均返回 19 项，保留「今日热搜 定制版」和五张可下载截图。Gen 天气更新为 1.0.3 / code4，APK 为 124,128 字节，下载与目录的 SHA-256 均为 `b7ae1b9adc47e655138b8fc5a0ab0250ded24fb700c0e0456f3f057507e7964c`。服务端 Linux 全量 114 项单测通过。

主站旧清单保存在 `/var/lib/gentv-tv/update.json.bak-v3.7.35`，上一版服务目录为 `/srv/gentv/wallpaper/releases/20261218T060455-793578`。TV 3.7.35 APK、许可 ZIP 和 Gen 天气 1.0.2 APK 均保留，摘要与旧版发布记录一致。

## 电视版 3.7.35

从发布提交 `dd5d8ad` 推送 `v3.7.35`。[GitHub Release](https://github.com/Elaine-Lynn/GenTV/releases/tag/v3.7.35)、官网和应用内主备更新清单均已核对；更新维持标准可选模式。正式 APK 为 8,096,203 字节。GitHub、主服务器和官网下载的 APK 摘要一致，官网与 GitHub 的许可证包摘要一致。配置及校验值见[发布目录](releases/v3.7.35/)，功能变更见[更新日志](release-notes-v3.7.35.md)。

发布前已核对插件接口中 21 个可下载 APK 的 `minSdk`。Release 构建、lintRelease、725 项单元测试通过。Android TV 13 模拟器从 3.7.34 正式包覆盖升级后通过首页、控制中心、Gen 扩展和壁纸画廊检查。Android TV 16 模拟器验证不兼容提示、旧目录缺字段时的安装前拦截，以及设备 API 等于 APK 最低要求时的安装流程。

## 电视版 3.7.34

从发布提交 `f1404ed` 推送 `v3.7.34`。[GitHub Release](https://github.com/Elaine-Lynn/GenTV/releases/tag/v3.7.34)、官网和应用内主备更新清单均已核对为 3.7.34 / code56。更新维持标准可选模式。主备配置、校验值及功能说明见[发布目录](releases/v3.7.34/)和[更新日志](release-notes-v3.7.34.md)。

正式 APK 为 8,091,000 字节。GitHub、主服务器和官网下载的 APK 摘要一致，官网与 GitHub 的许可证包摘要一致。Release 构建、lintRelease、724 项单元测试和仓库检查通过。

Android TV 13 模拟器从线上 3.7.33 正式包覆盖升级后，首页、控制中心、Gen 扩展和壁纸画廊均可打开。设置 GenTV 为默认桌面后，重启先进入 GenTV，随后系统回到自带桌面。这项重启验收尚未通过，真机待复测。

## 电视版 3.7.33

从发布提交 `8ef6ee0`（合并 #111）推送 `v3.7.33`，[标签工作流](https://github.com/Elaine-Lynn/GenTV/actions/runs/49787015920)成功。GitHub Release、官网（`/var/www/gentv/releases/20261216T112855Z-tv3733`）和应用内主备清单已同步，保持 `updatePrompt=standard`、`forceUpdate=false`。更新内容见[3.7.33 更新日志](release-notes-v3.7.33.md)，主备配置和校验值见[发布目录](releases/v3.7.33/)。切换前的主清单保存在服务器的 `update-before-3.7.33.json`。

正式 APK 为 7,857,092 字节，SHA-256 为 `028f2643becd85f67ec994128e63415c6b403e3d9df8e40912b81638f1c71214`。Release 构建、lintRelease、712 项单元测试、仓库检查、服务端和工具测试通过。GitHub、主服务器和官网下载的 APK 与许可证 ZIP 摘要一致，GitHub 附件证书与正式证书一致；3.7.28 之前的版本仍返回 `minSdk` 24，3.6.x 兼容通道和手机版不变。

正式包在 Android 16 TV 模拟器上从 3.7.32 覆盖升级，作为默认桌面重启两次、仅安装时重启一次，均无崩溃；发布后又在该模拟器上走通了从 3.7.32 开始的应用内更新。Android 5.0.2 模拟器覆盖升级、H1（Android 4.4.2）真机全新安装通过。Android 10 及以上的开机提前显示尚未在真机上验证。

## 电视版 3.7.32

从发布提交 `47812fb` 推送 `v3.7.32`，[标签工作流](https://github.com/Elaine-Lynn/GenTV/actions/runs/49582441279)成功。GitHub Release、官网和应用内主备清单已同步，保持 `updatePrompt=standard`、`forceUpdate=false`。更新内容见[3.7.32 更新日志](release-notes-v3.7.32.md)，主备配置和校验值见[发布目录](releases/v3.7.32/)。

正式 APK 为 7,830,226 字节。Release 构建、lintRelease、703 项单元测试、仓库检查、服务端和工具测试通过。GitHub、主服务器和官网下载的 APK 摘要一致，已核对正式签名。官网许可证 ZIP 和旧版兼容通道已核对。

## 电视版 3.7.31

从发布提交 `60158e1` 推送 `v3.7.31`，标签工作流 [Publish signed TV APK](https://github.com/Elaine-Lynn/GenTV/actions/runs/49282087889) 成功，GitHub Release 已公开并设为 latest。主更新清单、`update-manifest` 分支和官网均已同步到 3.7.31 / code53，保持 `updatePrompt=standard`、`forceUpdate=false`。更新内容见[3.7.31 更新日志](release-notes-v3.7.31.md)，主备配置和校验值见[发布目录](releases/v3.7.31/)。手机版与旧版兼容通道保持不变。

正式 APK 为 6,243,261 字节，SHA-256 为 `dc9a9e94372c8904f64b16ef6d14a7d5e9a6fc4de91c016fca7dd4d95f18e3ab`。GitHub、主服务器与官网的 APK 和许可证 ZIP 已回下载核对摘要，公网 APK 证书与正式证书一致。Release 构建、lintRelease、684 项单元测试、仓库检查、服务端及工具测试通过。同一功能代码的候选包完成四款 Android 11–14 设备的针对性回归，Android 9 完成视频专项验证；交付的 code53 正式包另在 DBBOX5C（Android 11）和 Sony BRAVIA_PJ_XS1（Android 14）完成覆盖升级、首页/控制中心/扩展目录检查以及安装后 APK 摘要核对，桌面配置和原默认 Home 保持不变。

线上扩展目录与当前源码语义一致，包含 NewPipe、TVBox、LocalSend；汽水音乐 1.0.2 继续仅向 3.7.30 及以上展示。Android 4.2 / 4.4、知麻 Z2、Direct Boot 锁定启动及完整长时稳定性不在本轮实机验证范围内。

## 电视版 3.7.30

功能代码基于 `main` 的 `0f1e370`，版本 3.7.30 / code52、最低 API 17，沿用正式证书、`updatePrompt=standard`、`forceUpdate=false`。新增音乐首页模板和实际回调等待，优化扩展宫格与封面刷新，补全厂商设置/显示/输入源路由，并将航拍缓存限制为两个视频槽位、512 MiB。更新内容及验证边界见[3.7.30 更新日志](release-notes-v3.7.30.md)，主备配置和校验值见[发布目录](releases/v3.7.30/)。APK 为 6,237,778 字节，SHA-256 为 `dc745e3c48b9cb7011f657b5d963f0c7acb74c61753b8487bf4f9e42ed96a163`，与四台实机测试的正式 APK 字节一致。Release 构建、lintRelease 和 644 项单元测试通过；四台设备的设置、网络、输入源、显示和重复导航通过。未修改默认 Home，音乐播放、慢回调、真实 HDMI/CEC/遥控器/重启和 Android 4.2 真机仍待验证。

已从发布提交 `893dd8d` 推送 `v3.7.30`，标签工作流 [Publish signed TV APK](https://github.com/Elaine-Lynn/GenTV/actions/runs/48753746899) 成功，GitHub Release 已标为 latest。主更新清单与 `update-manifest` 分支同步到相同 APK；官网首页、英文页、`agent.md`、安装演示脚本、版本元数据和下载目录已更新（`/var/www/gentv/releases/20261211T092715Z-tv3730`）。GitHub、主服务器及官网公开 APK 和许可证 ZIP 均已下载核对摘要，公开 APK 证书与正式证书一致。3.7.28 及以后主通道最低 API 17，之前版本和备用清单保持 API 24 门槛；3.6.x 兼容清单和手机版产物保持不变。汽水音乐 1.0.2 继续仅向 GenTV 3.7.30 及以上展示。

## 电视版 3.7.29

从 `main`（`ef70dcd`，合并 #82）发布 `v3.7.29`，电视包为 3.7.29 / code51、最低 API 17、正式证书，`updatePrompt=standard`、`forceUpdate=false`。Android 5.0 及以上接入友盟 U-APM，只开启崩溃、ANR 和卡顿监测（Android 4.x 保留轻量崩溃记录）；首页焦点移动和横幅预解码优化；统一应用内更新、局域网传文件、分享码和 Gen 扩展的安装流程；加强 Android 4.x 兼容，系统设置改走标准和厂商入口，最近任务键改用系统界面。更新内容见[3.7.29 更新日志](release-notes-v3.7.29.md)，发布清单见[更新配置](releases/v3.7.29/config.json)。正式 APK 为 6,193,395 字节，SHA-256 为 `4827b72eafda353ee93bc1aaf6338d4d9d64fc23b032a93f5a0cff0978892c32`；Release 单元测试、lintRelease、仓库检查和 GitHub CI 通过。已发布 GitHub Release（标签工作流 `Publish signed TV APK` 成功，标为 latest）、主备清单与官网（`/var/www/gentv/releases/20261209T125601Z-tv3729`，首页与英文页下载按钮、`agent.md`、`data/release.json`、`experience/app.js` 安装命令和 `downloads/` 更新到 3.7.29）；主服务器、GitHub 附件及官网的 APK 已核对 SHA-256，GitHub 附件证书与正式证书一致。

推送范围：主接口对 3.7.28 返回 `minSdk` 17，对 3.7.28 之前的版本返回 `minSdk` 24，3.6.x 仍走兼容通道（3.6.1）；GitHub 备用清单为 `minSdk` 24；没有 `update-hold.json`。正式包已在 Android 9 盒子（DBB3 Pro）上从正式 3.7.28 覆盖升级，数据保留、无崩溃，掉帧 0%；在 Android 4.4.2 盒子（H1）上全新安装、启动和按键导航无崩溃。H1 上 `*.gentv.app` 无法解析（同网络的 Android 9 盒子正常），GitHub 镜像线路也超时，因此应用内自更新尚未在真机上走通；Android 4.2 真机兼容仍待验证。

## 电视版 3.7.28

从 `main`（`4c91b7b`，合并 #75）发布 `v3.7.28`，电视包为 3.7.28 / code50、最低 API 17、正式证书，`updatePrompt=standard`。修复 Android 5.0 及以下读不到自带字体导致的「软件更新」页、文件夹和菜单闪退（字体加载失败时改用系统字体），以及旧系统上的证书信任、输入源键、儿童模式、家长密码、静音键、`market:` 链接、图标和安装界面等问题；新增四档更新提醒。更新内容见[3.7.28 更新日志](release-notes-v3.7.28.md)，发布清单见[更新配置](releases/v3.7.28/config.json)。正式 APK 为 5,617,526 字节，SHA-256 为 `baae028eeec65a1a0e92f96c1f034238f40ed7d45d7c0605bcee271777efd4b0`；Release 单元测试、lintRelease、仓库检查和 GitHub CI 通过。已发布 GitHub Release（标签工作流 `Publish signed TV APK` 成功）、主备清单与官网（`/var/www/gentv/releases/20261209T015328Z-tv3728`，首页与英文页下载按钮、`agent.md`、`data/release.json` 更新到 3.7.28，并把 `experience/app.js` 安装命令里遗留的 3.7.25 文件名改为 3.7.28）；主服务器、GitHub 附件及官网的 APK 已核对 SHA-256，GitHub 附件证书与正式证书一致。

推送范围：3.7.0～3.7.26 的字体代码同样有缺陷，收到新版本提示会在 Android 5.0 及以下反复闪退，因此 `update-hold.json` 在原有 3.7.12～3.7.26 之外加入 3.7.27，这些版本暂不收到应用内更新，需通过手机版、U 盘或官网手动升级；3.7.0～3.7.11（仅支持 Android 8 及以上）收到 3.7.28，已在 Android 9 模拟器上用 3.7.0、3.7.8 正式包覆盖安装 3.7.28 并启动，无崩溃；3.6.x 仍走兼容通道。GitHub 备用清单不受 `update-hold.json` 控制：主服务器不可达时，被暂停的版本可能从备用清单看到 3.7.28。儿童模式弹窗与静音键在 Android 4.2～5.1、旧系统的 HTTPS 更新检查和 Android 4.2 真机兼容仍待设备验证。

## 电视版 3.7.27

从 `main`（`0f5a544`，合并 #63；功能来自 #62 与 #56）发布 `v3.7.27`，电视包为 3.7.27 / code49、最低 API 17、正式证书。重新设计 Gen 扩展页面（演示、横幅卡片、在首页显示什么、扩展内容总开关、全屏详情页），详情页「添加到首页」在需要时先下载安装，再像首页的「添加到首页」一样替换或增加第一行位置；首页只接受本进程 Gen 扩展页发起的放置请求；更新应用图标与横幅。更新内容见[3.7.27 更新日志](release-notes-v3.7.27.md)，发布清单见[更新配置](releases/v3.7.27/config.json)。正式 APK 为 5,600,611 字节，SHA-256 为 `c48e8feecdc1f743b7462b27b22769ee57cc7b057ea07bdd8b42e239530701d7`；Release 单元测试、lintRelease 和仓库检查通过。已发布 GitHub Release、主备清单与官网（`/var/www/gentv/releases/20261207T100950Z-tv3727`，同时把首页下载按钮和 `agent.md` 从 3.7.25 更新到 3.7.27）；主服务器、GitHub 附件及官网的 APK 已核对 SHA-256，公网 APK 证书与正式证书一致，3.6.x 旧客户端仍获得兼容通道。同源码的 Release 包已在测试盒子覆盖安装并验证 Gen 扩展页、详情页和首页扩展内容；完整自更新流程和 Android 4.2 真机兼容仍待验证。服务端 Gen 扩展目录（`homeShows`）尚未部署。

## 电视版 3.7.26

从 `main`（`7471526`，合并 #58）发布 `v3.7.26`，电视包为 3.7.26 / code48、最低 API 17、正式证书。优化不同分辨率和显示缩放下的桌面布局，统一弹窗与菜单过渡，并修复退出屏保时的短暂闪烁。更新内容见[3.7.26 更新日志](release-notes-v3.7.26.md)，发布清单见[更新配置](releases/v3.7.26/config.json)。正式 APK 为 5,452,621 字节，SHA-256 为 `9a5f13c4c5db4d9aeb0dcf0089e2f3919f9c42655f7f67d83ad546396c8f3e19`；Release 单元测试、lintRelease、仓库检查和 GitHub CI 通过。已发布 GitHub Release、主备清单与官网（`/var/www/gentv/releases/20261204T083256Z-tv3726`）；主服务器、GitHub 附件及官网的 APK 已核对 SHA-256。完整自更新流程和 Android 4.2 真机兼容仍待验证。

## 电视版 3.7.25

从 `main`（`08c2027`，合并 #53）发布 `v3.7.25`，电视包为 3.7.25 / code47、最低 API 17、正式证书。补全电视端巴西葡语，工具箱长标题获得焦点后滚动显示；调整桌面守护、按键映射与控制中心布局；精简内置壁纸并完善不可用壁纸的回退；局域网文件接收结束后及时释放端口。更新内容见[3.7.25 更新日志](release-notes-v3.7.25.md)，发布清单见[更新配置](releases/v3.7.25/config.json)。正式 APK 为 5,441,965 字节，SHA-256 为 `aa8fd059a96a1e8e3a99ae0e71621a1acc0fa598dd93dedc1c96e59e7154bb70`；Release 单元测试、lintRelease、仓库检查和 GitHub CI 通过。已发布 GitHub Release、主备清单与官网（`/var/www/gentv/releases/20261203T083407Z-tv3725`）；主服务器、GitHub 附件及官网的 APK 已核对大小与 SHA-256。正式包已在 Android 9 设备 `192.168.31.187:5555` 覆盖安装并启动，原默认桌面保持不变；完整自更新流程、Android 4.2 真机兼容及各机型的遥控按键仍待验证。

## 电视版 3.7.24

从 `main`（`08e0320`，合并 #36 首页编辑、#34 与 #37 桌面守护和按键映射、#38 重建过渡及分享码粘贴链接）发布 `v3.7.24`，电视包为 3.7.24 / code46、最低 API 17、正式证书。首页「添加到首页」可在首行后增加一格并同步每行应用数量，编辑模式显示提示，系统应用收进「系统应用」文件夹，列表弹窗更轻，首页刷新不再黑屏或首行下落；控制中心「设为主屏幕」改为统一弹窗，桌面守护默认开启；GenTV 设置新增按键映射；分享码接受更多形式的 GitHub 链接。更新内容见[3.7.24 更新日志](release-notes-v3.7.24.md)，发布清单见[更新配置](releases/v3.7.24/config.json)。正式 APK 为 6,815,227 字节，SHA-256 为 `ed0e899d77e12062d211d0ae0d5dd1fa838c292225260578fca7f907933ae2fd`；Release 单元测试、lintRelease、仓库检查与 GitHub CI 通过。已发布 GitHub Release、主备清单与官网（`/var/www/gentv/releases/20261202T1330Z-tv3724`）；主服务器、GitHub 附件和 ghfast.top 代理下载的 APK 均已核对大小、SHA-256 与正式签名，3.6.x 旧客户端仍获得兼容通道。测试盒子回归测试的是同源码调试签名包；正式签名包的实机覆盖升级与完整自更新流程仍待验证。

## 电视版 3.7.23

从 `main`（合并 `launcher/umeng-appkey` 的 `c10b523`）发布 `v3.7.23`，电视包为 3.7.23 / code45、最低 API 17、正式证书。恢复友盟统计：3.7.19 至 3.7.22 的正式包构建时没有友盟 AppKey，3.7.23 使用新的 AppKey；没有 AppKey 的构建不启动友盟，发布工具核对正式包内带有配置的 AppKey（按哈希比对，不打印）。补全友盟埋点：14 个页面的页面统计、各功能步骤与失败原因事件和轻量崩溃记录，调试包走 `GenTV_TV_debug` 渠道，事件清单见[电视端友盟统计事件](analytics-events.md)，友盟后台已登记全部 20 个事件。隐私说明更新为始终开启的统计及新增事件。更新内容见[3.7.23 更新日志](release-notes-v3.7.23.md)，发布清单见[更新配置](releases/v3.7.23/config.json)。正式 APK 为 6,714,293 字节；正式版单元测试、lintRelease、仓库检查与 GitHub CI 通过。已发布 GitHub Release 与主备清单，主服务器、GitHub 附件和 ghfast.top 代理下载的 APK 均已核对 SHA-256 与正式签名；3.6.x 旧客户端仍获得兼容通道。

## 电视版 3.7.22

从 `main`（合并 `launcher/tile-uninstall` 的 `2b84002` 与 `launcher/media-grid` 的 `d95df29`，发布于 `2bdbbf0`）发布 `v3.7.22`，电视包为 3.7.22 / code44、最低 API 17、正式证书。长按应用菜单新增「卸载」（仅用户安装的应用）；Gen 扩展支持一键下载安装，核对大小、SHA-256、包名与签名证书，社区作品显示 GitHub 仓库信息；GitHub 下载默认经 ghfast.top、ghproxy.com、ghproxy.net 代理并按线路速度切换；Android 13 及以下的内存清理不再需要网络调试；首页内容新增可选的 `media_grid` 四栏宫格模板，可点击内容可从顶栏按下键进入。更新内容见[3.7.22 更新日志](release-notes-v3.7.22.md)，发布清单见[更新配置](releases/v3.7.22/config.json)。正式 APK 为 6,697,088 字节；正式版单元测试、lintRelease、仓库检查与 GitHub CI 通过。已发布 GitHub Release 与主备清单，主服务器、GitHub 附件和 ghfast.top 代理下载的 APK 均已核对 SHA-256 与正式签名；3.6.x 旧客户端仍获得兼容通道。

## 电视版 3.7.21

从 `main`（合并 `launcher/apk-session-install` 的 `e3e65fb`）发布 `v3.7.21`，电视包为 3.7.21 / code43、最低 API 17、正式证书。新增内置分享码预设，分享链接改在小窗中解析并显示 GitHub 地址；传文件收到的 APK 在 Android 5.0+ 通过安装会话安装；屏保 0.25 秒退出且保留淡出期间的按键；修复焦点卡片裁切、降低图片内存。设置中移除「隐私与使用统计」，配置了 GenTV 服务的正式版始终开启 GenTV 与友盟统计。更新内容见[3.7.21 更新日志](release-notes-v3.7.21.md)，发布清单见[更新配置](releases/v3.7.21/config.json)。正式 APK 为 6,671,086 字节；正式版单元测试、lintRelease、仓库检查与 GitHub CI 通过。已发布 GitHub Release 与主备清单，公网 APK 已核对 SHA-256 与正式签名；3.6.x 旧客户端仍获得兼容通道。

## 电视版 3.7.20

从 `launcher/apk-session-install` 发布 `v3.7.20`，电视包为 3.7.20 / code42、最低 API 17、正式证书。首页新增图标形状（横幅、圆角正方形、圆形）、圆角大小、图标间距与每行 8 个应用；文件夹按首页形状显示，系统应用归入末尾的「系统应用」文件夹，移除「更多应用」收起与「程序坞下方行数」设置；另含局域网传文件、服务端 Gen 扩展目录与插件媒体卡片。更新内容见[3.7.20 更新日志](release-notes-v3.7.20.md)，发布清单见[更新配置](releases/v3.7.20/config.json)。正式 APK 为 6,656,122 字节；正式版单元测试、lintRelease 和仓库检查通过，正式包已在 Google TV 16 模拟器全新安装启动。

## 电视版 3.7.19

从 `server/sync-live-api` 发布 `v3.7.19`，电视包为 3.7.19 / code41、最低 API 17、正式证书。玻璃控制中心、关于与软件更新，GenTV 服务分配的 4 位分享码，深色壁纸与屏保画廊和全新安装的小猫视频默认壁纸，修复「移至文件夹」并重做文件夹弹窗。更新内容见[3.7.19 更新日志](release-notes-v3.7.19.md)，发布清单见[更新配置](releases/v3.7.19/config.json)。正式 APK 为 6,575,516 字节；正式版单元测试、lintRelease 和仓库检查通过。GitHub Release 由标签工作流创建并逐一比对附件；公开下载 APK、GitHub 备用清单和主服务器清单已核对版本及 SHA-256，旧 3.6.x 通道仍为 3.6.1。正式包已在 Android TV 模拟器全新安装启动；实机覆盖升级和完整自更新流程仍待验收。发布脚本的 5 MB 断言改为只报告大小，与下文大小策略一致。

## 电视版 3.7.18

从 `feature/3.7.18` 发布 `v3.7.18`，电视包为 3.7.18 / code40、最低 API 17。增加天气城市 IP 识别、在线壁纸、工具箱返回状态保留及 GitHub 自更新备用源。更新内容见[3.7.18 更新日志](release-notes-v3.7.18.md)，发布清单见[更新配置](releases/v3.7.18/config.json)。GitHub Release 附件、公开下载 APK、备用清单和主服务器清单已核对版本及 SHA-256；Android TV 真机覆盖安装与首页启动通过，完整自更新流程仍待实机验收。

## 电视版 3.7.17

从 `feature/v3.7.17` 发布 `v3.7.17`，电视包为 3.7.17 / code39、最低 API 17。个性化页面合并内置静态与动态壁纸列表，移除两项旧壁纸资源；正式版可在电视隐私设置中单独选择是否启用友盟统计，默认关闭。更新内容见[3.7.17 更新日志](release-notes-v3.7.17.md)，发布清单见[更新配置](releases/v3.7.17/config.json)。GitHub Release 附件、升级清单及公网 APK 均已按 SHA-256 和正式签名核验；完整自更新实机流程仍待验证。

## 电视版 3.7.16

从 `feature/v3.7.16` 发布 `v3.7.16`，电视包为 3.7.16 / code38、最低 API 17。首页应用菜单可设置一个开机时打开的应用，并显示选中状态与 Toast 提示。更新内容见[3.7.16 更新日志](release-notes-v3.7.16.md)，发布清单见[更新配置](releases/v3.7.16/config.json)。

## 电视版 3.7.15

从 `feature/xiaoguanghe-r1` 发布 `v3.7.15`，电视包为 3.7.15 / code37、最低 API 17。首页优先使用电视横幅，改善工具箱返回时的视频壁纸续播，并进行性能优化。更新内容见[3.7.15 更新日志](release-notes-v3.7.15.md)，发布清单见[更新配置](releases/v3.7.15/config.json)。

## GitHub 电视版 3.7.13

从 `feature/3.7.2-android4.2` 发布 `v3.7.13`，电视包为 3.7.13 / code35、最低 API 17，沿用现有正式证书。355 项 Release 单元测试、lintRelease、正式签名构建及仓库检查通过。Android 4.2 真机尚未验证；此次仅发布 GitHub Release，官网与应用内更新清单仍维持既有版本。更新内容、校验值及限制见[3.7.13 更新说明](release-notes-v3.7.13.md)。

## 临时更新过渡包 3.7.14

从远程 `main` 的 `b03b1f0` 建立 `feature/3.7.14-bridge`，版本为 3.7.14 / code36。压缩内置动态壁纸和静态图片后，正式 APK 为 8,057,421 字节，满足 3.7.12 客户端的 8 MiB 下载限制；动态壁纸保留原有 1080p / 30 fps。构建时另有体积检查。应用内更新清单切换和真实电视自更新验收尚未进行，详见[3.7.14 更新日志](release-notes-v3.7.14.md)及[更新配置](releases/v3.7.14/config.json)。

## 电视版 3.7.12

电视版 3.7.12 / code34 移除观看间隔中的“30秒（测试）”选项，仅提供 5、10、15、20 分钟，默认 10 分钟。升级时若旧版选中了 30 秒测试，将移除旧标记、恢复 10 分钟并清零累计观看时长；正常分钟配置继续保留。正式构建的 `CHILD_TIMER_TEST_MODE=false`，即使残留旧偏好也不会执行 30 秒计时分支；仅独立隔离 QA 构建可显式启用短计时测试，不在正式 UI 提供入口。

344 项 Release 单元测试、lintRelease、正式签名构建及仓库规定检查通过；核对正式 APK 不含测试选项资源、包名为 `com.gentv.tv`、证书与既有正式版本一致。APK 为 4,934,224 字节，SHA-256 为 `58fe65a199b9dde4951e0686bb63c9fe20480a8fd335672a96694ee6865dd8d1`。实际交付的正式 APK 已在 Android TV16 模拟器跑满默认 10 分钟，自动弹题、答对恢复前台播放和进度继续增长均通过，详见[正式包验收记录](child-release-3.7.12-validation-2026-11-06.zh-CN.md)。官网与更新接口已同步此包，维持可选更新；手机 3.7.4 和旧 debug 签名客户端的兼容更新通道保留。B3p 未参与本次 10 分钟实测。

## 本地兼容性修复候选 3.7.11

电视版 3.7.11 / code33 修复防沉迷设置在 720p / 高显示密度下卡片和按钮裁切的问题，允许遥控焦点滚动到开启按钮，并调整两行选项布局；修复部分 adbd 延迟返回旧流关闭消息导致后续指令偶发失败的问题。扩展 AOSP Android 9、Android TV 16、Google TV 16 三种模拟环境验证；本机 ADB 能力与授权后的计时能力分别记录，Android 9 镜像的系统授权由测试工具模拟，不能记作自连成功。详见[兼容性验证记录](child-compatibility-matrix-2026-11-05.zh-CN.md)。候选沿用正式证书，仅在本地生成，尚未发布官网，也未覆盖安装到 B3p。

## 本地修复候选 3.7.10

电视版 3.7.10 / code32 增加防沉迷系统的本机 ADB 辅助开启。点击“开启计时服务”直接连接系统实际报告的本机端口；只有服务真正连接后按钮才显示“计时服务已开启”。保留其他无障碍服务，写入前保留本地恢复基线，失败时尝试带并发检查的精确回滚。无标准无障碍入口的固件可采用此路径，但需先开启传统网络 ADB 并接受系统授权；不支持仅无线配对/TLS 调试的路径。

本地候选使用现有正式证书。B3p / Android 9 上的独立测试包已验证 App 连接自身及服务绑定；Android 16 TV 模拟器上的正式签名隔离 Release 已通过 29 项完整流程检查，包括按钮状态及连续两轮 30 秒弹题、答对后恢复观看；补测也确认模拟器关闭 ADB 调试以及保持关闭重启后，均在约 30.5 秒正常弹题并可答对恢复播放；B3p 正式包完整流程仍待在场复测。详见[验收记录](child-self-adb-validation-2026-11-05.zh-CN.md)。此候选尚未发布官网或更新接口，不将其他设备视作已验证。新加的 8 项协议与设置回滚单元测试、Release 单元测试及 lintRelease 均通过。

## 电视版 3.7.8

电视版 3.7.8 / code30 于 2026-11-04 发布，加入互动养鱼桌面。APK 为 4,414,362 字节，使用现有正式证书，更新策略为可选。测试盒子已验证从 3.7.7 覆盖升级后仍进入原先选择的养鱼桌面。官网 APK、含许可的分发 ZIP 和应用内更新 APK 已与本地签名构建逐一核对。

## MAC 辅助统计更新

电视 3.7.7 / code29、手机 3.7.4 / code20 支持 schema 3：有效本机 MAC 优先、安装 ID 回退，服务端只存 MAC 的加密哈希。系统可能限制 MAC 读取，不能据此保证精确物理设备数。两端升级后默认关闭本版统计，需用户阅读新说明并重新开启；历史无 MAC 的重装记录不能追溯合并。官网、隐私说明与升级接口同步发布，更新保持非强制。验收见 [发布记录](mac-analytics-release-2026-11-03.md)。

## 构建

在私有环境提供 `phone/keys/signing.properties` 及其引用的 keystore，字段与手机版一致：storeFile、storePassword、keyAlias、keyPassword；正式构建另加 `apiBaseUrl=https://api.gentv.app/tv/`，否则更新、在线壁纸、反馈与统计均关闭。文件均在忽略目录，禁止提交、上传服务器或写入日志。正式构建缺配置或发现 Android Debug 证书会失败。

使用 JDK 17、Android SDK 34 / build-tools 34.0.0。发布脚本需要 Python 3.10 以上：

```sh
./launcher/gradlew -p launcher --offline --no-daemon testReleaseUnitTest lintRelease assembleRelease
python3 tools/check_repository.py
```

手机资产构建 `tools/build_phone_assets.py` 仅从本工程源码生成 GenTV 电视包，并核对包名、正式证书及 SHA-256。

独立分发使用 `launcher/app/build/outputs/distribution/GenTV-TV-release.zip`，其中包含 APK 和完整适用许可。手机安装包内也包含其内置电视包的许可。

## 证书迁移

3.6.1 / code21 及以前的电视开发包采用 debug 证书。Android 不允许不同证书对同一包名直接覆盖。不要通过关闭签名验证或静默卸载来绕过。

已有 debug 安装需先通过手机管理端导出桌面配置并保存主题/壁纸文件，人工确认后移除开发包、安装正式包，再恢复配置并核对默认 Home。当前没有执行这一步，也未删除设备数据。正式签名用户后续可正常使用已验证的同签名升级通道。

服务器为旧 `GenTV/3.0` 至 `GenTV/3.6.x` 客户端保留 `update-legacy.json`；正式通道使用 `update.json`。不向旧开发安装强推无法安装的正式包。候选默认 `updatePrompt=standard`、`forceUpdate=false`、`minSupportedVersionCode=0`；提醒强度用 `--update-prompt badge|standard|persistent|force` 指定，各档行为见 `server/wallpaper/README.md`“更新提醒强度（电视）”。需要暂停向某些旧版本推送时，用 `update-hold.json` 给这些版本返回各自的正式清单（见 `server/wallpaper/README.md`），不要靠回退 `update.json`。按 Android 版本区分推送靠清单的 `minSdk`：服务器对 3.7.28 之前的版本返回 `minSdk` 24，备用清单固定 24（同见该 README）。

## 发布

工具复用本机 SSH 认证，不携带私钥。以下 host 为示例，实际参数由部署环境提供：

```sh
python3 tools/deploy_tv_api.py --host admin@host
python3 tools/publish_tv_release.py --host admin@host
```

发布工具还会构建并上传官网和 EmotnStore 两个渠道包，见[主备发布](tv-update-backup.md)；不需要时加 `--skip-channel-builds`。发布工具报告 APK 大小，并验证应用身份、正式证书与 keystore 一致性；版本路径不可覆盖为不同内容，最后原子更新清单。可通过重复 `--ssh-option` 传入代理等 SSH 配置。发布后核对公网 APK SHA256，并分别检查旧版和新版 User-Agent 的更新通道。

## 尚需验收

真实电视上的启动、Home 交接、实体遥控器、HDMI、待机/恢复与性能基线复核。当前仅完成模拟器及服务端验证。正式签名候选可供验收，不等同全部电视机型上线通过。

## TV APK 大小策略

Release APK 不设固定大小上限。仓库检查和发布工具仍报告实际大小；签名、校验和、应用身份检查继续执行。
