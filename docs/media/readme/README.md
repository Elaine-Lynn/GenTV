# GenTV README 素材包

生成日期：2026-10-29。共 22 张 PNG，按用途组织；可随仓库提交。2026-12-02 新增 [motion/](#动态预览motion) 下的 9 个 WebP，README 首页的卖点模块改用这些动态预览。

## 动态预览（motion/）

生成日期：2026-12-02。9 个 WebP，其中 8 个为动图，供根目录 README 和中文 README 使用。GitHub 不会在 README 里播放仓库内的 MP4，所以官网的动效改为录制后转成动态 WebP。

来源：官网 V50 同事预览版（gentv.me 首页的单文件打包版本）。用 Chrome 无头模式按 1440 × 900 视口打开页面，隐藏顶部导航后，用 DevTools 屏幕录制逐帧采集各模块自动播放的动效，再裁切到对应区域、用 ffmpeg 编码为循环播放的有损动态 WebP（12–15 fps）。对比图的滑动由脚本平滑滚动页面驱动，其余模块均为页面自身的自动轮播。没有修改官网画面内容。

| 文件 | 内容 | 用在 |
|---|---|---|
| [01-hero-en.webp](motion/01-hero-en.webp) / [01-hero-zh.webp](motion/01-hero-zh.webp) | 首屏三幕轮播：动态壁纸、无广告桌面、界面自定义（英文 / 中文文案） | README 首图 |
| [02-live-wallpapers.webp](motion/02-live-wallpapers.webp) | 动态壁纸画廊：金龙鱼、万圣夜小猫、彩虹小鸭、茶会小熊 | 动态壁纸 |
| [03-ad-free-compare.webp](motion/03-ad-free-compare.webp) | 传统首页（示意图）与 GenTV 首页的扫屏对比 | 无广告桌面 |
| [04-icon-styles.webp](motion/04-icon-styles.webp) | 樱花动态壁纸上，图标在横幅、圆角方形、圆形之间切换 | 界面自定义 |
| [05-share-code.webp](motion/05-share-code.webp) | 分享码的添加与输入面板 | 分享码 |
| [06-control-centre-en.webp](motion/06-control-centre-en.webp) / [06-control-centre-zh.webp](motion/06-control-centre-zh.webp) | 控制中心四项工具轮播：传文件、开机启动应用、儿童答题锁、内存清理 | 控制中心 |
| [07-closing-living-room.webp](motion/07-closing-living-room.webp) | 官网结尾的客厅场景（静态图，原样复制） | README 收尾 |

使用边界：

- 官网页脚说明这些场景是基于开发版界面截图的 AI 合成画面，不代表兼容承诺；README 在首图下方保留了同样的提示。电视里的分享码、控制中心等界面来自开发版截图，界面语言为中文。
- 传统首页是生成的示意图，片名、海报和人物均为虚构，不对应任何厂商；README 在对比动图下方注明。
- 第三方应用名称和图标仅用于展示其在 GenTV 中的样子，不表示合作或背书。
- 尺寸、字节数与 SHA-256 记录在 [MANIFEST.md](MANIFEST.md)。

## 桌面对比图

两张图取自 [gentv.me](https://www.gentv.me/) 首页的桌面对比模块，由官网的 WebP 原图无损转换为 PNG，没有裁切或改动像素。2026-12-02 起 README 改用 [motion/03-ad-free-compare.webp](motion/03-ad-free-compare.webp)，这两张保留为静态素材。

| 文件 | 内容 |
|---|---|
| [01-traditional-tv.png](comparison/01-traditional-tv.png) | 传统电视桌面（生成图，片名、海报和人物均为虚构，不对应任何厂商） |
| [02-gentv-home.png](comparison/02-gentv-home.png) | GenTV 桌面（森林晨雾壁纸，Play 商店获得焦点） |

## 项目介绍图

| 文件 | 用途 |
|---|---|
| [01-project-cover.png](overview/01-project-cover.png) | 原 README 首屏（2026-12-02 起改用 motion/01-hero-en.webp）：电视桌面 + 手机遥控器 |
| [01-project-cover-zh.png](overview/01-project-cover-zh.png) | 原中文 README 首图（2026-12-02 起改用 motion/01-hero-zh.webp）：按用户参考图替换为哔哩哔哩、云视听极光、奇异果 TV |
| [02-wallpaper-gallery.png](overview/02-wallpaper-gallery.png) | 八种壁纸桌面总览 |
| [03-phone-companion.png](overview/03-phone-companion.png) | 手机首页、遥控器、桌面管理三场景拼图 |
| [04-github-social-preview.png](overview/04-github-social-preview.png) | GitHub 仓库 Social preview，1280 × 640 |
| [05-tv-showcase.png](overview/05-tv-showcase.png) | TV 桌面大图展示 |
| [06-readme-wallpapers.png](overview/06-readme-wallpapers.png) | README 正文精选四种壁纸，较八图总览更便于阅读 |

## TV 桌面原始截图

全部为 1920 × 1080 的 Android TV 模拟器实际截图，运行本项目源码构建的 Debug 应用。通过应用现有主题配置接口切换本地壁纸后，直接 screencap 捕获；没有把壁纸后期贴到桌面上。

| 文件 | 壁纸 |
|---|---|
| [01-alpine-lake.png](screenshots/tv/01-alpine-lake.png) | 雪山湖泊 |
| [02-abstract-silk.png](screenshots/tv/02-abstract-silk.png) | 蓝色抽象丝绸 |
| [03-desert.png](screenshots/tv/03-desert.png) | 沙漠落日 |
| [04-forest.png](screenshots/tv/04-forest.png) | 森林晨雾 |
| [05-milky-way.png](screenshots/tv/05-milky-way.png) | 银河夜空 |
| [06-autumn.png](screenshots/tv/06-autumn.png) | 秋日湖畔 |
| [07-winter.png](screenshots/tv/07-winter.png) | 冬日雪景 |
| [08-aurora.png](screenshots/tv/08-aurora.png) | 极光 |

## 手机界面预览

[screenshots/phone/](screenshots/phone/) 下 5 张图由当前源码的 Robolectric/Roborazzi 测试重新渲染。它们是真实界面代码的测试状态图，不是实机连接成功的证据。设备名称、应用列表和状态为测试夹具；没有使用连接中的真实手机或真实电视资料。

## 来源与使用边界

- TV 源码版本：3.7.0/code22；手机源码版本：3.7.1/code17。手机英文“应用精简”文案修正后重新渲染首页。
- TV 截图使用专用只读模拟器实例，拍摄完成后已关闭。其他设备没有被安装或修改。
- 前 7 套壁纸是 GenTV 自有的 AI 生成壁纸，由在线壁纸服务提供，源文件不随仓库发布。极光来自仓库中的 `phone/framework/data/themes/scenes/wallpapers/04-aurora.jpg`，来源与许可见 [第三方声明](../../../THIRD_PARTY_NOTICES.md)。
- 桌面使用应用支持的配置：每行 5 个应用、程序坞背景透明度选项 30%（`columns=5`、`dock_opacity=30`）、本地壁纸、10% 壁纸遮暗、关闭应用背景画；图中布局属于一种可配置展示，不代表每次首次启动的默认布局。
- 第三方应用名称和图标用于展示其在 GenTV 中的识别效果，不表示合作或背书。图片不代表所有电视机型均通过验收。
- overview/ 是截图外部排版形成的介绍效果图，截图只做等比缩放；screenshots/ 是原始界面画面。PNG 已做无损压缩。
- [DESIGN.md](DESIGN.md) 记录视觉方向；[MANIFEST.md](MANIFEST.md) 记录尺寸、字节数与 SHA-256。

## README 引用示例

从仓库根 README 使用：

```markdown
![GenTV project overview](docs/media/readme/overview/01-project-cover.png)
![GenTV wallpaper gallery](docs/media/readme/overview/06-readme-wallpapers.png)
![GenTV Remote interface previews](docs/media/readme/overview/03-phone-companion.png)
```

社交预览图需要在 GitHub 仓库设置中手动选择；本次没有修改远端设置。

## 中文首图编辑说明

`overview/01-project-cover-zh.png` 使用 imagegen 按用户提供的图标参考编辑，替换电视程序坞中的最后三个图标，去除标注框，作为中文 README 首图。它是编辑后的宣传效果图，不是未经编辑的模拟器原始截图；英文首图与 screenshots/ 中的原始截图保留。编辑指令：仅替换指定三个应用图标，保留其余布局、文案与手机画面。图片左下角的标注已改为「Promotional image: edited TV emulator capture + phone UI test render」，与编辑情况一致。
