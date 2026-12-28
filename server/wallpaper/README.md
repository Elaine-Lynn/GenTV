# GenTV 壁纸接口

官方接口入口：https://api.gentv.app/tv/wallpaper。独立 Gunicorn 服务监听127.0.0.1:18765，Nginx通过专用 locations 配置暴露壁纸、更新与受限写入接口。

```json
{"wallpapers":[{"id":"content-version","url":"https://api.gentv.app/tv/wallpapers/coast.jpg?v=content-version"}],"intervalSeconds":120}
```

- `GET /tv/wallpaper`：按文件名顺序返回最多100张图片；目录为空时返回空数组。
- `GET /tv/wallpapers/<filename>`：只读图片。支持jpg/jpeg/png/webp；列表忽略隐藏文件、软链接、空文件和超过8 MiB的文件。
- 支持HEAD、ETag；不提供上传或管理写接口。
- 生产图片目录：`/srv/gentv/wallpaper/media`。运行时图片不提交代码仓库。
- 建议1920×1080横图。添加、删除、覆盖图片后，下次客户端清单刷新自动生效（3.3起最多每6小时检查一次）；版本 URL 使用图片内容的 SHA-256；仅修改文件时间或重新部署相同内容不会让客户端重新下载。
- 生产Nginx直接服务该专用目录，目录必须只放可公开图片；其余源码保存在Web根目录外。

## Gen 扩展目录

- `GET /tv/extensions`：电视「Gen 扩展」页的目录，只列出已上线、经过审核的 GHCP 1 应用。字段为 `id`、`package`、`source`（`official` / `community`）、中英文 `name`、`summary`、`description`、`author`、`tags`，可选 `versionName`，以及 `screenshots`（`url` 带内容版本 `?v=`、`caption`）。
- 展示信息也由目录提供，电视端不内置任何应用的封面、文案、分类或顺序。条目按 `catalog.json` 中的顺序显示：Gen 天气、云相册、TVBee市场、TVBee助手固定在前，其余按累计下载次数从多到少排列（2026-12-23 按 Nginx 日志中各应用全部版本的 APK 请求数统计；CDN 会缓存 4 小时，次数是下限，只用于比较先后）。顺序不会自动更新，新条目加在末尾。可选字段：
  - `icon`：封面图，建议 16:9。不填时使用镜像从 APK 中提取的横幅或图标。
  - `category`：`entertainment`（影音娱乐）、`home-media`（家庭媒体）或 `tools`（生活工具）。不填时只出现在“全部”中。
  - `headline` 与 `intro`：预览区的标题（最多 40 字）和介绍（最多 120 字，可换行），两者须同时提供。不填时显示 `name` 和 `summary`。
  - `requirement`：安装前显示的使用要求；`notice`：始终显示的提示。各最多 80 字。
  - 上述文案都须同时提供英文 `…En`，否则条目不合规。
