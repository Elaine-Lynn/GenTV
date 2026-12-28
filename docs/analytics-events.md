# 电视端友盟统计事件

电视版 `com.gentv.tv` 自 3.7.23 起上报到友盟 U-App 的页面和事件。所有取值都是固定的英文标识或非负整数；应用名称、包名、分享码、网址、文件名、输入的文字和原始报错一律不上报；唯一的例外是 `install_page_missing` 带有规范化后的品牌和机型（由 `ProductEvents` 在发送前校验，不符合的事件直接丢弃）。

- 正式版渠道 `GenTV_TV`，调试包渠道 `GenTV_TV_debug`（在友盟后台按渠道筛掉测试数据）。
- 发往 GenTV 自建服务端的统计不变，仍只有 `screen_view`、`action` 等原有词汇；下表事件只发友盟。
- 友盟后台需要先在「事件管理」里添加下表的事件 ID（事件类型选多参数事件），未添加的事件不会出现在报表中。

## 自动统计

友盟 SDK 自带：新增、活跃、启动次数、使用时长、留存、版本、机型、系统版本、地区、网络。

## 页面

页面统计使用手动模式，每个界面进入和离开时记录页面名（友盟「页面分析」和「页面路径」）。同时保留原有事件 `gentv_screen`（参数为页面名）。

| 页面名 | 界面 |
|---|---|
| `home` | 首页 |
| `quick_settings` | 控制中心 |
| `launcher_settings` | GenTV 设置 |
| `home_settings` | 设为默认桌面 |
| `update` | 软件更新 |
| `share_code` | 分享码 |
| `file_transfer` | 传文件到电视 |
| `extensions` | Gen 扩展 |
| `wallpaper_gallery` | 壁纸与屏保 |
| `wallpaper_local` | 本地壁纸选择 |
| `child_settings` | 儿童模式设置 |
| `child_challenge` | 儿童模式答题 |
| `clock` | 时钟屏保 |
| `other` | 跳转用的中转页 |

航拍屏保和翻页时钟屏保不计入页面（被动播放不算使用），由 `screensaver_start` 统计。

## 事件

