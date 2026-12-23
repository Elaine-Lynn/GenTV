# TV 自更新主备发布

客户端先请求构建配置 `API_BASE_URL` 下的 `update?platform=tv`。主请求或清单校验失败后，立即请求一次 GitHub 备用，不等待下次自动检查；主备均失败后结束本次检查。备用固定地址：

https://raw.githubusercontent.com/Elaine-Lynn/GenTV/update-manifest/config.json

主备 JSON 格式相同，均包含版本、包名、下载 URL、SHA-256、正式证书摘要、最低系统版本、文件大小和更新策略。备用的下载地址必须是本仓库的 GitHub Release 附件，不能指回主服务器。

可选字段 `releaseNotes` 是给电视更新弹窗显示的纯文本对象，例如 `{"zh":"修复壁纸\n改善焦点","en":"Fixed wallpaper\nImproved focus"}`，至少提供一种语言。电视按 GenTV 当前界面语言优先选中文或英文，缺少首选语言时显示另一种。主备清单都可以省略此字段。

备用清单的 `minSdk` 不低于 24（发布脚本自动抬高，主清单仍是 APK 自己的最低版本）。备用是所有版本共用的静态文件，而 3.7.28 之前的版本在 Android 7.0 以下无法完成应用内更新、在 5.0 及以下还会在更新页崩溃；主服务器按 User-Agent 区分，见 `server/wallpaper/README.md`“按系统版本选择性推送”。3.7.28 及以后的电视在 Android 7.0 以下只是暂时收不到备用通道的更新，主通道恢复后照常收到。

支持 `gentv-tv-v<versionName>-code<versionCode>.apk`，兼容早期 `gentv-tv-<versionName>.apk`。路径必须与清单的版本一致；只接受本仓库 HTTPS 地址，以及 GitHub 官方附件存储域名的受控跳转。包名、版本、SHA-256 和签名验证均保留，不绕过 TLS。

主清单成功但主 APK 下载失败时，额外读取一次备用清单；只有 versionCode 和 SHA-256 与已选版本相同，才切换 GitHub 下载一次。失败后停止，不循环重试。“立即”指主请求判定失败后没有额外等待；连接、读取和系统 DNS 查询自身仍有耗时。首页自动检查频率保留，手动检查和自动检查使用同一主备流程。

## 正式发布

先修改正式版本号、提交并推送版本代码，再使用同一正式签名构建 `:app:assembleRelease`。发布前工作区必须干净。发布需要 Android SDK、私有签名配置和已认证的 GitHub CLI（或 `GH_TOKEN`，需本仓库 contents 写权限）。私钥和 Token 不上传。`v3.7.18` 使用仅匹配该 tag 的 GitHub Actions：服务器先暂存并校验正式 APK 与许可证包，推送 tag 后由工作流下载同一文件、核对摘要并创建 Release；确认公开附件后，再通过 SSH 更新 `update-manifest` 分支和主服务器清单。

```sh
# 仅生成文件，不上传。官网和 EmotnStore 渠道的下载地址来自 API 地址；不需要这两个渠道时改加 --skip-channel-builds。
GENTV_API_BASE_URL=https://your-api.example/tv/ \
  python3 tools/publish_tv_release.py --prepare-only

# 默认同步 GitHub，再部署主服务器；API 地址来自部署配置。
GENTV_API_BASE_URL=https://your-api.example/tv/ \
  python3 tools/publish_tv_release.py --host admin@your-server
```

`work/tv-release-github/<versionName>/` 输出正式 APK、`config.json`、`SHA256SUMS.txt` 和含许可证的分发 ZIP。流程如下：

用 `--release-notes-md <文件>` 可直接读取 UTF-8 的 GitHub Release Markdown。工具以独立的 `## English summary` 标题分隔中英文（忽略大小写），移除文首标题和版本元信息，将小标题、列表及常用行内格式转成纯文本。没有英文分隔标题时，清洗后含汉字的正文归入 `zh`，否则归入 `en`。至少须有一门非空正文。

也可使用 `--release-notes-file <文件>` 读取根对象包含 `zh` 和／或 `en` 字符串的 UTF-8 JSON。这两个参数互斥。常规发布省略两者时不写入 `releaseNotes`。指定文件后，同一份 `releaseNotes` 会写入主备清单。主接口响应和备用文件各自最多 65,536 UTF-8 字节，包含 JSON 转义和格式化开销。

1. 验证正式 APK 和签名，用实际大小、摘要和版本生成独立 GitHub 配置。
2. 上传附件到对应 `v<versionName>` Release，新 Release 先建草稿再公开；拒绝覆盖内容不同的已发布附件。
3. 匿名下载核对 GitHub APK，成功后更新 `update-manifest` 分支根目录的 `config.json`。
4. 将同一 APK 上传主服务器，并原子替换主清单；任一步失败会报错，不能声称主备全部发布成功。

主服务器另放两个渠道包：官网（`UMENG_CHANNEL=homepage`，`<API 地址>homepage/`）和 EmotnStore（`UMENG_CHANNEL=EmotnStore`，`<API 地址>emotnstore/`）。每个目录有版本化 APK、`latest.apk` 和 `latest.json`，不进入应用内更新清单。脚本从当前提交构建这两个包，做与主包相同的检查并核对渠道名，保存在 `work/tv-release-channels/<versionName>-<提交>/`；同一提交重试时复用，不重新编译。主包仍是事先构建并测试过的 `app-release.apk`，渠道构建后会恢复原文件。`--skip-channel-builds` 不处理这两个渠道。

`--github-only` 只发布 GitHub，不构建渠道包。`--server-only` 用于明确的主服务器恢复操作。恢复时省略两个更新日志参数，优先沿用当前主清单的更新日志，再查找仓库发布目录的主备清单，两者均须匹配 `versionCode` 和 APK 的 `sha256`。新发布不能用本地重编译的同版本 APK 替换已经发布的正式附件；下一版应递增版本号。重试发布时使用同一批产物。

早期的 `server/wallpaper/update-fallback.json` 仍保留给旧客户端，新客户端改用根目录 `config.json`。旧 APK 需要升级一次包含新主备逻辑的主包；修改服务器不能给旧 APK 添加备用代码。

## 验收

检查主请求成功时不访问备用；主请求 DNS、HTTP、JSON 或签名错误时，确认备用只调用一次。验证手动和自动检查、主下载失败后同版本备用下载。摘要不符、版本不符、跨站重定向和不同证书均应被拒绝。

GitHub 在部分网络也可能不可达，备用不保证每个网络都能使用。发布脚本在公开下载无法验证时不会更新备用清单。初次启用新路径可以引用现有公开正式附件，但必须核对其版本、大小、摘要和证书；不能指向本地测试包。
