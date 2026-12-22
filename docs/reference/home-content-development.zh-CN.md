# Gen 插件 App 开发规范（GHCP 1）

版本：GHCP 主版本 1 · 布局级别 1 · 文档日期：2026-12-22 · 状态：开发预览。

面向为 GenTV 提供桌面内容的 Android App 开发者。本文以当前 Launcher 的实际实现为依据，规定接入、通信、内容、图片、交互和验收要求。**必须**表示兼容条件，**应当**表示开发建议，**可以**表示可选能力。

基础模板为 `summary`、`media_row` 和 `feature`。新版宿主还可声明支持可选的 `channel_preview`、两行的 `media_grid`，以及由 App 自己排版的 `layout`（[5.9](#59-可选声明式布局)）。用户电视上的 GenTV 版本不同，支持的样式也不同：各版本的能力、适配写法和兜底策略见[第 11 节](#11-版本适配与兜底)，**使用任何可选样式前必读**。历史效果图中的其他模板、在线插件商店、自动安装、通用 SDK 和兼容认证工具不属于当前已交付能力。

相关入口：[英文线级契约](home-content.md) · [完整独立示例 App](../../launcher/home-content-example/README.md) · [默认呈现设计契约](home-content-presentation.zh-CN.md)。本文描述当前可接入的能力；呈现设计契约中的扩展目标不自动成为已实现接口。

## 1. 工作方式与边界

Gen 插件是一个普通、独立安装的 Android App，按本规范的 **GHCP 1** 协议向 GenTV 返回结构化内容。它不是加载到 Launcher 内执行的插件代码。

1. 用户安装 App；App 的启动 Activity 声明协议元数据。
2. 用户在 GenTV「桌面内容」（部分入口称「Gen扩展」）中明确允许展示。
3. 用户将该 Activity 对应图标放到第一行。
4. 图标焦点稳定约 200 ms 后，GenTV 显式绑定 App 的内容 Service。
5. Service 通过 Messenger 返回一份 JSON 完整快照。
6. GenTV 校验后使用原生模板显示内容，独立异步读取图片。
7. 用户按上进入可操作内容，点击后打开 App 自己的 Activity。
8. 焦点移到另一个第一行图标、退出桌面或授权失效后，宿主取消会话并回收展示资源。焦点离开第一行（到顶部工具栏或下方行）时内容保留。

App 可以使用 Java 或 Kotlin，无须依赖 GenTV SDK、使用 GenTV 签名、申请 ADB 权限或访问官方服务器。宿主（GenTV 电视版）最低须运行 **Android 5.0 / API 21**：宿主依靠 `Message.sendingUid` 确认快照来自已授权的 App，这个字段从 API 21 才有。GenTV 电视版本身支持 Android 4.2 起的电视，但在 Android 5.0 以下会隐藏「桌面内容」和「Gen扩展」入口，也不绑定任何插件 App。App 自身的 minSdk 可按业务选择，但必须能安装到目标电视，并且只在 Android 5.0 及以上的电视上显示内容。目前的验证覆盖 API 28 和 API 36 模拟器。

用户展示许可与 App 自身账号/数据许可是两套独立授权。安装、目录收录、加入第一行都不自动授予展示许可；展示许可也不代表 App 可以向宿主提供私人数据。当前儿童保护启用期间及内容空间不足时不展示 GHCP 内容。不要要求用户关闭儿童保护来完成基本接入。

## 2. 最小接入步骤

- 声明一个真实、启用且可公开启动的入口 Activity，并在其上放置协议元数据。
- 声明同包、同 UID 的 exported 内容 Service，返回 Messenger Binder。
- 在工作线程处理消息 `1`，返回消息 `2` 和合法 JSON。
- 若需要可点击内容，为条目声明同包 exported Activity，并处理 `ACTION_ID`。
- 在测试宿主中完成用户授权、加入第一行以及第 12 节联调验收。

推荐先完成无图片、无背景的 `summary`，再接入封面和背景。正式业务数据获取、联网、登录、缓存由 App 自己负责；请求到来时应当快速返回已准备好的有效内容。

## 3. AndroidManifest 声明

以下示例包名为 `com.example.genplugin`，开发者必须替换为自己的包名与类名。TV 图标和横幅资源由 App 提供。

```xml
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <uses-feature android:name="android.software.leanback" android:required="false" />
    <uses-feature android:name="android.hardware.touchscreen" android:required="false" />
    <!-- 声明官方宿主和标准、厂商桌面入口的包可见性。 -->
    <queries>
        <package android:name="com.gentv.tv" />
        <intent>
            <action android:name="android.intent.action.MAIN" />
            <category android:name="android.intent.category.HOME" />
        </intent>
        <intent>
            <action android:name="android.intent.action.MAIN" />
            <category android:name="android.intent.category.COMMON_HOME" />
        </intent>
        <intent>
            <action android:name="android.intent.action.MAIN" />
            <category android:name="android.intent.category.HOME.CC" />
        </intent>
    </queries>

    <application android:label="我的 Gen 插件"
        android:icon="@drawable/app_icon" android:banner="@drawable/app_banner">
        <activity android:name="com.example.genplugin.MainActivity"
            android:exported="true">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LEANBACK_LAUNCHER" />
            </intent-filter>
            <meta-data android:name="com.gentv.tv.home.PROTOCOL_MAJOR"
                android:value="1" />
            <meta-data android:name="com.gentv.tv.home.CONTENT_SERVICE"
                android:value="com.example.genplugin.HomeContentService" />
        </activity>
        <service android:name="com.example.genplugin.HomeContentService"
            android:exported="true">
            <intent-filter>
                <action android:name="com.gentv.tv.home.BIND_CONTENT" />
            </intent-filter>
        </service>
    </application>
</manifest>
```

### 3.1 发现与身份要求

| 项目 | 必须满足 |
|---|---|
| 元数据位置 | 在实际启动 Activity 上，不能只放在 application 或 Service 上 |
| `PROTOCOL_MAJOR` | Android integer `1`，不能写字符串 `"1"` 型的资源替代值 |
| 启动入口 | `MAIN` + `LEANBACK_LAUNCHER` 或 `LAUNCHER`；推荐电视入口 |
| `CONTENT_SERVICE` | 全限定类名、`.相对类名` 或 flattened component；推荐全限定名 |
| 组件状态 | Activity、Service、Application 都启用；Activity 和 Service 均 exported |
| 组件归属 | 启动 Activity 与 Service 在同一包且 UID 相同 |
| 服务权限 | 若 Service 要求权限，GenTV 必须已持有；不要用同签名权限阻断普通接入 |
| APK 签名 | 当前只支持单一当前签名者；多当前签名者会被拒绝 |

授权绑定到启动 Activity、Service 组件及当前签名证书。更换证书或 Service 后须重新获得展示许可；不能假设签名轮换历史会自动沿用许可。普通同身份覆盖升级保留许可，卸载后重新安装不应依赖旧许可。

服务 action 是协议名称；绑定使用显式 Service 组件，不靠隐式服务匹配。App 不应在无人绑定时启动常驻前台服务来维持桌面内容。

## 4. Messenger 消息协议

只使用 Android 框架的 `Message`、`Bundle`、基础值和 JSON 字符串。**不得**把自定义 Parcelable、RemoteViews、PendingIntent、Bitmap、序列化 Intent、HTML 或可执行脚本作为协议内容交给宿主。

### 4.1 请求：REQUEST（what = 1）

| 位置 | 类型 | 语义 |
|---|---|---|
| `Message.what` | int | 固定 `1` |
| `Message.arg1` | int | 不透明请求 token，响应必须原样回传 |
| `Message.replyTo` | Messenger | 当前请求的宿主回调 |
| `Bundle.protocolMajor` | int | 固定 `1` |
| `Bundle.component` | String | 当前来源启动 Activity 的 flattened short component |
| `Bundle.locale` | String | 宿主界面 BCP-47 语言标签 |
| `Bundle.widthDp` | int | 当前内容区域宽度提示，单位 dp |
| `Bundle.heightDp` | int | 当前内容区域高度提示，单位 dp |

同一个 Bundle 还带有能力字段，声明这台电视能画哪些可选样式，见 [11.1](#111-宿主能力与版本)。字段缺省就是不支持。

尺寸只是提示，不是 App 自绘尺寸，也不保证全部文字完整展示。必须用 Android 提供的 `Message.sendingUid` 识别请求方，不能把 `component` 或自报包名当作身份凭证。不要信任调用者自行设置的 `Message.arg2` 等未定义字段。

对于公开内容，发送 UID 必须大于 0，且 `getPackagesForUid` 必须恰好返回一个非空包名。该包须有已启用的 `ApplicationInfo`，且 `sharedUserId` 为 null。基础校验通过后，`com.gentv.tv` 直接放行。其他包依次用 `ACTION_MAIN` 查询 `android.intent.category.HOME`、`android.intent.category.COMMON_HOME`、`android.intent.category.HOME.CC`（flags 为 `0`）。任一查询返回同包、已导出且有效启用的 Activity 即可通过。有效启用指组件设置为 `COMPONENT_ENABLED_STATE_ENABLED`，或设置为 `COMPONENT_ENABLED_STATE_DEFAULT` 且 `ActivityInfo.enabled` 为 true。

当贝等部分国产 TV ROM 会对标准 `CATEGORY_HOME` 的查询结果做固件过滤，第三方桌面即使可直接启动也可能查不到。第 3 节的 `<queries>` 声明覆盖官方包名及三种桌面入口，厂商类别和官方包名兜底用于兼容这种情况。宿主无需成为系统默认桌面，也无需使用固定证书。GHCP 协议的 `com.gentv.tv.home.*` 字符串使用固定拼写。任何通过校验的桌面均可请求公开内容。私人内容按第 10 节额外授权。

### 4.2 响应：SNAPSHOT（what = 2）

| 位置 | 类型 | 语义 |
|---|---|---|
| `Message.what` | int | 固定 `2` |
| `Message.arg1` | int | 原请求 token |
| `Bundle.snapshot` | String | 一份 UTF-8 编码长度不超过 65,536 字节的 JSON 对象 |

每次请求只接受第一份响应。旧 token、非当前来源 UID 的消息、迟到响应和重复响应均不能更新桌面。每份响应必须是完整快照，不是增量 patch。`snapshotId` 是内容标识，不替代请求 token，也不是授权凭证。

App 应当在 1 秒内返回快照：3.7.29 及更早版本只等 1 秒，3.7.36 起从绑定到快照通过校验共等 2 秒。声明了[默认宫格](#58-可选默认宫格)时，宿主先显示默认宫格，快照到达后原位刷新。超时、绑定失败、空内容和无效快照各自的后果见 [11.3](#113-宿主兜底出错时用户看到什么)。网络请求不应阻塞这条链路。无有效数据时返回 `items: []`；不要编造业务数据或只返回半份 JSON。

### 4.3 失效通知：INVALIDATE（what = 3）

提供方在当前绑定会话内，通过保存的 `replyTo` 发送 `what=3`，`arg1` 使用当前请求 token，不需要 JSON。

```java
Message invalidation = Message.obtain(null, 3);
invalidation.arg1 = currentToken;
currentCallback.send(invalidation);
```

适用于注销、数据访问撤销或内容失效。宿主清除旧内容及背景，并把内容焦点退回来源图标；来源仍活跃时可以重新请求。自动重取限制为最多每秒一次，更快的连续通知会清除展示而不继续自动重取。不要用 INVALIDATE 实现逐帧更新、倒计时刷新或实时推流。

提供方必须同步停止提供已经撤销的数据，并处理旧的在途请求；只发一条通知、随后又返回私人旧快照是不合格实现。解除绑定/服务销毁后应释放回调引用和对应授权资源。

## 5. JSON 数据规范

### 5.1 顶层字段

| 字段 | 类型 | 必填 | 约束 |
|---|---|---|---|
| `protocolMajor` | integer | 是 | 只能为 `1` |
| `snapshotId` | string | 是 | 非空白，最长 80 |
| `template` | string | 是 | `summary` / `media_row` / `feature`；宿主声明能力后另可用 `channel_preview`（5.5）、`media_grid`（5.7）、`layout`（5.9） |
| `title` | string | 是 | 非空白，最长 80 |
| `subtitle` | string | 否 | 最长 160；省略表示无副标题 |
| `privacy` | string | 是 | `public` / `personal` |
| `ttlSeconds` | integer | 是 | 1–300 秒 |
| `background` | string / null | 否 | 受限图片 URI，最长 1,024；省略/null/空字符串均无背景 |
| `items` | array | 是 | 数量上限见模板表；空数组表示当前无内容 |

### 5.2 条目字段

| 字段 | 类型 | 必填 | 约束 |
|---|---|---|---|
| `id` | string | 是 | 同快照内唯一、非空白，最长 80；同业务项应保持稳定 |
| `title` | string | 是 | 非空白，最长 80 |
| `subtitle` | string | 否 | 最长 160 |
| `image` | string / null | 否 | 受限图片 URI，最长 1,024 |
| `progress` | number | 否 | 有限数值 0–1；例如 0.45 表示 45% |
| `activity` | string | 否 | 同包 flattened Activity component，最长 240；填写后该条目成为可获得焦点的操作项，是否填写见 [9.1](#91-内容是否获得焦点) |
| `actionId` | string | 否 | 最长 80；非空时必须同时有 `activity` |
| `group` | string | 否 | 最长 24；只有 `media_grid` 使用，作为列表卡标题，见 [5.7](#57-可选宫格) |
| `showCaption` | Boolean | 否 | 默认 `false`。为 `true` 时，宫格叠放小卡在封面上显示标题和副标题。 |
| `imageAsBackground` | Boolean | 否 | 默认 `false`。为 `true` 时，图片铺满宫格列表行，文字叠在图上。`media_grid` 的卡片和这类列表行显示图片后不再有深色底板，带透明通道的 PNG / WebP 会透出壁纸；3.7.36 及更早版本仍垫深色底板。 |

长度按 Java `String.length()` 的 UTF-16 码元数检查；整个 JSON 另外按 UTF-8 字节数限制。emoji 可能占用两个码元。除了图片字段外，已出现的可选字符串也必须是字符串，不能用 `null` 替代；省略不需要的字段。整数必须写整数形式，不要把 `ttlSeconds` 写成 `"30"` 或 `30.0`。`progress` 若不展示应省略，不能传 `null` 或 `-1`。

已定义字符串禁止 ISO 控制字符及双向覆盖/隔离控制字符，因此不能用换行排版；自然语言阿拉伯文等不等于被禁止，宿主仍应按其布局能力处理。必须输出标准 JSON，不写注释、尾随内容或重复键。宿主拒绝重复条目 ID、超过 24 层嵌套和超限字段。未知附加字段会被忽略，不能据此要求宿主支持新模板或执行新能力。

### 5.3 模板及建议用途

| 模板 | 最大条目数 | 当前宿主行为 | 建议用途 |
|---|---:|---|---|
| `summary` | 3 | 文本/数值摘要；不显示条目 `image`；可显示进度和操作 | 天气、设备状态、今日概览 |
| `media_row` | 6 | 横向封面卡片，带文字、可选进度和操作；按焦点横向滚动 | 继续观看、歌单、节目推荐 |
| `feature` | 1 | 单张内容图及文字/操作；内容图与背景独立 | 相册、单项推荐、主题内容 |
| `media_grid` | 9 | 需宿主声明 `mediaGrid`：主卡、两张小卡和最多两张带标题的列表卡，见 [5.7](#57-可选宫格) | 专题推荐、精选加榜单 |
| `layout` | 0 | 需宿主声明 `layout`：App 用基础节点自己排版，`items` 留空，见 [5.9](#59-可选声明式布局) | 以上模板都不合适的样式 |

上限是整份快照的条目数，不是超过后自动截断。不要依赖卡片固定像素尺寸、固定同时可见数量或长文字永远不截断。建议重要标题保持简短。无 `activity` 的条目只供阅读，不产生操作焦点；全是信息项时，按上不会强行进入一个不存在的内容按钮。`summary` 默认应全部是信息项，见 [9.1](#91-内容是否获得焦点)。

### 5.4 可直接修改的快照示例

天气摘要，默认不带背景，只显示、不获得焦点：

```json
{
  "protocolMajor": 1,
  "snapshotId": "weather-20261124-01",
  "template": "summary",
  "title": "今日天气",
  "privacy": "public",
  "ttlSeconds": 60,
  "items": [
    {"id": "temperature", "title": "18°", "subtitle": "多云"},
    {"id": "air", "title": "优良", "subtitle": "空气质量"}
  ]
}
```

媒体卡片，在顶层使用 `template: "media_row"`，`items` 可按以下结构扩展至 6 项：

```json
[
  {"id": "episode-42", "title": "山与海", "subtitle": "第 3 集",
   "image": "content://com.example.genplugin.images/covers/episode-42/v3",
   "progress": 0.45, "activity": "com.example.genplugin/.MainActivity",
   "actionId": "episode-42"}
]
```

单图内容，在顶层使用 `template: "feature"`，`items` 只能有 0 或 1 项：

```json
[
  {"id": "album-cover", "title": "山川之间",
   "image": "content://com.example.genplugin.images/albums/mountains/v2",
   "activity": "com.example.genplugin/.MainActivity", "actionId": "album-mountains"}
]
```

以上两段数组是 `items` 字段的片段，不可直接作为 `Bundle.snapshot`。若希望单图同时有大图背景，在完整快照顶层另加 `background` URI；只有 `image` 不会自动变成背景。

### 5.5 可选频道预览

当 REQUEST Bundle 的 `channelPreview` 布尔值为 `true` 时，App 可以返回 `channel_preview`。旧宿主未发送该能力时应返回既有模板。此模板最多三项，只接收 `public` 内容，省略 `background`、`activity` 与 `actionId`。每项提供稳定的 `id`、`title`、可选节目名 `subtitle`，以及必填的 `video`。

`video` 必须是 `android.resource://<本包名>/<十进制 raw 资源 ID>`，单个资源不超过 4 MiB。建议使用短的 H.264 MP4 预览片段。宿主在左侧同一窗口静音循环播放，右侧频道可用遥控器上下移动并按 OK 切换。离开来源释放播放器。宿主按来源和签名保存上次选中的频道 ID，未匹配时播放第一项。

### 5.6 可选条目图标

当 REQUEST Bundle 的 `itemIcon` 布尔值为 `true` 时，条目可以带可选字段 `icon`。

- **格式**：白色线条、透明底的单色图标，URI 规则与 `image` 相同（见第 6 节）。宿主按约 320 × 320 解码，并统一着色。
- **适用范围**：`summary` 条目，以及 `media_row` 中没有 `image` 的条目。这两种情况宿主都把条目画成文字卡：标题和副标题在卡内，图标放大到约 150dp，靠卡片右缘约三分之一被裁掉，向左渐隐。`summary` 中任一条目带图标时，整行使用更小的字号。
- **旧宿主**：未发送该能力时，App 不应依赖 `icon`。按第 5.2 节，未知字段会被忽略，旧宿主只显示文字。
- **不适用**：`channel_preview` 不使用该字段。

### 5.7 可选宫格

当 REQUEST Bundle 的 `mediaGrid` 布尔值为 `true` 时，App 可以返回 `template: "media_grid"`。旧宿主未发送该能力时应返回 `media_row`，否则快照会因未知模板被拒绝。

- **排布**：最多 9 项，不滚动，最多四栏，居中排列，两侧留白。第 1 项是第一栏的竖版主卡，约 4 : 5；第 2、3 项是第二栏上下两张 16:10 卡；第 4–9 项组成最多两张列表卡，各三行，依次放在第三、四栏。各栏等高，最高约 280 dp，内容区不够高时整体缩小，间距不变。位置固定，条目不足时留空，不拉伸其他卡片；不要依赖像素尺寸。宫格只显示快照的 `title`，内容区很高时才显示顶层 `subtitle`，建议省略。
- **列表标题**：条目可带可选字符串 `group`（最长 24）。第 4 项起，`group` 相同的连续条目组成一张列表卡，卡片顶部显示这个标题；`group` 变化或满三行时另起一张。没有 `group` 的条目每三行一张，不显示标题。其他模板忽略 `group`。
- **卡片**：主卡的 `image` 铺满卡片，标题和副标题由宿主写在左上方，上部加浅暗化，所以封面左上方应留空；封面按至多约 600 × 600 解码，适合 480 × 600。第二栏的有图卡片默认只显示封面，适合直接提供 16:10 的应用横幅或海报。设置 `showCaption: true` 可在封面底部显示标题和副标题。列表行默认在左侧显示 16:10 小缩略图，在右侧显示一行标题和一行副标题。第 4–9 项可设 `imageAsBackground: true`，让图片裁切铺满该行，标题和副标题叠在图上。图片主体应避开行首的文字区域。第二栏和列表的图片按 480 × 300 解码。没有 `image` 的卡片显示为玻璃文字卡，没有 `image` 的列表行只显示文字。
- **焦点**：从程序坞按上进入主卡。上下在本栏内移动，栏顶再按上到顶部工具栏（再按下回到刚才那项），栏底再按下回到来源图标；左右移到相邻一栏里竖直位置最近的一项（距离相近时取上面那项）；任何一项按返回都回到来源图标。
- **适用**：「一个主推 + 两个精选 + 一两张榜单」这类有主次的内容。只有一组同类条目时继续用 `media_row`。

```json
{"protocolMajor": 1, "snapshotId": "picks-20261201", "template": "media_grid",
 "title": "今日推荐", "privacy": "public", "ttlSeconds": 300,
 "items": [
   {"id": "topic-games", "title": "客厅变游戏厅", "subtitle": "8 款应用",
    "image": "content://com.example.genplugin.images/topics/games/v3",
    "activity": "com.example.genplugin/.MainActivity", "actionId": "topic:games"},
   {"id": "moonlight", "title": "Moonlight", "image": "content://com.example.genplugin.images/apps/moonlight/v3",
    "activity": "com.example.genplugin/.MainActivity", "actionId": "app:moonlight"},
   {"id": "kodi", "title": "Kodi", "image": "content://com.example.genplugin.images/apps/kodi/v3",
    "activity": "com.example.genplugin/.MainActivity", "actionId": "app:kodi"},
   {"id": "smarttube", "title": "SmartTube", "subtitle": "★ 36.8k", "group": "GitHub 星标榜",
    "image": "content://com.example.genplugin.images/apps/smarttube/v3",
    "activity": "com.example.genplugin/.MainActivity", "actionId": "app:smarttube"}
 ]}
```

### 5.8 可选默认宫格

启动 Activity 可以通过 `com.gentv.tv.home.DEFAULT_GRID` 元数据的 `android:resource` 指向本应用的 XML 资源。宿主在扩展获准显示并被选中时读取资源，先渲染可操作的默认卡片，再请求动态快照。服务无响应、返回空内容或动态快照到期时，宿主显示这组静态入口。**快照无效时不会**，见 [11.3](#113-宿主兜底出错时用户看到什么)。3.7.29 及更早版本忽略这项声明。

XML 的根元素是 `grid`，需要 `title`。下设 1–9 个 `item`，每项声明 `id`、`title`、`actionId`，可用 `group` 设置列表标题。标题和可选的副标题 `subtitle` 可引用本应用的字符串资源。可选的 `image` 引用应用自身打包的 drawable 位图，由宿主异步加载。`showCaption="true"` 可在叠放小卡上显示标题和副标题。`imageAsBackground="true"` 可让列表行使用整行图片背景。图片缺失时保留可操作的文字卡。按确定会向声明该资源的启动 Activity 发送协议的 `ACTION_VIEW` 和 `ACTION_ID`。卡位沿用 5.7 的顺序，动态快照可复用同一组 `id`。

默认宫格用于公开、稳定的应用入口。可点击的列表项具有独立底色和间距。

### 5.9 可选声明式布局

当 REQUEST Bundle 的整数 `layout` 不小于 `1` 时，App 可以返回 `template: "layout"`，用基础节点自己拼出界面，宿主照着绘制。新的排版和视觉样式由此不再需要升级 GenTV。本节定义布局级别 1。

宿主仍然决定：内容区的位置和大小（内容不能越出内容区）、入场退场与背景的动效、焦点环、方向键在内容边界上的去向，以及第 6、8、10 节的图片、点击和隐私规则。

#### 协商

| REQUEST 字段 | 类型 | 语义 |
|---|---|---|
| `layout` | int | 宿主支持的最高布局级别。缺省或 `0` 表示不支持 |
| `layoutWidthDp` | int | 根节点可用的画布宽度，单位 dp |
| `layoutHeightDp` | int | 根节点可用的画布高度，单位 dp |

画布是内容区向内各缩 10 dp 后的矩形，留给焦点放大和焦点环。画布尺寸是准确值；既有的 `widthDp` / `heightDp` 含义不变。

- 宿主未声明 `layout`，或级别低于 App 所需时，**必须**返回基础模板或 `items: []`，否则快照会因未知模板被拒绝。
- `layout.level` **必须**不大于宿主声明的值。
- 完整的多版本写法和失败后果见[第 11 节](#11-版本适配与兜底)。节点的 `fallback` 只在支持 `layout` 的宿主上生效，不能代替给旧宿主的基础模板。

#### 快照

| 字段 | 约束 |
|---|---|
| `template` | 固定 `"layout"` |
| `title` | 仍必填。宿主不显示，用作内容区的无障碍名称 |
| `subtitle` | 忽略 |
| `background` | 规则不变，仍是独立的可选全屏背景 |
| `items` | **必须**存在且为空数组。操作写在节点上 |
| `layout.level` | 必填整数，App 按哪个级别编写 |
| `layout.root` | 必填，一个节点。没有任何可见节点时视为当前无内容 |
| `layout.initialFocus` | 可选，从图标按上进入时落到的节点 `id`；缺省或找不到时取文档顺序第一个可获焦节点 |

根节点总是铺满画布，自身的 `width`、`height`、`margin` 被忽略。

#### 节点

| `type` | 作用 | 子节点 |
|---|---|---|
| `box` | 叠放：子节点按顺序层叠，后者在上 | 任意个 |
| `row` | 横向排列（RTL 下自动镜像） | 任意个 |
| `column` | 纵向排列 | 任意个 |
| `scroll` | 横向滚动容器，获焦节点自动滚入可见范围 | 恰好一个 |
| `text` | 一段文字 | 无 |
| `image` | 一张图片 | 无 |
| `progress` | 一条进度线 | 无 |

分隔线用一个带背景、高为 1 的 `box` 表示；空白用带 `weight` 的空 `box` 表示。`scroll` 会裁掉滚出自身左右边缘的内容，给它加 `padding` 可为焦点放大留出空间；同源刷新后保持原来的滚动位置。

通用属性。长度单位为 dp，文字大小为 sp；括号内是取值范围，越界值被钳制到边界。

| 属性 | 类型 | 说明 |
|---|---|---|
| `id` | string | 最长 40，同一快照内唯一。带 `action` 的节点必填 |
| `width` / `height` | number / `"fill"` / `"wrap"` | 数值（0–4000，实际不超过屏幕）、填满父容器或按内容。默认 `"wrap"` |
| `weight` | number（0–100） | 在 `row` / `column` 中按权重分配主轴剩余空间；设置后主轴方向的尺寸被忽略。想占满主轴剩余空间请用它，不要用 `"fill"` |
| `aspect` | number（0.2–5） | 宽高比。宽、高恰好一个可确定时，另一个按它推出 |
| `margin` / `padding` | number 或四元数组 | 数组顺序为 `[start, top, end, bottom]`，每项 0–200 |
| `alignX` | `start` / `center` / `end` | 在 `box` 或 `column` 父节点中的水平位置，默认 `start` |
| `alignY` | `top` / `center` / `bottom` | 在 `box` 或 `row` 父节点中的垂直位置，默认 `top` |
| `background` | 颜色 / 渐变对象 | 见下文 |
| `radius` | number（0–64） | 圆角，同时裁剪子节点 |
| `border` | object | `{"width": 0–4, "color": 颜色}`；边框占用内边距之外的位置 |
| `opacity` | number（0–1） | 整个节点连同子节点的不透明度 |
| `gap` | number（0–200） | 仅 `row` / `column`：相邻子节点的间距 |
| `justify` | `start` / `center` / `end` | 仅 `row` / `column`：主轴方向整体靠哪一侧，默认 `start` |

颜色与渐变：

- 颜色是字符串 `"#RRGGBB"` 或 `"#AARRGGBB"`。以 `#` 开头但格式不对的颜色使快照无效。
- 宿主色以 `@` 开头，取宿主当前主题的值：文字色 `@text`、`@textSecondary`、`@textMuted`；仅可用于 `background` 的 `@surface`（文字卡玻璃面）和 `@surfaceMedia`（媒体卡玻璃面）。背景为这两个宿主面的可获焦节点，获焦时自动换成对应的获焦面。
- 渐变是 `{"colors": [颜色, 颜色, 可选第三个], "angle": 270}`。`angle` 取 0、45、…、315：0 为从起始侧到末尾侧，90 为自下而上，270 为自上而下（默认）。

`text` 的属性：

| 属性 | 说明 |
|---|---|
| `text` | 必填，最长 200。字符规则与标题相同，不能含换行 |
| `size` | 10–96，默认 14 |
| `fontWeight` | `light` / `regular` / `medium` / `bold`，默认 `regular`。使用宿主字体 |
| `color` | 默认 `@text` |
| `maxLines` | 1–6，默认 1；超出部分以省略号结尾 |
| `textAlign` | `start` / `center` / `end` |
| `letterSpacing` | −0.05–0.5，单位 em |
| `lineSpacing` | 0.8–2.0，行距倍数 |
| `shadow` | Boolean，默认 `true`。宿主的统一文字阴影，保证壁纸上的可读性 |

`image` 的属性：

| 属性 | 说明 |
|---|---|
| `src` | 必填，图片 URI，规则同第 6 节 |
| `fit` | `cover`（默认，裁切铺满）/ `contain`（完整显示） |
| `tint` | 颜色。设置后把图片当作单色图标着色 |
| `alpha` | Boolean，默认 `false`。为 `true` 时保留透明通道，占用内存约为两倍 |

图片节点的宽、高**必须**都能在图片到达前确定（数值、`fill`、`weight` 或 `aspect`），不能是 `wrap`；图片节点自身不撑开父容器，`fill` 取的是父容器由其他内容决定的尺寸。宿主按节点的实际显示尺寸解码，所以原图不必比显示尺寸大很多。图片分批异步加载，失败或超出会话图片预算（第 6 节）时该节点留空，不影响其他内容。

`progress` 的属性：`value` 必填（0–1）；可选 `color`（默认白）与 `trackColor`。宽度默认填满，高度默认 3。

#### 操作与焦点

节点带 `action` 即成为可获焦的操作项；不带则只显示。是否加操作仍按 [9.1](#91-内容是否获得焦点)。

| 属性 | 说明 |
|---|---|
| `action` | `{"activity": "<本包>/<类>", "actionId": "<最长 80>"}`。校验和点击行为与条目的 `activity` / `actionId` 相同，见第 8 节 |
| `label` | 带 `action` 的节点必填，最长 120，用作无障碍朗读文本 |
| `focus` | 可选：`{"scale": 1.0–1.08, "background": 颜色或渐变, "ring": 颜色}` |

- `action` 可用于 `box`、`row`、`column`、`image`、`text`。可获焦节点不能嵌套在另一个可获焦节点内。
- 焦点环始终由宿主绘制，贴合节点圆角。`focus.ring` 只改颜色，不透明度低于约 70% 时按 70% 处理。`focus.scale` 默认 1.04，开启减少动态效果时不缩放。
- 方向键由宿主按节点位置计算：先找同一行或同一列里该方向上最近的可获焦节点，没有再找斜向最近的。向上没有目标时到顶部工具栏；向下没有目标时回到来源图标；左右没有目标时停在原处；`scroll` 内的节点向左右只找同一行的目标，到头即停，不会斜向跳到别的行。两个目标一样近时取文档顺序靠前的。返回键回到来源图标。
- 从工具栏按下：回到刚才向上离开的节点，否则落到正下方最近的顶边节点。全部只显示时跳过内容。
- 没有分到显示空间（宽或高为 0），或整个落在画布之外且不在 `scroll` 内的节点不会获得焦点。
- 同源刷新时按节点 `id` 保留焦点；找不到则按相同的 `activity` 加 `actionId` 匹配；仍找不到则落到第一个可获焦节点。URI 未变的图片不会重新加载。

#### 上限与兼容

| 项目 | 级别 1 上限 |
|---|---|
| 节点总数 | 96 |
| 节点树深度 | 8 |
| 可获焦节点 | 24 |
| `image` 节点 | 16 |
| `scroll` 节点 | 2，且不可嵌套 |

超过上限的快照被整体拒绝，不做截断。

- 未知属性被忽略；未知的枚举字符串或宿主色名按该属性的默认值处理。
- 对该节点适用的已知属性，JSON 类型不对时整份快照无效；不适用于该节点类型的属性（例如 `box` 上的 `gap`）与未知属性一样被忽略。
- 未知的 `type`：该节点连同子树被跳过。节点可带 `fallback`（一个节点），宿主不认识其 `type` 时改用它。
- 今后新增节点类型或属性时提高 `layout` 级别。新的节点类型、新的交互方式仍需要升级宿主。

#### 适配步骤

已接入 GHCP 1 的 App 不需要改 Manifest，也不需要换协议版本，只改返回快照的那段代码：

1. 保留现有的基础模板，作为旧宿主上的回退。
2. 收到 REQUEST 时读取 `layout`。不小于 `1` 才返回 `layout` 快照，否则照旧返回基础模板。
3. 用 `layoutWidthDp` × `layoutHeightDp` 决定排多少内容；内容区可能很矮，尺寸按画布算，不要写死。
4. 需要操作的节点加 `id`、`label` 和 `action`；`action` 的写法与条目的 `activity` / `actionId` 相同，点击后收到的 Intent 也相同。
5. 给每个 `image` 确定的宽高，原图不必明显大于显示尺寸。

```java
Bundle request = message.getData();
boolean layout = request.getInt("layout", 0) >= 1;
JSONObject snapshot = new JSONObject().put("protocolMajor", 1).put("privacy", "public").put("ttlSeconds", 300);
if (layout) {
    snapshot.put("snapshotId", "home-layout-1").put("template", "layout").put("title", "今日推荐")
            .put("items", new JSONArray())
            .put("layout", buildLayout(request.getInt("layoutWidthDp", 0), request.getInt("layoutHeightDp", 0)));
} else {
    // GenTV 3.7.36 及更早版本不认识 layout：继续返回原来的模板。
    snapshot.put("snapshotId", "home-row-1").put("template", "media_row").put("title", "今日推荐").put("items", buildItems());
}
```

离线示例 [`ContentService.java`](../../launcher/home-content-example/src/main/java/com/gentv/example/ContentService.java) 里有两套完整写法：`layout()` 是面板加两张卡片，`shelf()` 是固定面板加可横向滚动的十二张海报。

同一个示例的 [`LayoutGallery.java`](../../launcher/home-content-example/src/main/java/com/gentv/example/LayoutGallery.java) 还有一组可直接切换的页面，用来看宿主能画什么、会拒绝什么：

| 页面 | 内容 |
|---|---|
| 仪表盘、拼贴、海报、两排滚动 | 固定模板画不出的排版：不对称分栏、大小不一的卡片、整幅图加叠层、各自滚动的两行 |
| 图片压力 | 远大于节点的图、极端宽高比、透明与着色，以及两张加载不了的图（节点留空） |
| 持续刷新 | 每 3 秒换一份内容，节点 `id` 不变，焦点留在原处 |
| 正好到上限、越界数值、未知类型与属性、接近 64 KB | 都应当正常显示：越界值被钳制，未知内容被忽略或换成 `fallback` |
| “应被拒绝”的十二页 | 各超出一项上限或写错一处，宿主整体拒绝，不显示内容 |


#### 示例

只显示的天气预报（只写了一天，其余各天结构相同）：

```json
{
  "protocolMajor": 1,
  "snapshotId": "weather-20261221-0800",
  "template": "layout",
  "title": "上海 · 未来四天",
  "privacy": "public",
  "ttlSeconds": 300,
  "items": [],
  "layout": {
    "level": 1,
    "root": {
      "type": "row", "gap": 18,
      "children": [
        {"type": "column", "width": 260, "height": "fill", "padding": [24, 20, 24, 20],
         "background": "@surface", "radius": 20,
         "children": [
           {"type": "text", "text": "上海", "size": 14, "color": "@textSecondary"},
           {"type": "text", "text": "18°", "size": 64, "fontWeight": "light", "margin": [0, 6, 0, 0]},
           {"type": "text", "text": "多云 · 体感 16°", "size": 14, "color": "@textSecondary"}
         ]},
        {"type": "row", "weight": 1, "height": "fill", "gap": 12,
         "children": [
           {"type": "column", "weight": 1, "height": "fill", "padding": 16,
            "background": "#33101E34", "radius": 16,
            "children": [
              {"type": "text", "text": "周二", "size": 13, "color": "@textSecondary"},
              {"type": "image", "src": "android.resource://com.example.genplugin/2131165300",
               "width": 40, "height": 40, "fit": "contain", "tint": "#FFFFFFFF",
               "margin": [0, 10, 0, 10]},
              {"type": "text", "text": "12° / 19°", "size": 18}
            ]}
         ]}
      ]
    }
  }
}
```

一张可操作的封面卡，作为某个 `row` 的子节点：

```json
{"type": "box", "id": "episode-42", "width": 300, "aspect": 1.6, "radius": 20,
 "background": "@surfaceMedia", "label": "山与海 第 3 集",
 "action": {"activity": "com.example.genplugin/.MainActivity", "actionId": "episode-42"},
 "focus": {"scale": 1.04},
 "children": [
   {"type": "image", "src": "content://com.example.genplugin.images/covers/episode-42/v3",
    "width": "fill", "height": "fill"},
   {"type": "column", "width": "fill", "alignY": "bottom", "padding": [14, 24, 14, 12],
    "background": {"colors": ["#00060910", "#D9060910"], "angle": 270},
    "children": [
      {"type": "text", "text": "山与海", "size": 18, "fontWeight": "medium"},
      {"type": "text", "text": "第 3 集", "size": 12, "color": "@textSecondary"},
      {"type": "progress", "value": 0.45, "width": "fill", "margin": [0, 8, 0, 0]}
    ]}
 ]}
```

## 6. 图片提供规范

只支持以下来源：

- `android.resource://<App 包名>/<十进制资源 ID>`，例如 Java 表达式 `"android.resource://" + getPackageName() + "/" + R.raw.landscape`。不得复制另一个构建中的资源 ID，APK 更新后 ID 可能变化。
- `content://<App 自有 Provider authority>/<版本化路径>`，Provider 必须属于同包且 UID 相同。

URI 不得包含 query、fragment 或 user-info。不支持 `http://`、`https://`、`file://`、磁盘绝对路径和其他 App 的 Provider。联网图片必须由 App 先取得，再通过自己的受控 Provider 提供；GenTV 不替 App 下载外网 URL。

有读取权限要求时，将确切图片 URI 的只读权限授给宿主校验返回的 `callerPackage`。在 Messenger Bundle 中写 URI 不会自动产生授权。示例假设 `imageUri` 是本应用可授权的公开图片 URI。

```java
String callerPackage = HomeHostTrust.resolveTrustedHostPackage(this, request.sendingUid);
if (callerPackage != null) {
    grantUriPermission(callerPackage, imageUri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
}
```

会话结束或撤权时回收授权。Android 8 及以上可用 `revokeUriPermission(callerPackage, imageUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)` 撤销该宿主的授权。旧版本可为会话发放独立 URI，再按 URI 撤销。对于私人图片，应先完成第 10 节的授权，并在 Provider 每次读取时检查调用身份与数据访问许可。

| 资源项目 | 当前宿主边界 |
|---|---|
| 单图编码大小 | 不超过 2 MiB（2,097,152 字节） |
| 输入宽、高 | 每边不超过 8,192 像素，必须可解码为位图 |
| 条目图解码目标 | 至多约 480 × 300，可能进一步采样；`media_grid` 主卡至多约 600 × 600 |
| 背景图解码目标 | 至多约 1280 × 720，最终由宿主铺屏裁切 |
| 单次图片准备 | 约 2 秒，超时结果不显示 |
| 会话图片持有预算 | 12 MiB；不包含全部瞬时解码和渲染开销，不是 App 可自由占满的配额 |

推荐提供与最终用途相近的 JPEG/PNG 位图；协议不保证动画图片播放、HDR、矢量资源或任意图片格式支持。透明通道只在 `layout` 图片节点（`alpha: true`）和 3.7.36 之后版本的 `media_grid` 图片上透出壁纸；图片在深色底板上也应当能看清。大图主体应留裁切余量，不要将关键文字烘焙到图片边缘。

相同会话内相同背景 URI 被视为同一资源；内容变更应使用新路径，如 `/background/scene-42/v2`，不能用 `?v=2`。不可读、跨包或超限的可选图片不应妨碍合法文字显示；但字段类型错误或非法 URI scheme 会使快照校验失败。所有图片均为尽力展示，不保证每项一定显示。

## 7. 最小公开数据 Service 示例

以下 Java 类配合第 3 节 Manifest，仅返回固定、公开的演示数据。将参考项目中的 [HomeHostTrust.java](../../launcher/home-content-example/src/main/java/com/gentv/example/HomeHostTrust.java) 复制到自己的包中。涉及个人数据时，另按第 10 节要求核验用户授权与签名。

```java
package com.example.genplugin;

import android.app.Service;
import android.content.Intent;
import android.os.*;
import org.json.*;

public final class HomeContentService extends Service {
    private HandlerThread worker;
    private Messenger endpoint;

    @Override public void onCreate() {
        super.onCreate();
        worker = new HandlerThread("home-content");
        worker.start();
        endpoint = new Messenger(new Handler(worker.getLooper(), request -> {
            if (request.what != 1 || request.replyTo == null) return true;
            String callerPackage = HomeHostTrust.resolveTrustedHostPackage(this, request.sendingUid);
            if (callerPackage == null) return true;
            try {
                if (request.getData().getInt("protocolMajor", 0) != 1) return true;
                JSONObject item = new JSONObject()
                    .put("id", "weather").put("title", "18°")
                    .put("subtitle", "离线演示数据")
                    .put("activity", getPackageName() + "/.MainActivity")
                    .put("actionId", "weather");
                JSONObject snapshot = new JSONObject()
                    .put("protocolMajor", 1).put("snapshotId", "demo-1")
                    .put("template", "summary").put("privacy", "public")
                    .put("ttlSeconds", 30).put("title", "今日天气")
                    .put("items", new JSONArray().put(item));
                Message response = Message.obtain(null, 2);
                response.arg1 = request.arg1;
                Bundle data = new Bundle();
                data.putString("snapshot", snapshot.toString());
                response.setData(data);
                request.replyTo.send(response);
            } catch (JSONException | RemoteException | RuntimeException ignored) {
                // 不记录快照/账号数据；宿主安全超时。实际项目可记录脱敏错误类型。
            }
            return true;
        }));
    }

    @Override public IBinder onBind(Intent intent) { return endpoint.getBinder(); }

    @Override public void onDestroy() {
        worker.quitSafely();
        super.onDestroy();
    }
}
```

该片段不实现账号、网络、Provider 或 INVALIDATE。完整的三模板、失效通知及异常演示见 [ContentService.java](../../launcher/home-content-example/src/main/java/com/gentv/example/ContentService.java)；不要把示例的测试模式搬成正式业务接口。后台任务应有超时/取消机制，不要保存 `Message` 供无限期使用，也不要在主线程执行联网或图片处理。

## 8. 内容点击与 Activity 跳转

`activity` 必须解析为同包、同 UID、启用且 exported 的 Activity；若它要求权限，宿主须已持有。目标不满足条件时，宿主会拒绝快照，不能通过空白/非法动作保留一份看似正常但不可用的内容。

点击后宿主使用显式 `Intent.ACTION_VIEW`，只附带一个协议业务字符串：

```java
String actionId = getIntent().getStringExtra("com.gentv.tv.home.ACTION_ID");
if ("weather".equals(actionId)) {
    // 打开天气详情页；正常图标启动时 actionId 可以为 null。
}
```

若入口使用 `singleTop`、`singleTask` 等复用方式，必须同时在 `onNewIntent()` 中调用 `setIntent(intent)` 并处理新 actionId，避免只在 `onCreate()` 读取一次。显式跳转不需要额外 ACTION_VIEW intent-filter，但目标必须可以被宿主访问。

不得要求宿主传递自定义 extras、Intent flags、URI grant flags、任意深链 URL 或跨包组件。`actionId` 不是可信认证令牌：exported Activity 可以被其他调用方调用，必须做白名单校验、账号检查与必要确认。扣费、删除、开锁等有副作用动作不得仅因收到 actionId 就执行；协议动作应进入 App 自己的页面完成交互。图标上的 OK 始终保留普通启动语义。

## 9. 默认样式、动效与焦点

固定模板中，App 只提供数据和图片，布局、文字样式、裁切、遮罩和动效由 GenTV 控制。宿主声明 `layout` 能力时，App 可以按 [5.9](#59-可选声明式布局) 自己决定排版、颜色和文字样式；动效、焦点环和遥控器在内容边界上的行为仍由 GenTV 控制。GHCP 1 不提供自带字体、动画曲线、时长或脚本字段。

| 情况 | 默认表现 |
|---|---|
| 未提供背景 | 内容悬浮在用户当前桌面壁纸上，不替换壁纸，不自动把封面放大成背景 |
| 已授权扩展的图标获焦 | 第一行上方不先显示 App 名称，直接等待并淡入内容；内容失败、超时或失效时才回到普通的 App 名称 |
| 初次显示/来源切换 | 焦点稳定约 200 ms 后请求；内容约 20 dp 轻移并淡入，入场约 280 ms，退出约 180 ms |
| 可选背景 | 内容先显示，背景独立异步准备，约 700 ms 柔和淡入/淡出；不随内容平移 |
| 背景失败/不提供 | 保留有效文字和用户原背景，不因等图卡住遥控器 |
| 同源刷新 | 当前实现不重播整组入场，尽量按稳定条目 ID 保留操作焦点 |
| 快速切换 | 旧会话作废，迟到数据/图片不允许覆盖新来源；退场内容不可操作 |
| 减少动态效果 | 去掉位移、使用短淡化；系统动画关闭时直接到最终状态 |

这些时长是宿主当前初始参数，可随性能调校，不构成 App 可依赖的计时 API。App 不应自行延迟响应来“配合动效”，也不应预合成带工具栏或第一行图标的大图。

| 遥控操作 | 当前行为 |
|---|---|
| 第一行左右移动 | 切换来源图标和内容；不改变图标普通启动语义 |
| 图标上按上 | 有有效操作时进入首个内容按钮；内容全部只显示时跳过内容，直接到顶部工具栏 |
| 内容中左右 | 在有 action 的条目间移动，无 action 的信息项不产生假焦点 |
| 内容中按下/返回 | 回到来源图标，返回键抬起不会再触发一次屏保 |
| 内容中按上 | 到顶部工具栏；内容保留 |
| 焦点离开第一行 | 内容不隐藏：到顶部工具栏时原样保留；到下方行时内容随第一行一起上移，超出顶部区域的部分被裁掉 |
| 工具栏按下 | 内容有可操作项时进入内容：回到刚才按上离开的那项，没有就落到当前按钮正下方最近的顶边项；内容全部只显示或是频道预览时跳过内容，回到来源图标 |
| 第一行换到另一个图标 | 换成新图标的内容；普通 App 获焦时清除内容 |
| 图标上按 OK | 正常打开 App，App 可提供样式/账号/展示设置 |

### 9.1 内容是否获得焦点

桌面内容是否获得焦点由数据决定：带 `activity` 的条目是操作项，宿主为它生成焦点；不带 `activity` 的条目只显示。宿主不会因为内容存在就让它获得焦点，也不会替 App 推测跳转。App 按以下规则决定是否填写 `activity`：

| 内容 | 是否获得焦点 | 做法 |
|---|---|---|
| 天气、时间、设备状态、今日概览等只供看一眼的信息 | 否 | 省略 `activity` 和 `actionId`；用户在图标上按 OK 打开 App 查看详情 |
| 条目打开的页面与图标 OK 的普通启动相同 | 否 | 不加 `activity`，避免多出一个与图标重复的焦点 |
| 继续观看某一集、打开某张相册、进入某个频道等指向具体业务项的内容 | 是 | 为该条目填写 `activity` 和对应 `actionId` |

- `summary` 模板默认全部是信息项，只在某一条确有独立去处时才加操作。
- `media_row` 和 `feature` 的卡片通常指向具体内容，应为每个可打开的卡片提供操作；不能打开的卡片不加 `activity`，宿主不会为它生成假焦点。
- 只显示的条目不要写“点击查看”“按 OK 进入”之类提示，以免用户去找不存在的按钮。
- 全部为信息项时，焦点不会进入内容区：左右切换来源，按上跳过内容直接到顶部工具栏，按 OK 打开 App。
- 官方 Gen 天气按此规则只显示、不获得焦点。Gen 扩展目录审核同样核对此项。

## 10. 生命周期、隐私与资源责任

- 每份快照在宿主接受展示时建立基于单调时钟的 TTL；不是提供方传入的绝对时间，也不能保证已缓存业务数据仍然新鲜。App 必须自己控制数据新鲜度。
- `ttlSeconds > 2` 时当前宿主会在有效期前尝试前台刷新；App 必须能够重复响应。`ttlSeconds <= 2` 不依赖自动前台刷新。刷新可能失败或被取消，不保证定时到达。
- 有效期结束、撤权、包身份变化、退出桌面、窗口失焦、屏保或菜单打断都会使当前会话失效/隐藏。每次返回桌面都必须能重新获取内容，不依赖宿主保存上次快照。
- `privacy: "personal"` 是内容分类，不是加密、鉴权或防旁观能力。电视是共享屏幕，App 应明确让用户选择哪些个人内容可上桌面，并可随时退出。
- 私人数据提供方必须在插件内让用户明确批准经 Android UID 核实的宿主包名及签名证书，并验证当前账号与数据访问权限。宿主改包或换签名后须重新批准。桌面入口、包名、component、token 和 actionId 本身都无法授权个人数据。
- 快照、图片、点击入口执行同一套数据访问策略；注销/撤权时停止新读取、处理在途结果、发送失效通知并清理对应 URI 授权。图片读取应响应取消信号并限制耗时。
- 宿主的协议快照/图片只保留于运行内存，不写入桌面导出或协议内容磁盘缓存。App 自己的缓存仍须遵循自己的隐私策略；不要在日志、崩溃上报、统计事件中记录原始私人快照或可访问私人图片的 URI。
- 宿主采用有界控制/图片执行器和资源预算，容量不足时可以回退为文字或原桌面。App 不得据此申请无限图片、常驻连接或后台高频推送。

## 11. 版本适配与兜底

同一个 App 会装到不同版本 GenTV 的电视上。App 只需要一个安装包：看宿主在请求里声明了什么，返回它能画的样式。

三条规则：

1. **先看能力字段，再选模板。** 不要用 GenTV 的版本号判断，也不要先发新样式、失败了再换旧的：每次请求只接受第一份响应，宿主也不会告诉 App 失败原因。
2. **每个 App 都必须能返回一种基础模板**（`summary`、`media_row` 或 `feature`）。所有支持 GHCP 1 的版本都能画它们。
3. **发出的快照必须合法。** 无效快照会让内容整个消失，默认宫格也救不回来。

### 11.1 宿主能力与版本

REQUEST Bundle 中的能力字段：

| 字段 | 类型 | 声明后可用 | 起始版本 | 宿主没有声明时 |
|---|---|---|---|---|
| （无） | | `summary`、`media_row`、`feature` | 3.7.19 | 3.7.18 及更早版本没有 GHCP，不会请求 App |
| `channelPreview` | Boolean | `channel_preview`（[5.5](#55-可选频道预览)） | 3.7.19 | 返回 `media_row` |
| `itemIcon` | Boolean | 条目 `icon`（[5.6](#56-可选条目图标)） | 3.7.20 | 不用改，`icon` 被忽略，只显示文字 |
| `mediaGrid` | Boolean | `media_grid`（[5.7](#57-可选宫格)） | 3.7.22 | 返回 `media_row` |
| `musicPlayer`、`musicSeek` | int | `music_player`（[英文契约](home-content.md#optional-music-player-musicplayer--1)） | 3.7.30 | 返回基础模板或 `items: []` |
| `castPreview`、`castState` | Boolean | 投屏预览，本文尚未公开其字段 | 3.7.34 | 不要使用 |
| `layout` | int | `layout`（[5.9](#59-可选声明式布局)） | 3.7.36 之后的首个版本 | 返回 `media_grid` 或基础模板 |

内容区太小时，支持音乐播放器的宿主也不会声明 `musicPlayer`。所以每次请求都要重新读取能力字段，不要缓存上一次的结果。

以下几项没有能力字段。旧版本会忽略它们，内容仍然正常显示，可以直接写：

| 项目 | 起始版本 | 旧版本上的表现 |
|---|---|---|
| 条目 `showCaption` | 3.7.29 | 宫格小卡只显示封面，不显示标题。封面本身应当能看懂 |
| 条目 `imageAsBackground` | 3.7.30 | 图片显示为行首小缩略图 |
| Manifest `DEFAULT_GRID` | 3.7.30 | 没有默认宫格，等快照到了才显示 |
| `media_grid` 图片透出壁纸 | 3.7.36 之后的首个版本 | 图片后面有深色底板 |

起始版本用于确定测试范围，不要写进代码判断。其他桌面也可以实现 GHCP，它们的版本号与 GenTV 无关。

### 11.2 App 怎样适配新旧版本

按能力从新到旧选择，最后一定落到基础模板：

| 宿主声明 | 返回 |
|---|---|
| `layout` ≥ App 需要的级别 | `layout` |
| 没有 `layout`，但 `mediaGrid` 为 `true` | `media_grid`（内容有主次时），否则 `media_row` |
| 都没有 | `media_row`、`summary` 或 `feature` |

```java
/** 每一级都返回一份完整、合法的快照。 */
private JSONObject snapshot(Bundle request) throws JSONException {
    if (request.getInt("layout", 0) >= 1) {
        try {
            // 其中的 layout.level 写 1，不要照抄宿主声明的数字。
            JSONObject custom = layoutSnapshot(request.getInt("layoutWidthDp", 0), request.getInt("layoutHeightDp", 0));
            if (custom.toString().getBytes(StandardCharsets.UTF_8).length <= 65_536) return custom;
        } catch (JSONException | RuntimeException failed) {
            Log.w("HomeContent", "Custom layout unavailable", failed);   // 继续用下面的模板
        }
    }
    if (request.getBoolean("mediaGrid", false)) return gridSnapshot();   // 最多 9 项
    return rowSnapshot();                                               // 最多 6 项，所有版本都支持
}
```

适配时还要注意：

- **已接入的旧 App**：不改 Manifest，也不改 `PROTOCOL_MAJOR`。把它改成 `1` 以外的值，所有现有版本都会找不到这个 App。不增加新样式也可以，原来的模板在新版本上继续有效。
- **只想做自定义样式的新 App**：仍然要写一份基础模板，否则 3.7.36 及更早版本上什么都不显示。
- **各样式表达同一份内容**：同一业务项使用相同的 `id`、`activity` 和 `actionId`。用户升级 GenTV 后只是样式变化，点击结果不变。
- **各样式的条数上限不同**：降级时由 App 挑出最重要的几项。超过上限的快照会被整份拒绝，不会自动截断。
- **以后的布局级别**：今后宿主可能声明 `layout: 2`，级别 1 的快照在上面继续有效。App 要用级别 2 的能力时，只对声明 2 及以上的宿主发送，对声明 1 的宿主继续发送级别 1。
- **不认识的能力字段**：直接忽略。

### 11.3 宿主兜底：出错时用户看到什么

“收起内容”指内容消失，恢复显示普通的 App 名称，图标仍可正常打开 App。“默认宫格”指 App 在 Manifest 中声明的 [`DEFAULT_GRID`](#58-可选默认宫格)。

| 情况 | 3.7.19–3.7.29 | 3.7.30–3.7.35 | 3.7.36 及以后 |
|---|---|---|---|
| **快照无效**：未知模板、超限、类型错误、非法 URI 或操作 | 收起内容 | 收起内容，**包括已显示的默认宫格** | 同左 |
| 首次请求没有响应 | 1 秒后重试一次，仍无响应则收起 | 有默认宫格则一直显示它，没有则一直等待，内容区空白 | 2 秒后显示默认宫格并每 5 秒重试；没有默认宫格则收起 |
| 返回 `items: []` | 收起内容 | 显示默认宫格，没有则收起 | 同左 |
| 服务无法绑定或中途断开 | 收起内容 | 旧快照未到期则保留，否则显示默认宫格，都没有则收起 | 同左 |
| 刷新时没有响应 | 收起内容 | 旧快照保留到 `ttlSeconds` 到期 | 同左，期间每 5 秒重试 |
| 刷新时返回无效快照 | 收起内容，**旧快照也不保留** | 同左 | 同左 |
| 快照到期且没有新内容 | 收起内容 | 显示默认宫格，没有则收起 | 同左 |
| 单张图片加载失败 | 保留文字和操作 | 同左 | 同左；`layout` 的图片节点留空 |

刷新时返回 `items: []` 有一点不同：3.7.30 起，声明了默认宫格的 App，旧快照会保留到到期，不会立刻清除。注销或撤权时必须发送 [INVALIDATE](#43-失效通知invalidatewhat--3)，不能只返回空内容。

声明了 `MUSIC_PLAYER_DEFAULT` 的音乐 App 是例外：3.7.30 起，遇到无效快照时显示它的默认播放页。

收起内容后，宿主不会自动重试，用户重新选中图标时才再次请求。

支持 `layout` 的宿主对布局内部还有一层兜底：

| 情况 | 处理 |
|---|---|
| 未知的节点 `type` | 改用该节点的 `fallback`；没有则跳过该节点和它的子节点 |
| 未知的属性、枚举值或 `@` 宿主色名 | 忽略，或使用该属性的默认值 |
| 数值超出范围 | 取最接近的允许值 |
| 已知属性类型错误、节点超限、`level` 高于宿主 | 整份快照无效，按上表第一行处理 |

### 11.4 App 必须做的兜底

- [ ] **基础模板**：任何宿主都能收到一份它支持的快照。
- [ ] **先检查再发送**：条数、长度、64 KB 总大小、必填字段和 URI 都符合要求。生成新样式时出错，就改发较旧的样式。
- [ ] **默认宫格**：有稳定入口的 App 应当声明 `DEFAULT_GRID`，覆盖冷启动慢、暂时没有数据和快照到期的情况。它不能覆盖无效快照。
- [ ] **数据还没准备好**：立即返回上次的有效公开数据；没有就返回 `items: []`，不要不响应，也不要等网络。
- [ ] **图片可能缺失**：重要信息写成文字，不要只画在图片里。`layout` 中给图片节点或它的容器设置 `background`，图片失败时不会留下空洞。
- [ ] **空间可能很小**：按 `layoutWidthDp`、`layoutHeightDp` 减少内容；放不下时改发基础模板。

验收时至少覆盖三种请求：不带能力字段、只有 `mediaGrid`、带 `layout: 1`。可以在 App 的测试代码里构造这三种 Bundle，逐一核对返回的模板；有条件时再用 3.7.36 或更早版本的 GenTV 实测一次。

### 11.5 协议版本规则

`PROTOCOL_MAJOR` 元数据、请求 `protocolMajor` 和 JSON `protocolMajor` 均为 `1`。不支持的主版本不得作为 GHCP 1 强行解释。未来不兼容变更必须使用新主版本；附加未知字段被忽略不意味着它们已经被支持。

GHCP 1 的基础能力范围不包含 App 查询展示授权状态、统一错误码回调、分页、差量更新或通用设备控制。自定义样式只通过可选的 `layout` 能力提供；其布局级别独立于协议主版本，新增节点类型或属性时提高级别，旧级别的快照继续有效。Service 被绑定不代表快照已经展示，发送成功也不代表渲染成功。App 不应根据是否收到下一次请求判断用户是否阅读了内容。

支持音乐播控的宿主在 REQUEST 中发送整数 `musicPlayer=1`；支持进度调整时再发送 `musicSeek=1`。音乐模板使用 `music_` 前缀，当前模板为 `music_player`。内容提供方在快照中提供本地化文案，状态和播控使用当前会话的请求 token。应用可以通过 `MUSIC_PLAYER_DEFAULT` 声明同一播放页的初始样式。拿到真实曲目后原位显示曲目信息和可用的待播放歌词，按下开始键才发送播放指令。仅当两端都支持进度扩展且媒体可定位时，状态返回 `seekable=true`，宿主的进度条才可聚焦并发送 `seek`。字段与版本兼容条件见 [音乐播放器扩展](home-content.md#optional-music-player-musicplayer--1)。

GHCP 与 [ADB 桌面配置协议](../desktop-protocol.md)、[旧 Module Card 规范](modules.md)相互独立，不得复用后两者的权限或数据字段作为 GHCP 接入前提。

## 12. 联调、验收与问题定位

### 12.1 使用仓库参考项目

环境：JDK 17、Android SDK 34。以下命令在 GenTV 仓库根目录运行：

```sh
./launcher/gradlew -p launcher --no-daemon :home-content-example:assembleDebug :home-content-example:lintDebug
```

示例产物：`launcher/home-content-example/build/outputs/apk/debug/home-content-example-debug.apk`。安装到明确授权的测试设备后，打开示例选择样式，在 GenTV 中允许展示并加入第一行。不要卸载现有 GenTV、清数据或强降级来绕过签名冲突。普通插件 App 可以由开发者自己的 Android 项目独立构建。

本仓库的 `home_content_only` 与 `home_layout_only`（`layout` 模板）instrumentation 是会写入隔离模拟器测试布局/许可的夹具，**不得在用户真实电视上运行**。真实设备使用正常授权页面和原生布局操作进行验收。既有运行记录见 [2026-11-24 验证](../home-content-validation-2026-11-24.zh-CN.md)，不能把模拟器测试替代目标机型验收。

### 12.2 开发者提交前检查表

- [ ] 元数据在正确启动 Activity 上；主版本类型为整数；服务同包/同 UID 且可绑定。
- [ ] 未授权时不展示；用户可允许/撤销；拒绝授权不妨碍 App 普通启动。
- [ ] 无大图、无封面时可以完整显示有用内容；背景失败时正文不消失。
- [ ] JSON 字节、长度、类型、条目数、TTL、进度和 URI 均符合限制。
- [ ] 六项媒体数据均能通过遥控器到达对应操作，最后一项不会被丢弃。
- [ ] 使用可选样式时：完成 [11.4](#114-app-必须做的兜底) 的兜底清单，并核对新旧两类宿主。
- [ ] 使用 `layout` 时：每个可获焦节点都能用方向键到达；内容区很矮或很窄时不越界。
- [ ] 只供查看的信息不带 `activity`，不获得焦点；只有指向具体业务项的条目才是操作项（见 9.1）。
- [ ] 图标 OK 普通启动；有操作项时按上进入内容；左右移动；按下/返回回到来源图标。
- [ ] 点击正确业务项；Activity 复用时 onNewIntent 能处理；未知 actionId 安全处理。
- [ ] 快速 A→B→A、菜单打断、退出/返回、空内容、超时、服务重启均安全回退。
- [ ] 私人内容获得独立用户许可；注销/撤权后不再通过快照、图片或点击泄露旧数据。
- [ ] 更换 Service/签名后重新授权；普通更新、包移除和重新安装行为已核对。
- [ ] 实际电视的短屏、大字体、RTL、减少动态效果和内存压力经过检查，未测项目明确记录。
- [ ] 分发说明包含支持的 GHCP 主版本、测试过的宿主/设备、数据用途和问题反馈方式，不把未来能力标成已支持。

### 12.3 常见问题

| 现象 | 优先检查 |
|---|---|
| 展示设置里找不到 App | 元数据是否放在真实启动 Activity；版本是否为 integer；组件是否启用/exported；Service 是否同包及宿主可绑定 |
| 找得到但聚焦不显示 | 用户许可、第一行位置、宿主模式/儿童保护/可用空间、响应超时、JSON 类型和动作组件 |
| 新版本能显示，旧版本不显示 | 是否没有检查能力字段就发送了 `layout` 或 `media_grid`；见 [11.2](#112-app-怎样适配新旧版本) |
| 默认宫格闪一下就消失 | 随后返回的快照无效；见 [11.3](#113-宿主兜底出错时用户看到什么) |
| 升级后需要重新允许 | Service 或当前签名身份是否变化，不要通过清除宿主数据解决 |
| 有文字但无图片 | 自有 URI、读取授权、编码大小/边长、准备超时；summary 本来不显示条目封面 |
| 背景更新后仍是旧图 | 是否复用了同一个 URI；换版本化路径，不能加 query 参数 |
| 点击没有进入正确页面 | activity 是否同包且 exported；actionId 是否白名单匹配；onNewIntent 是否处理 |
| 快照重复发送不更新 | 每请求只接受一份；响应当前请求，必要时使用受限 INVALIDATE |
| 截图没有内容但电视看得到 | 区分厂商截图限制、当前焦点和会话状态；使用实体遥控器核对，不据截图异常自动清数据 |

## 13. 实现核对入口

- [HomeContentRegistry.java](../../launcher/app/src/main/java/com/gentv/tv/HomeContentRegistry.java)：发现、签名及展示许可。
- [HomeContentModel.java](../../launcher/app/src/main/java/com/gentv/tv/HomeContentModel.java)：JSON 类型、长度与数量校验。
- [HomeContentController.java](../../launcher/app/src/main/java/com/gentv/tv/HomeContentController.java)：IPC、生命周期、图片、动作及默认渲染。
- [HomeLayoutModel.java](../../launcher/app/src/main/java/com/gentv/tv/HomeLayoutModel.java) 与 [HomeLayoutRenderer.java](../../launcher/app/src/main/java/com/gentv/tv/HomeLayoutRenderer.java)：`layout` 模板的节点校验、上限、绘制与焦点移动。
- [示例 Manifest](../../launcher/home-content-example/src/main/AndroidManifest.xml)与[完整示例 Service](../../launcher/home-content-example/src/main/java/com/gentv/example/ContentService.java)：独立接入参考。

公开发布协议前，应把本文、参考 App 与对应宿主版本一同标记版本并运行兼容验收；本地预览文档不构成商店收录或兼容认证承诺。
