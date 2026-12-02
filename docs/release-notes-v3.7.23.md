# GenTV TV v3.7.23 更新日志

电视版 `com.gentv.tv` · 版本 3.7.23 / code45 · 最低 Android 4.2（API 17）· 沿用正式签名证书。手机版版本不变。

## 更新内容

### 友盟统计恢复

- 3.7.19 至 3.7.22 的正式包构建时没有带上友盟 AppKey，友盟统计没有上报。3.7.23 使用新的友盟 AppKey，恢复上报。
- 没有 AppKey 的构建（本地和 CI 构建）不再以空 AppKey 启动友盟；发布工具会核对正式包内带有配置的 AppKey，缺少时拒绝发布。
- 隐私说明更新为当前行为：正式版的 GenTV 使用统计和友盟统计始终开启，设置中没有关闭开关（自 3.7.21 起）。

## 发布信息

此更新为可选更新，`forceUpdate=false`。正式签名 APK 的大小、SHA-256 与验证结果在发布时补充。

English summary: GenTV TV 3.7.23 (code 45) restores Umeng U-App analytics with a new AppKey; release builds 3.7.19 to 3.7.22 were built without one and reported nothing. Builds without an AppKey no longer start Umeng, and the release publisher refuses an APK that lacks the configured AppKey. The privacy notice now describes the always-on GenTV and Umeng statistics. The phone app is unchanged.