| 事件 ID | 何时上报 | 参数 |
|---|---|---|
| `gentv_action` | 原有事件：打开应用、打开设置类页面、切换信号源、打开信号源列表 | 取值 `launch_app` / `open_settings` / `switch_input` / `open_inputs` |
| `menu_open` | 打开菜单 | `menu`: `tile`（长按应用）/ `folder_app`（文件夹里长按应用）/ `system_folder`（管理系统应用文件夹）/ `settings`（长按设置按钮）/ `top`（顶栏菜单） |
| `menu_item` | 选择菜单项 | `item`: 菜单项的字符串资源名，如 `tile_uninstall`、`tile_move`、`library_app_info`、`desktop_rename`、`open_on_start_label`、`native_settings`、`dock_edit`、`folder_take_out`、`system_folder_put_back`、`system_folder_off`；系统应用文件夹的「常用」提示为 `system_folder_tip` |
| `top_bar` | 点击顶栏胶囊 | `item`: `network` / `vpn` |
| `quick_panel` | 点击控制中心入口 | `item`: 入口字符串资源名，如 `inputs`、`quick_network`、`quick_display`、`quick_memory`、`quick_extensions`、`quick_gentv_settings`、`tv_settings`、`quick_share_code`；壁纸卡片为 `wallpaper` |
| `share_code` | 分享码各步骤 | `step`: `enter`（`source`: `preset_apps` / `preset_play` / `saved` / `server` / `offline`）、`lookup`（`result`: `ok` / `not_found` / `network`）、`add`（`result`: `ok` / `unavailable`）、`resolve`（`result`: `ok` / `empty` / `play_source` / `fail`，`apps` 应用数，`reason`）、`download`（`result`: `start` / `ok` / `fail` / `cancelled`，`app`，`reason`）、`install`（`result`: `start` / `ok` / `cancelled` / `fail`，`app`）、`play_source`（`result`: `ok` / `unsupported` / `invalid_url` / `not_installed` / `outdated` / `launch_failed`） |
| `extension` | Gen 扩展 | `step`: `allow` / `revoke`；`update`（点击更新，随后按同样的 `download` / `install` 上报）；`download`（`result`: `start` / `needs_permission` / `ok` / `fail` / `cancelled`，`source`: `official` / `community`，`reason`）；`install`（`result`: `ok` / `cancelled` / `fail`，`status` 系统安装状态码） |
| `home_content_show` | 首页图标获得焦点后显示扩展内容（不含刷新） | `template`: `media_row` / `media_grid` / `summary` / `feature` / `channel_preview` |
| `home_content_open` | 点击首页内容卡片 | `template` |
| `update` | 软件更新 | `step`: `check`（`result`: `current` / `available` / `fail`，`trigger`: `manual` / `auto`，`required` 0/1，`level`: `badge` / `standard` / `persistent` / `force`，`reason`）、`auto_check`（首页后台检查，同上，另有 `prompt` 0/1 表示是否弹窗）、`skip`（`result`: `ok`，用户选择此版本不再提示）、`download`（`result`: `start` / `ok` / `fail`，`route`: `primary` / `backup`，`reason`）、`install`（`result`: `start` / `needs_permission` / `fail`） |
| `install_page_missing` | 需要“允许安装未知应用”权限，但电视没有这个授权页（例如部分当贝固件）；GenTV 随后直接打开系统安装界面。每次尝试上报一次，受影响的设备数看独立用户数 | `source`: `update` / `file_transfer` / `extension`；`model`: 品牌和机型，如 `dangbei.dbb3_pro` |
| `memory_cleanup` | 内存清理结束 | `result`: `ok` / `fail`，`method`: `direct`（Android 13 及以下）/ `adb`，`freed_mb` 释放的 MB |
| `file_transfer` | 传文件 | `step`: `start`（`result`: `unavailable`）、`receive`（`result`: `ok` / `interrupted`，`kind`，`size_mb`）、`open`（`kind`）、`install`（`result`: `ok` / `cancelled` / `fail`，`status`）；`kind`: `apk` / `image` / `video` / `audio` / `other` |
| `wallpaper` | 壁纸 | `action`: `apply_online`（`result`: `ok` / `fail`，`mode`: `single` / `shuffle`，`source`: `cache` / `download`，`reason`）、`apply_default`、`use_local`、`import_local` / `import_lan`（`result`: `ok` / `fail`） |
| `screensaver_setting` | 修改屏保设置 | `style`: `aerial` / `flip_clock` / `wallpaper` / `off`；或 `minutes` 等待分钟数；或 `clock_style` 翻页时钟样式（`graphite` / `glacier` / `porcelain` / `morning`）；或 `clock_brightness` 翻页时钟亮度（0 最亮至 3 最暗） |
| `screensaver_start` | 进入屏保 | `trigger`: `idle` / `back` / `preview`（在「壁纸与屏保」里全屏预览），`style`: `aerial` / `flip_clock` / `wallpaper` |
| `child_mode` | 儿童模式 | `action`: `enable`（`service`: `connected` / `missing`）/ `disable` / `challenge_start` / `question_passed` / `question_failed`（`wrong` 连续答错次数）/ `parent_unlock` |
| `setting_change` | 修改 GenTV 设置 | `key`: `shape` / `corner` / `columns` / `spacing` / `dock_opacity` / `animations` / `advanced_effects` / `system_folder`，`value` 新的取值（选项序号、数值或 0/1） |
| `default_home` | 设为默认桌面 | `result`: `already` / `ok` / `not_verified` / `unavailable` |
| `desktop_guard` | 桌面守护设置与生效记录 | `action`: `dialog_open`（`status`: `off` / `need_service` / `starting` / `basic` / `need_recovery` / `connecting` / `need_usage` / `ready`，`default_home` 0/1，`conflicts` 冲突桌面数，按包名去重）、`enable` / `disable`、`setup`（`step`: `accessibility` / `repair` / `notification` / `usage`，`result`: `start` / `ok` / `not_granted` / `unavailable` / `unbound` / `cancelled` / `fail`）、`conflict`（`result`: `start` / `ok` / `already_off` / `unavailable` / `fail`）、`boot_home`（仅在守护开启时上报，`result`: `requested` / `fail`）、`recover_home`（`result`: `requested` / `fail`）、`return_home`（`source`: `window_boot` / `window` / `home_key` / `home_broadcast`，`result`: `requested` / `retry_requested` / `fail`）、`return_verified`（`MainActivity` 10 秒内实际回到前台确认生效，`source`: `boot_home` / `recover_home` / `window_boot` / `window` / `home_key` / `home_broadcast`）、`patience_stop`（与友商守护连续争夺退让，每退让周期最多上报一次） |
| `app_crash` | 上次运行崩溃（下次启动时上报；只在 Android 4.x 上，5.0 及以上由友盟 U-APM 记录） | `type` 异常类型，`site` 第一个 GenTV 代码位置（类.方法.行号），`thread`: `main` / `background`，`version` 崩溃时的版本号 |

失败原因 `reason` 的取值：`network`、`timeout`、`io`、`permission`、`cancelled`、`invalid`、`hash_mismatch`、`package_mismatch`、`certificate`、`min_sdk`、`rate_limit`、`not_found`、`server_error`、`http_error`、`confirm_unavailable`、`installer_unavailable`、`other`。

## 常用分析

- 功能使用率：`menu_item`、`quick_panel`、`top_bar` 的参数分布，配合页面访问人数。
- 漏斗：分享码 `enter → resolve(ok) → download(ok) → install(ok)`；Gen 扩展 `download(start) → download(ok) → install(ok)`；更新 `check(available) → download(ok) → install(start)`，再看新版本活跃占比；桌面守护 `dialog_open(status/conflicts)`、`setup(start → ok/not_granted)`、`conflict(start → ok)` 与 `boot_home`/`return_home(requested) → return_verified`、`patience_stop` 真实到达率。
- 失败分析：各漏斗中 `result=fail` 的 `reason` 分布。
- 首页内容点击率：`home_content_open / home_content_show`，按 `template` 分组。
- 稳定性：Android 5.0 及以上看友盟 U-APM 控制台的崩溃、ANR 和卡顿；Android 4.x 用 `app_crash` 按 `version`、`type`、`site` 分组，除以同版本启动次数。

## 新增事件

在 `ProductEvents.send(context, "事件ID", "参数", 取值, …)` 中只使用固定的英文标识（小写字母、数字、下划线、点）或非负整数，并同步更新本表、隐私说明和友盟后台的事件管理。