- 3.7.33 至 3.7.37 按 `id` 使用内置的封面、文案和分类，不读取这些字段。TVBee市场 因此从 `xingxuan-tv` 改用 `tvbee-store`，以免这些版本继续显示旧封面；不要改回旧 ID。
- `GET /tv/extensions/<文件名>`：目录截图，只读，单张不超过 2 MiB。
- 服务从 `EXTENSIONS_DIR` 指定的目录读取 `catalog.json` 和同目录中的截图。未设置时读取服务目录下的 `extensions/`。缺少截图或字段不合规的条目不会出现在接口中。
- 电视端保存最后一次成功的目录供离线显示，没有内置的示例列表；目录不可用时只显示“暂时无法连接”。
- 可选 `minHostVersion` 指定插件所需的最低 GenTV 版本（严格的三段数字版本，例如 `3.7.30`）。服务按既有 `User-Agent: GenTV/<版本>` 做数值比较：低于门槛、未提供版本、格式不明的请求均不返回该插件；未配置门槛的原有插件保持可见。新版电视端读取在线或离线目录时也会再次筛选。
- 目录响应使用 `Cache-Control: private, max-age=600` 和 `Vary: User-Agent`；ETag 根据筛选后的响应内容生成，不能跨 GenTV 版本复用新旧列表。
- `gentv-extension-mirror.timer` 每 5 分钟检查待同步任务。每个仓库的资料每 24 小时刷新，自动镜像的 Release 正常每 2 小时检查，失败后 30 分钟重试。每轮最多发出 4 个 GitHub API 请求，滚动 60 分钟最多 48 个，待查条目按到期时间顺延。同步状态和请求额度持久化在 `/var/lib/gentv-tv/extension-mirror/`，服务重启和手动触发共用同一额度。
- 同步发送上次的 ETag，`304` 继续使用已保存的数据。遇到 GitHub 限流，按 `Retry-After` 或 `X-RateLimit-Reset` 暂停，有连续失败时延长等待。目录接口只读本地索引，Nginx 从同一个 `/tv/releases/` 前缀提供镜像 APK。固定托管 APK 只同步仓库资料。
- 镜像只接受最新正式 Release 的唯一 APK。服务器通过 `aapt` 和 `apksigner` 检查包名、版本号、签名，并核对 GitHub 提供的大小和 SHA-256。校验失败保留上次成功的下载；同一个 APK（按 SHA-256）首次失败后最多再重试 3 次，之后不再下载，条目名列在同步结果的 `rejected` 中，直到上游换了文件或目录中审核的仓库、包名、证书有改动。网络中断不计入次数。没有成功同步过的条目仍显示，但没有安装包。
- 镜像按 SHA-256 命名，重复同步不重复下载，旧 APK 从被替换或下架起保留七天。镜像目录预算为 4 GiB，并保留至少 2 GiB 磁盘空间。部署前安装 `aapt`、`apksigner` 及 Java 运行时，首次上线前运行 `sudo systemctl start gentv-extension-mirror.service` 预热。已发布的 3.7.31 支持相同的下载路径，但仍有自身的 128 MiB 上限。
- `apk.minSdk` 是当前安装包声明的最低 Android API。镜像同步验证 APK 时读取该值；部署后的首轮同步从已有镜像和手动托管的 APK 回填，按 APK SHA-256 识别文件，无须重新下载。读取失败时暂不返回该字段。
- 汽水音乐 TV 使用 `music_player` 首页内容模板。当前正式版 3.7.29 不支持该模板，因此目录门槛设为 **3.7.30（含）**；新版 GenTV 发布前，对现有正式版保持隐藏。插件本身需要 Android 8.0+。v1.0.2（code 4）的 GitHub Release APK 已核对文件摘要和签名，原样托管在 GenTV 下载服务，以免服务器访问 GitHub API 被限流时无法安装；目录保留项目链接，后续更新需同步托管文件及固定元数据。

## 自动识别天气城市（3.7.18 兼容）

电视版 3.7.18 使用的可选高德 IP 定位代理 `GET /tv/location` 与配置见 [高德自动城市配置](../../docs/amap-city-location.md)。之后的版本不再请求它；Key 仅放在服务端环境变量 `AMAP_WEB_SERVICE_KEY` 中。

## 本地运行与测试

```sh
python3 -m unittest discover -s server/wallpaper -v
mkdir -p work/wallpaper-state
GENTV_STATE_DIR="$PWD/work/wallpaper-state" WALLPAPER_DIR=/path/to/images PUBLIC_BASE_URL=http://127.0.0.1:18765/tv python3 server/wallpaper/app.py
```

命令行WSGI服务用于本地联调；生产使用requirements.txt锁定的Gunicorn。本地写入状态放在忽略目录 work/，避免普通用户无法写入默认 /var/lib/gentv-tv。HTTP 回环地址仅用于服务端本地测试，不能直接作为正式客户端要求的 HTTPS API 基址。

## 部署与回滚

服务器先安装python3-venv。源码包包含app.py、requirements.txt、deploy/中的service和Nginx locations；可选seed/coast.jpg仅在目标目录尚无同名图片时安装。上传到磁盘目录/var/tmp，计算SHA256后执行：

```sh
sh install-on-server.sh /var/tmp/wallpaper-source.tar.gz <sha256>
```

