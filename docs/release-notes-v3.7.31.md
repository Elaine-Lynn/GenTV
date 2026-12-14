# GenTV TV v3.7.31 更新日志

电视版 `com.gentv.tv` · 版本 3.7.31 / code53 · 沿用正式签名证书。手机版版本不变。

## 更新内容

- 修复部分设备下载动态壁纸到 100% 后提示失败的问题：视频预览图解码失败时保留已下载的视频，并使用静态预览回退；播放解码异常时保持首页可用。
- 完善扩展、分享码与局域网文件安装的交接流程，优先使用系统安装会话，并保留兼容安装界面；避免在页面离开或取消安装后再次弹出安装器。
- 将首页应用信息与横幅加载移到后台，完善加载结果、页面关闭和取消任务的处理，减少卡顿与生命周期异常。
- 优化视频壁纸的暂停、恢复与资源释放，完善航拍屏保异常处理及旧缓存清理。屏保仍最多占用两个视频槽位、512 MiB。
- Gen 扩展目录新增 NewPipe、TVBox 和 LocalSend，并补充预览截图。插件独立更新，各插件的系统要求以详情页为准。

## 发布与验证

- 标准可选更新：`updatePrompt=standard`、`forceUpdate=false`。
- 正式 APK 为 6,243,261 字节；SHA-256：`dc9a9e94372c8904f64b16ef6d14a7d5e9a6fc4de91c016fca7dd4d95f18e3ab`。
- Release 构建、lintRelease 和 684 项单元测试通过；仓库检查、服务端及发布工具测试通过。
- 交付的 3.7.31 正式 APK 已在 DBBOX5C（Android 11）和 Sony BRAVIA_PJ_XS1（Android 14）完成覆盖升级、首页/控制中心/扩展目录冒烟测试及安装后 APK 摘要核对；桌面配置和原默认 Home 保持不变。
- 同一功能代码的候选包已在 Android 11、12、14 的四款设备完成设置、网络、输入源、显示、视频容错及应用内安装回归；另在 Android 9 设备完成视频导入、播放首帧及异常容错验证。
- 真机回归包含视频场景及扩展页各五轮往返、取消安装后 17 秒不再弹出、测试插件实际安装与卸载；各项覆盖以设备测试记录为准。保留原默认 Home。
- Android 4.2 / 4.4、知麻 Z2、Direct Boot 锁定启动、持续高负载、满容量缓存淘汰及真实 HDMI/CEC/实体遥控器行为未在本轮完整验证。

English summary: GenTV TV 3.7.31 (code 53) keeps downloaded video wallpapers when preview decoding fails, improves installer handoff and cancellation, moves Home app metadata work off the main thread, and hardens page and video lifecycle cleanup. The community catalogue adds NewPipe, TVBox and LocalSend. This is an optional update; the phone companion is unchanged.
