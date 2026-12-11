# GenTV TV v3.7.30 更新日志

电视版 `com.gentv.tv` · 版本 3.7.30 / code52 · 源码最低 Android 4.2（API 17）· 沿用正式签名证书。手机版版本不变。

## 更新内容

- 首页新增音乐扩展内容：播放与暂停、上一首和下一首、专辑封面、进度和同步歌词。支持汽水音乐 TV，插件目录仅向 GenTV 3.7.30 及以上展示该插件；插件本身需要 Android 8.0 及以上，并要求 GenTV 为系统默认桌面。
- 扩展内容改为等待实际回调，不再因超过一秒而提前结束连接；完善加载中、无播放状态和重复点击的处理，减少歌词变化时的布局跳动。
- 优化首页扩展宫格、内容刷新和焦点恢复，减少封面闪动。Gen 扩展目录新增 BBLL、Material Files 等条目，并更新 CloudStream 适配版；插件 APK 独立更新。
- 补全多个品牌的系统设置、网络、显示及输入源入口，修复 DBBOX5C 输入源选择框无法弹出的问题，增加部分设备的原生背光控制。具体入口取决于设备固件，无法使用时继续尝试系统或厂商入口。
- 优化 Sony 电视的默认桌面识别与 CEC 唤醒处理，并完善部分机型的 HDMI 映射和输入源过滤。
- 航拍屏保最多保留两个视频缓存槽位（未完成下载也占一个槽位），总量不超过 512 MiB；启动时清理旧缓存，超限先删除最早完成的内容。复用完整视频并支持安全断点续传，减少重复下载和空间占用。
- 在线壁纸目录新增分类视频，保留现有分类选择方式。

## 发布与验证

- 更新方式：标准可选更新，`updatePrompt=standard`、`forceUpdate=false`。
- 正式 APK 为 6,237,778 字节；SHA-256：`dc745e3c48b9cb7011f657b5d963f0c7acb74c61753b8487bf4f9e42ed96a163`。
- Release 构建、lintRelease 和 644 项单元测试通过。缓存策略的 19 项单元测试通过。
- 同一字节的正式 APK 已在 DBBOX5C（Android 11）、DBX5（Android 11）、Sony BRAVIA VH1（Android 12）和 Sony BRAVIA_PJ_XS1（Android 14）上完成安装、启动、Settings、网络、输入源、显示、扩展目录、壁纸目录及各五轮首页/控制中心往返检查；原默认 Home 保持不变，未发现新的 GenTV 崩溃日志。
- DBBOX-A3 现有包签名不同，未卸载或覆盖，不计入通过设备。
- 音乐实际播放、同步歌词、超过一秒的真实插件回调、真实 HDMI 画面与声音、CEC 唤醒、实体遥控器、重启和未出现品牌的背光入口尚未完成本轮实机验证。Android 4.2 真机兼容仍待验证；声明最低 API 不等于全部设备兼容。
- 主更新清单最低 API 17；现有服务策略继续对 3.7.28 之前的客户端使用 API 24 推送门槛，GitHub 备用清单也为 API 24。3.6.x 保留原兼容通道。

English summary: GenTV TV 3.7.30 (code 52) adds music Home content and waits for actual extension callbacks, improves loading and lyric layout, keeps grid artwork steadier, expands native settings/display/input routes, and bounds aerial caching to two video slots and 512 MiB with reuse and safe resume. The Gen Extensions catalogue adds and updates community apps, including Qishui Music TV for GenTV 3.7.30+. The official APK passed targeted checks on four Android 11–14 TVs/boxes without changing their default Home. Real music playback, slow provider callbacks, CEC, physical HDMI signals, remote/reboot behaviour and Android 4.2 hardware remain outside this validation. The phone companion is unchanged. This is an optional update.