部署脚本创建版本目录`/srv/gentv/wallpaper/releases/<UTC timestamp>`与current软链接。服务配置位于/etc/gentv-wallpaper.env、/etc/systemd/system/gentv-wallpaper.service；Nginx新增snippet，并仅在已配置证书的 api.gentv.app HTTPS host中引入。修改前备份vhost，nginx -t失败立即恢复，不reload错误配置。

需要撤销服务时，只停止gentv-wallpaper，不停止Nginx或网站。每次部署的previous-current.txt记录上一个源码目录；切回该软链接并重启服务即可回滚代码，图片目录保持独立。

更新图片应先上传到/var/tmp，再安装到媒体目录的临时文件，最后原子改名；勿把私钥、源码或设备资料放入公开媒体目录。

客户端按完整版本 URL 持久缓存图片，磁盘图片上限 64 MiB、最多 100 张。普通轮播只读取完整本地缓存；清单移除图片或返回空列表不会立即删除仍可用的图片。

- 清单成功检查（含空列表、304）后最多每 6 小时检查一次，持久保存 ETag 并发送 If-None-Match。失败按 1、2、4、6 小时退避；时间回拨不触发密集请求。
- 每个 24 小时预算窗口最多读取 16 MiB 图片响应体，失败和中断也计入。每次请求前持久预留 8 MiB，结束后退还未读取部分；进程异常结束保守保留预留额度，重启不重置预算。HTTP/TLS 头部与清单流量不计入图片预算。
- 每个轮播周期最多尝试一张新图。缓存满后，每 24 小时最多一次补入新图，按需淘汰最久未访问的图片，并保护当前显示图片。因最大图片预留或预算不足，可能暂时不再补入较小图片。
- 对仍在清单中的已成功下载版本保留记录，被淘汰后不再循环下载；URL 版本变化才重新作为新图。坏图和下载失败按 1、2、4、8、16、24 小时退避，并跨重启保留。
- 调试夹具使用独立 wallpapers-test 目录与更短清单刷新周期，正式包不包含此入口。

以上客户端规则需要新版 TV APK。内容哈希版本需要同时部署本目录的服务端代码；首次从旧的时间戳版本迁移到内容哈希版本会发生一次 URL 变化，下载仍受预算限制。

## 3.4 统计与更新

- `GET /tv/update?platform=tv` 读取 `/var/lib/gentv-tv/update.json`，包含版本、包名、下载地址、APK 与证书摘要、`minSdk`、大小和更新策略。可选的 `releaseNotes` 对象用 `zh` 和／或 `en` 提供更新内容纯文本，正常路径和旧 SDK 分流均透传，由电视按界面语言选用。主备清单响应各自最多 65,536 UTF-8 字节，发版输入见 [TV 自更新主备发布](../../docs/tv-update-backup.md)。手机使用 `platform=mobile`（或无参数），对应独立的 `update-mobile.json`；缺少清单返回 503，避免把电视包推给手机。
- TV 更新响应因 `releaseNotes` 超过 65,536 字节时，服务端重新序列化并省略日志，继续提供 APK 更新元数据。
- 暂停推送：`/var/lib/gentv-tv/update-hold.json` 以 versionName 为键，值是该版本自己的正式清单。User-Agent 为 `GenTV/<该版本>` 的电视收到自己的清单，判断为已是最新，不会弹出更新页；未列出的版本仍读取 `update.json`。键与清单里的 `versionName` 不一致的条目会被忽略。删除该文件即恢复推送。2026-12 用于暂停向 3.7.12～3.7.26 推送：这些版本的更新页会在 `UiFont.get` 崩溃。
- 按系统版本选择性推送：服务器看不到电视的 Android 版本（User-Agent 只有 `GenTV/<版本>`），但每个版本都会在设备上核对清单的 `minSdk`，系统低于它时静默跳过，不打开更新页。3.7.28 之前的版本在 Android 5.0 及以下打开更新页会崩溃（字体 XML 在这些系统上丢失属性），在 Android 7.0 以下装不上应用内更新（安装器打不开 `content://`）。因此 User-Agent 低于 `GenTV/3.7.28` 的电视收到的清单 `minSdk` 会被抬到 24，3.7.28 及以后按 `update.json` 原样返回（`app.py` 的 `sdk_floor`）。GitHub 备用清单是所有版本共用的静态文件，固定写 24（`tools/tv_update_backup.py`）。Android 7.0 以下、仍在旧版本的电视无法通过应用内更新升级，需要手动或用手机助手安装 3.7.28 及以后的版本。
- APK放在 `/var/lib/gentv-tv/releases/`，通过 `/tv/releases/` 只读访问。客户端只接受同API前缀HTTPS地址、最大8 MiB、匹配SHA256、同包名、同签名且版本严格递增的APK；用户确认下载，再由Android确认安装。
- `POST /tv/stats` 接收 `{ "event":"session", "versionCode":13, "foregroundSeconds":42 }`；仅按UTC日期和版本累加会话数与秒数，SQLite位于 `/var/lib/gentv-tv/stats.sqlite3`。不保存请求原文、设备ID、安装ID或应用列表；该路由关闭Nginx访问日志。不提供公开统计读取接口。
- 统计默认关闭，可在控制中心“更新与使用统计”开启。仅在前台会话结束时发送，失败丢弃；不是唯一用户数或新增设备数。桌面进入前台时每天最多检查一次更新；无后台服务。
- `api.gentv.app.conf` 要求先配置域名DNS和TLS证书。`StateDirectory=gentv-tv` 由systemd创建可写数据目录；代码和媒体目录仍保持独立。

## 更新提醒强度（电视）

电视清单用 `updatePrompt` 选择提醒强度，缺省或无法识别时按 `standard` 处理。发布时用 `tools/publish_tv_release.py --update-prompt <档位>` 写入，未指定即为 `standard`。

| 档位 | 行为 | 适用 |
|---|---|---|
| `badge` 弱提示 | 不弹窗；首页右上角设置按钮和控制中心“软件更新”显示小红点，用户自行进入更新 | 高频小版本，减少打扰 |
| `standard` 标准（默认） | 首页每天检查一次，有新版本时弹出更新窗口；可“稍后”，也可“此版本不再提示” | 默认 |
| `persistent` 半强制 | 弹窗可“稍后”，但没有“此版本不再提示”；未更新时每次开机都会再弹 | 需要尽快覆盖的版本 |
| `force` 强制 | 弹窗无“稍后”，返回键和点外部均不能关闭，更新后才能正常使用 | 重大 BUG |

所有档位在有新版本时都显示小红点，升级完成后自动消失。“此版本不再提示”只对该 versionCode 生效，更新的版本会再次提示。

兼容字段 `forceUpdate`（布尔值）和 `minSupportedVersionCode`（非负整数，不能超过最新 versionCode）仍然有效，且优先于较低档位：仅在最新版本比本机新时生效，forceUpdate=true 强制所有旧版本升级；本机 versionCode 低于 minimum 时强制对应旧版本。`force` 档位由发布工具同时写入 `forceUpdate=true`，使不认识 `updatePrompt` 的旧客户端同样强制；旧客户端对其他三档均按原有方式弹出可关闭的提示。强制命中后缓存要求（24 小时租约，到期需重新验证），返回桌面会重新提示；系统 Home、系统设置和 Android 安装确认仍由系统控制。无效策略被拒绝；升级成功的新版本不再阻挡。

## 手机端服务

`POST /tv/events`：64KiB/50条，严格字段与枚举白名单，事件时间限过去48小时至未来5分钟；event_id为UUID，整批校验后单事务写入、去重和按天聚合。session_id仅验证不保存。每个服务进程上限120请求/分钟。原始事件在mobile.sqlite3保存30天；汇总独立保存。

`POST /tv/feedback`：2MiB请求、1MiB解码截图，仅接受JPEG/PNG；兼容手机现有字段和bug/praise/feature/question枚举。写入成功才返回201、success:true；每个服务进程上限12请求/分钟。反馈保存在feedback.sqlite3，保留30天。

两个写接口都不公开数据查询，关闭Nginx访问日志。`gentv-retention.timer` 每日运行清理，避免长期无新请求时旧明细滞留。应用层按进程和来源限流；扩大部署需共享限速存储。

## 3.7 发布运维

`tools/deploy_tv_api.py` 使用版本化源码包部署。首次切换前保存环境、全部 service/timer、Nginx snippet 与 vhost；失败恢复配置、current 和定时器启用/运行状态。部署锁避免并发切换。隔离 Linux 故障注入测试：`python3 -m unittest discover -s server/wallpaper -v`，包含 nginx 失败及切换后健康失败回滚；macOS 跳过 GNU 工具专属测试。

每日 `gentv-backup.timer` 通过 SQLite 在线备份 API 保存所有数据库的完整历史。私有目录 `/var/backups/gentv-tv` 仅管理员可访问，默认轮换最近 14 份。统计库保存为 `analytics.sqlite3.gz`，其余库保留原文件名。每份库独立一致，队列中尚未提交的事件不在快照里。脚本解压、核对摘要，在恢复副本上执行完整性和外键检查，写入含表行数、大小和摘要的 `verified.json` 后才发布。预留至少三倍数据库总大小加 512 MiB，另计历史快照。完整备份含设备映射、服务端密钥、反馈等私密数据，不得公开。生产环境给备份和健康服务设置 `GENTV_REQUIRE_ALL_DB=1` 以要求五个库全部存在。检查 `systemctl cat gentv-backup.service`，确认没有旧的过滤脚本覆盖 ExecStart。

恢复时先在私有隔离目录解压，按清单核对归档 SHA-256、表行数和完整性。选用有完整清单的快照。停写前排空队列，保存当前库和队列，停止相关读写进程后按需替换整个数据库并恢复原属主和权限。保持统计密钥、设备映射、会话和事件一致。不要将旧库的日志文件与恢复库混用。重启后复查上报、报表和健康状态。

`gentv-health.timer` 每五分钟按日历触发，验证 API、数据库可读性、最近 48 小时内的恢复清单及文件大小，检查积压和隔离文件。全库一致性校验由每日备份在副本上执行。部署后检查 `systemctl list-timers gentv-health.timer` 的下次触发时间，以及私有 `health.json` 的 ok 与 checkedAt，超过 10 分钟未更新应告警。失败记录在 systemd 日志，目前未接外部消息通知。

写入端点有 Nginx 入口限流与每来源内存配额；Cloudflare 可信代理网段仅从官方 API 获取并验证 CIDR，Nginx 覆盖客户端传入的来源头。来源仅以随机密钥哈希短暂存在内存，不存入统计表。共享网络仍共享配额。

正式 TV 更新清单增加 `signingCertificateSha256`、`minSdk`、`sizeBytes`。旧 debug TV 客户端使用独立 legacy 清单，参见 `docs/release.md`。提醒强度默认为 `standard`，强制策略默认关闭；客户端只有通过完整清单验证后才接受，强制要求 24 小时后需重新验证。

## 使用统计报表

`/tv/report/` 为独立、带 HTTP Basic 登录的内部报表；`/tv/report/export.csv` 导出所选日期的每日汇总。默认展示截至结束日期的最近 7 天，支持最多 366 天范围。日期按 UTC；当日为未结束的部分数据。无上报填 0，数据库缺失单独标注，损坏或读取失败返回 503。

报表展示电视会话、前台时长、手机启动、连接成功、清理完成、版本与事件分布。报表以 SQLite `mode=ro` 和 `query_only` 读取统计数据，不读取反馈。旧版区域使用 `stats.sqlite3.daily` 和 `mobile.sqlite3.totals`，没有安装 ID，不能计算去重用户或区分测试流量。新版区域使用 `analytics.sqlite3` 的活动记录和限定时间内的事件。此报表不改变客户端采集行为或统计授权。

独立 Gunicorn 服务 `gentv-report` 仅监听 `127.0.0.1:18766`；Nginx 在 API HTTPS vhost 引入 `deploy/nginx-report.locations.conf`。页面与 CSV 均在应用侧登录校验，无配置时拒绝所有访问；响应禁缓存、禁止嵌入、禁止搜索收录，不使用外部脚本或图表 CDN。用户名及强随机密码的 SHA-256 在 `/etc/gentv-report.env`（600），不提交仓库。密码本身只保存在操作者指定的本地凭据文件（600），勿放到公开网站或分享链接内。

```sh
python3 tools/deploy_stats_report.py --host admin@YOUR_SERVER \
  --credentials-file work/stats-report/access.json
```

支持重复 `--ssh-option`，复用已有 SSH 验证，不修改 API 服务、发布清单或数据库。部署创建 `/srv/gentv/report/releases/<UTC>`、独立 venv 和 current 链接，配置变更前备份到 `/var/backups/gentv-report/<UTC>`（700）；Nginx 校验或本机服务启动检查失败时自动还原配置和原服务状态。重复部署保留本地凭据文件以复用密码。

人工回退：使用备份 `previous.json` 的 previous 恢复 current 链接，将快照中的配置放回原路径；`systemctl daemon-reload` 后按 previous 中的 active/enabled 恢复报表服务，`nginx -t` 成功后 reload。首次部署可移除 vhost 的报表 include 并停用该独立服务，其他 API 保持运行。


## Schema 2：新增、活跃、留存与路径

`POST /tv/analytics` 使用严格的 schema 2 字段：`schema_version=2`、`app`（gentv_tv/gentv_mobile）、`app_version`、`android_sdk`、`install_id`（应用私有随机 UUID）、`session_id`、`traffic`（production/test）和最多 50 条 `events`。每条事件包含 event_id、occurred_at（毫秒）、sequence、name、value、foreground_seconds。`android_sdk` 按应用最低系统校验：gentv_tv 为 17–100（Android 4.2 起），gentv_mobile 为 26–100（Android 8 起）；旧 `/tv/events` 仅收手机端，仍为 26–100。服务端把该值记入 `activity.android_sdk`（每天 × 安装 × 版本一行，记最近一次上报值），用于按系统版本统计；该列加入前的历史行与 gentv_agent 行为空。请求最大 64 KiB，事件限过去 48 小时至未来 5 分钟，固定页面/操作白名单，禁止自由文本或硬件标识。累计事件 ID 与会话顺序去重；前台增量仅允许 heartbeat/session_duration 的 0–120 秒，并按 UTC 零点拆分。无后台采集服务。

上报通过校验后，先把经匿名处理的批次写入私有 `analytics-spool/` 并同步到磁盘，返回 204 表示已持久接收。后台默认每 15 秒或达到 256 KiB 时批量入库。每个设备默认每事务 60 条，超出时按上报批次拆分，保留所有已接收事件。总队列上限 16 MiB，写满时返回 503 供客户端重试。进程重启会重放未确认的队列，提交后才删除文件。损坏记录所在文件以 .rejected 隔离，合法行照常入库。检查隔离文件后应及时处置，禁止将内容写入日志。人工排空可用服务账号执行 `python3 analytics.py flush /var/lib/gentv-tv`。旧版不认识队列，回退前须确认队列已排空。

报表默认最近 7 个 UTC 自然日。认证后按应用、流量和日期缓存概览最多 60 秒。按需加载路径和功能事件时，后台在服务私有临时目录中创建一份 SQLite 在线副本，完成统计后清除，路径和功能事件汇总缓存 5 分钟。页面在计算期间每 10 秒刷新一次。报表主机需为临时副本及排序预留两倍统计库大小加 512 MiB 的磁盘空间。次日、第 7 日和第 30 日留存按去重身份合并计算，可覆盖所选新增区间之后的已完成观察日。

新数据存入独立 `analytics.sqlite3`，旧 `stats.sqlite3` 与 `mobile.sqlite3` 保持原口径，不混合安装指标。install_id 在服务端以 app 命名空间 SHA-256 存储；电视和手机不关联身份。测试/模拟器与正式流量分别聚合，报表默认 production。手机端明细路径与会话保留 30 天。电视端的页面、操作明细只保留 3 天：友盟已有更细的同类数据，自建统计保留每日活动用于当天查看与核对。停留时长与心跳到达时即计入每日活动，其原始行同样只留 3 天，供重传去重（超过 48 小时的事件本就拒收）。按安装实例每日活动保留 400 天，安装首末观测信息在连续 400 天不活跃后删除。每日 retention 定时器清理；数据库自动纳入已有私有备份与健康检查。

存储布局：`events` 以会话编号引用 `sessions`，不再在每行和每个索引里重复应用、安装与会话标识；`event_details` 是带原有各列的只读视图，供报表查询。备份会核对必需表的表名，删除或改名时须同步更新 `backup.py` 的 REQUIRED 清单。早期版本的宽表由 `analytics.py compact <数据库路径>` 转换：写入独立文件，核对行数与累计值后原子替换，原库留作 `analytics.sqlite3.before-compact`，7 天后由 retention 删除。32 MiB 以内的旧库在首次上报时自动转换，更大的由部署脚本在切换后转换，期间上报返回 503，客户端保留队列重试。部署失败会连同旧库一起恢复，转换后的少量上报会丢失。转换期间新旧两份文件并存，需为新文件留出空闲磁盘（模拟线上规模时约为旧库的 8%）。

**升级顺序**：独立部署的报表须先用 `tools/deploy_stats_report.py` 更新到支持新布局的版本，再部署 API；旧版报表无法读取新布局。

口径：新增为首次观测，非实际安装日；DAU/WAU/MAU 为结束日 / 滚动 7 / 滚动 30 天去重安装实例；区间活跃在整个所选区间去重。平均每日活跃时长为区间总秒数除以每天 DAU 之和。会话在首次进入前台或离开超过 30 分钟后开始；后台、电视屏保不计时。每分钟心跳用于持续前台时长和跨日活跃；离开时补计余量。事件失败在进程内短暂重试，队列最多 100 条、24 小时失效，进程终止可能丢失。

D1/D7/D30 为新增队列在准确第 N 天再次活跃的比例，只对已结束的观察日给出结果；未来/进行中日期显示“未到观察日”。路径为同一应用、流量、安装、会话内按 sequence 排序的相邻固定页面/操作，跨上传批次连接，仅展示保留期内（手机 30 天、电视 3 天）与所选范围交集内的 Top 30 转移。新协议没有数据时显示等待，不从旧数据推算。更换版本不改变安装 ID；关闭统计、清除数据或重装会产生新的实例。首次观测与跨流量切换均受采样覆盖影响。

新客户端需重新明确授权，不能继承旧版 `statistics`/`enabled` 授权：电视控制中心提供独立“隐私与使用统计”，不恢复软件更新页已移除的统计区域；手机设置更新说明及测试标记开关。模拟器自动分类，手机 Debug 保持不发送。正式实体测试机需在新统计开启前标记测试。电视 3.7.3/code25 与手机 3.7.2/code18 已发布；用户升级并重新开启统计后才会收到这些新指标，旧版历史不能补算。

## Schema 3：可选 MAC 辅助身份去重

兼容 schema 2；schema 3 仅额外要求 mac_address 字符串。空值、不可读取、错误格式、全零、组播和本地管理 MAC 回退安装 ID。有效 MAC 用 analytics.sqlite3 内随机且持久化的服务器密钥计算 app 命名空间 HMAC；数据库不存原始 MAC。device_aliases 关联安装哈希和设备 HMAC，报表在只读快照内统一解析身份，新增队列取最早观测日，活跃去重而时长、事件、会话仍累加。相同 MAC 的不同应用与测试分组保持独立。映射随安装记录在 400 天不活跃后删除，密钥不随部署更换。备份需保留整个数据库；不要单独重置密钥。缺少映射表的旧数据库仍可只读查询。

两端升级后默认关闭新版统计，用户阅读新说明并重新开启才会发送 MAC。原始 MAC 不进入日志、报表或 CSV。旧版从未上传 MAC 的重装实例无法追溯关联；接口切换也可能影响 MAC，不能宣称精确物理设备数。


### Verified analytics traffic

Anonymous production claims are retained in the unverified view. The first ingest
after upgrading migrates older client-declared production counts to that same
view in one transaction. Test traffic and historical event counts are retained.
The report also applies this distinction before the first ingest on an old database.

A trusted server can sign a production batch with HMAC-SHA256 over its exact
request body and send the lowercase hex digest in `X-GenTV-Analytics-Signature`.
Configure a private, service-owned 0600 key file using
`GENTV_ANALYTICS_GENTV_AGENT_KEY_FILE`, `GENTV_ANALYTICS_GENTV_TV_KEY_FILE` or
`GENTV_ANALYTICS_GENTV_MOBILE_KEY_FILE`. Use different random keys for each app
and keep them on trusted servers. The Agent account platform is the supported
Agent forwarder. Existing Launcher and mobile clients continue to submit to
the unverified or test view while a trusted forwarder is unavailable.

The TV wallpaper picker reads `GET /tv/wallpaper?view=catalog`. It returns
ordered `categories` with localized titles and `items` of kind `image`,
`video` or `shuffle`; it never lists "coming soon" placeholders. Optional
motion wallpapers in `EXTRA_VIDEOS` are published to the media folder apart
from source deployments and appear only once both the video and its
`<name>-preview.jpg` are there. Known stills carry localized titles from
`WALLPAPER_TITLES`, which the legacy rotation manifest also returns. Media paths
are relative to the configured API base. A still wallpaper's `preview` is its
pre-rendered `<name>-preview.jpg` (640x360) when that file is in the media
folder, otherwise the wallpaper itself; previews are served but never listed as
wallpapers. Render them with `python3 tools/make_wallpaper_previews.py
<media folder>` and upload them with the wallpapers. The unqualified endpoint
still serves the legacy image rotation manifest. The deployment archive
includes the default image and its preview, and the kitten loop and thumbnail. Deploy the catalog API before distributing clients that
use it.

## 应用磁贴图（`/tv/app-icons`）

- `GET /tv/app-icons`：`{"icons":[{"package":"com.example.media","url":"https://api.gentv.app/tv/app-icons/<sha256>.png","width":640,"height":360}]}`。只列出服务器上已存在的图片，无数据时返回空数组；带 ETag，`Cache-Control: public, max-age=3600`。
- `GET /tv/app-icons/<sha256>.<png|jpg|webp>`：只读图片，文件名即内容 SHA-256，`immutable` 长缓存。生产由 Nginx 直接从 `/var/lib/gentv-tv/app-icons/files/` 提供。
- `app_icons.py` 使用 `APP_ICON_SOURCE_URL` 配置图标目录来源，通过 `APP_ICON_IMAGE_HOSTS` 限定图片来源域名，并使用 HTTPS 下载。同步时校验包名、PNG/JPEG/WebP 文件头与尺寸，单图上限 2 MiB。请求不携带设备信息，客户端不直接访问上游。
- `gentv-app-icons.timer` 每日运行一次，部署时先同步一次（失败不回滚部署）。新索引在全部图片写入后才原子替换；上游不可用或列表为空时保留旧索引，单张下载失败保留该包上一次的图片，不再被引用的旧文件随后删除。
- 手动同步：`sudo systemctl start gentv-app-icons.service`；本地：`GENTV_STATE_DIR="$PWD/work/wallpaper-state" python3 server/wallpaper/app_icons.py`。

## 分享码

电视通过局域网收到手机发来的链接后，向服务器申请一个 4 位分享码；任何一台 GenTV 输入这个码都能打开该链接。数据保存在 `/var/lib/gentv-tv/share_codes.sqlite3`，由每日备份一并备份。

- `POST /tv/share-codes`，JSON `{"owner":"<64 位十六进制>","name":"…","url":"https://…"}`，返回 201 `{"code","name","url"}`。`owner` 是电视本机随机生成并保存的密钥，服务器只保存其 SHA-256，用来确认删除者；不保存 IP、设备 ID。每台电视最多 4 个分享码（满时 409 `{"error":"full"}`），全站上限 20 万条。
- `GET /tv/share-codes/<code>` 返回 `{"code","name","url"}`，不存在返回 404。大小写不敏感。
- `DELETE /tv/share-codes/<code>`，请求头 `X-GenTV-Owner: <owner>`；只有创建它的电视能删除，其它情况一律返回 404。
- 分配规则：只要还有空闲的 4 位纯数字码就用纯数字；用完后才出现 1 个字母，再用完才 2 个，以此类推。字母不含 I、O。
- 名称 1–15 个字符，链接仅限 http/https，最长 2048 字符，不允许带用户名密码。
- 限流：创建和删除每来源每分钟 12 次，查询每分钟 30 次；Nginx 对该路径关闭访问日志，避免分享码进入日志。

4 位纯数字只有一万个，任何人都可以逐个尝试查询，所以分享码适合分享本来就打算公开的链接，不适合私密内容。
