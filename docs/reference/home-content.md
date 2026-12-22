# Gen 插件 App 开发规范 — GHCP 1 wire reference

This is the English wire reference of **Gen 插件 App 开发规范** (the Gen plug-in app development spec; protocol identifier GHCP 1). The full developer guide is [Gen 插件 App 开发规范（中文）](home-content-development.zh-CN.md) (setup, code, field constraints and acceptance checklist).

Implementation status: local source supports discovery, explicit user permission, asynchronous Messenger snapshots, three base native templates, optional image backgrounds and an optional provider-defined `layout`. This is a developer preview, not a claim of a public release or real-TV certification. The source-built reference app is [launcher/home-content-example](../../launcher/home-content-example/README.md).

This spec is separate from [ADB desktop configuration](../desktop-protocol.md) and [Module Card spec 1](modules.md). Extensions are independent Android apps, with their own package/signing keys. There is no downloaded executable code, account requirement, official server requirement or catalogue approval requirement.

## Requirements

The host is GenTV TV with GHCP 1 support running **Android 5.0 (API 21) or later**. The host relies on `Message.sendingUid` to confirm that a snapshot came from the permitted app, and Android only provides it from API 21. GenTV TV itself still installs on Android 4.2 and later; below Android 5.0 it hides Desktop content and Gen extensions and never binds a provider. A provider app may choose its own `minSdk`, but its content only appears on Android 5.0+ TVs. Current validation covers API 28 and API 36 emulators.

## 1. Declare a provider

On a real exported, enabled `MAIN` + `LEANBACK_LAUNCHER` or `LAUNCHER` activity:

```xml
<activity android:name=".MainActivity" android:exported="true">
    <intent-filter>
        <action android:name="android.intent.action.MAIN" />
        <category android:name="android.intent.category.LEANBACK_LAUNCHER" />
    </intent-filter>
    <meta-data android:name="com.gentv.tv.home.PROTOCOL_MAJOR" android:value="1" />
    <meta-data android:name="com.gentv.tv.home.CONTENT_SERVICE" android:value="com.example.ContentService" />
</activity>
<service android:name=".ContentService" android:exported="true">
    <intent-filter>
        <action android:name="com.gentv.tv.home.BIND_CONTENT" />
    </intent-filter>
</service>
```

For Android 11+ package visibility, declare `com.gentv.tv` and three separate `android.intent.action.MAIN` queries in the provider manifest's `<queries>`. Use `android.intent.category.HOME`, `android.intent.category.COMMON_HOME`, and `android.intent.category.HOME.CC`. Some TV ROMs, including Dangbei, filter third-party activities out of standard `HOME` results even when the launcher can open. See the [manifest example](home-content-development.zh-CN.md#3-androidmanifest-声明).

`CONTENT_SERVICE` is a fully-qualified class name, relative `.Class`, or flattened component. The activity and service must be in the same package and UID. The host rejects unavailable/foreign/disabled components and multiple current signers. Bind permissions, if any, must already be granted to the host. No system permission is needed for ordinary integration. Do not remove your normal launch activity: OK on its icon still opens it.

The owner opens **Launcher settings → Desktop content**, enables this app, then places its icon in the first row. Permission is bound to activity, service and current signing certificate. Signing identity or service changes require another explicit permission. Catalogue installation does not imply permission to display content. Module Card permission does not imply GHCP permission. There is no global switch: desktop content is on by default, and each app is allowed or withdrawn on its own.

No auto-reorder occurs. Content is disabled while child protection is enabled. A layout with insufficient space hides content instead of covering controls.

## 2. Messenger transport

Return an `android.os.Messenger` Binder from `Service.onBind`. Requests and replies use only Android framework `Message`/`Bundle`, primitive fields and a JSON string. No custom Parcelable, RemoteViews, PendingIntent, bitmap, executable UI or serialised Intent is accepted.

Host request:

| Field | Value |
|---|---|
| Message.what | `1` (REQUEST) |
| Message.arg1 | Opaque request token; echo unchanged |
| Message.replyTo | Host callback Messenger |
| Bundle.protocolMajor | integer `1` |
| Bundle.component | The declared launch component, flattened short string |
| Bundle.locale | BCP-47 language tag |
| Bundle.widthDp / heightDp | Available content area; hints only |
| Capability fields | What this host can draw beyond the base templates; see [Version adaptation and fallbacks](#version-adaptation-and-fallbacks). Absent means unsupported |

Provider reply:

| Field | Value |
|---|---|
| Message.what | `2` (SNAPSHOT) |
| Message.arg1 | Request token unchanged |
| Bundle.snapshot | UTF-8 JSON object encoded as a Java String, at most 65,536 bytes |

The host accepts only the first response per request, and verifies Android's `Message.sendingUid` equals the discovered provider UID. Tokens are session-specific; late replies are discarded after the session changes. Request preparation/discovery is asynchronous. Answer within one second: hosts up to 3.7.29 wait one second, and hosts from 3.7.36 allow two seconds from binding to a validated snapshot. A packaged default grid shows meanwhile and is refreshed in place. [Version adaptation and fallbacks](#version-adaptation-and-fallbacks) lists what each failure does. The host retains at most one bound provider, and unbinds on leaving the relevant Home session.

While bound, the provider can send `what=3` (INVALIDATE), with the same token, to immediately clear a snapshot/background, e.g. on logout or access revocation. This immediately clears the old session and returns content focus to its source icon. If that source remains active, the host requests fresh authorized data; private providers must deny reads after logout/revocation. Invalidation refetches are limited to one per second; a faster repeat clears without auto-refetch until the owner refocuses. Repeated SNAPSHOT messages are not a push stream. The host refreshes foreground snapshots shortly before expiry when their TTL is greater than two seconds; each refresh has a new request token. Expiry is measured from receipt using elapsed time, not the provider's wall clock.

A provider must verify the host using Android's `sendingUid` and PackageManager. For public data, the [reference check](../../launcher/home-content-example/src/main/java/com/gentv/example/HomeHostTrust.java) requires a positive UID that maps to exactly one non-empty package name, an enabled `ApplicationInfo`, and a null `sharedUserId`. After those checks, accept `com.gentv.tv` directly. For other packages, query `ACTION_MAIN` with `HOME`, `COMMON_HOME`, then `HOME.CC`, using flags `0`. Accept an exported activity in the caller's package if the component setting is `COMPONENT_ENABLED_STATE_ENABLED`, or if it is `COMPONENT_ENABLED_STATE_DEFAULT` and `ActivityInfo.enabled` is true. This accommodates manually launched desktops and alternate package names or signing certificates. Keep the fixed `com.gentv.tv.home.*` protocol strings.

Any qualifying Home app can request public data. For private content, require explicit user approval of the verified package and its signing certificate, and verify current account and data permissions. Apply the same policy to snapshots, images and actions. Invalidate sessions and revoke grants when access or account state changes.

## 3. Snapshot schema

```json
{
  "protocolMajor": 1,
  "snapshotId": "weather-42",
  "template": "summary",
  "title": "今天，也有好心情",
  "subtitle": "天气摘要",
  "privacy": "public",
  "ttlSeconds": 30,
  "background": null,
  "items": [
    {
      "id": "temperature",
      "title": "18°",
      "subtitle": "多云"
    }
  ]
}
```

| Field | Contract |
|---|---|
| protocolMajor | Required integer 1; incompatible versions are not reinterpreted |
| snapshotId | Required nonempty string, at most 80 characters |
| template | `media_row`, `summary`, or `feature`; also `channel_preview`, `media_grid` or `layout` when the host advertises it |
| title | Required nonempty string, at most 80 characters |
| subtitle | Optional string, at most 160 characters |
| privacy | Required `public` or `personal`; both stay in memory only |
| ttlSeconds | Required integer 1–300; expired content/images disappear |
| background | Optional image URI string or null; absent/null/empty means no app background |
| items | Required array; empty means no content, not a failure |
| item.id | Required nonempty unique string, at most 80 characters |
| item.title | Required nonempty string, at most 80 characters |
| item.subtitle | Optional string, at most 160 characters |
| item.image | Optional image URI or null |
| item.progress | Optional finite number 0–1 |
| item.activity | Optional flattened exported activity component in the provider's package; makes the item a focusable action (see [Focus](#focus-display-only-or-actionable)) |
| item.actionId | Optional opaque string, at most 80 characters; requires activity |
| item.group | Optional string, at most 24 characters; `media_grid` list heading, ignored elsewhere |
| item.showCaption | Optional Boolean, defaults to false. Shows title and subtitle over the image on a stacked `media_grid` card. |

Maximum items: `media_row` 6, `media_grid` 9, `summary` 3, `feature` 1. Media cards scroll horizontally and all accepted actions are reachable. Missing actions make an item informational; they do not cause the host to guess a deep link. Source attribution always comes from installed app identity. Text controls and bidi override/isolate characters are refused. Duplicate keys/IDs, excessive nesting (over 24), oversized strings, invalid types and trailing payload are rejected. Unknown optional keys are ignored. Future required capabilities must use a compatible extension/major-version contract; GHCP 1 does not accept arbitrary new templates; a provider that needs its own arrangement uses the optional `layout` below.

Each response is a complete snapshot, not a patch. Omitted background never inherits a prior snapshot's image. Different `snapshotId` does not grant an application more privileges. Revisions should use stable item IDs to help preserve focus.

### Version adaptation and fallbacks

One app package serves every GenTV version. Read the capability fields of each request and return a template that host draws. Do not test the GenTV version number, and do not send a new template first to see whether it works: only the first response to a request counts and failures are not reported.

| REQUEST field | Allows | Since | When absent |
|---|---|---|---|
| none | `summary`, `media_row`, `feature` | 3.7.19 | 3.7.18 and older have no GHCP |
| `channelPreview` (Boolean) | `channel_preview` | 3.7.19 | Return `media_row` |
| `itemIcon` (Boolean) | item `icon` | 3.7.20 | Nothing to do; `icon` is ignored |
| `mediaGrid` (Boolean) | `media_grid` | 3.7.22 | Return `media_row` |
| `musicPlayer`, `musicSeek` (integer) | `music_player` | 3.7.30 | Return a base template or `items: []`; also absent when the content area is too small |
| `castPreview`, `castState` (Boolean) | Cast preview; its fields are not published yet | 3.7.34 | Do not use |
| `layout` (integer) | `layout` | First release after 3.7.36 | Return `media_grid` or a base template |

These have no capability field; older hosts ignore them and still show the content: `showCaption` (3.7.29), `imageAsBackground` and the `DEFAULT_GRID` declaration (3.7.30), and wallpaper showing through translucent `media_grid` pictures (first release after 3.7.36; older hosts draw a dark surface behind them).

Choose from new to old: `layout` when advertised at the level you need, else `media_grid` when advertised and suitable, else a base template. Every provider **must** implement a base template. Keep the same `id`, `activity` and `actionId` for the same thing in every template, and cut the list to each template's own maximum. Keep `PROTOCOL_MAJOR` at 1; no current host finds an app that declares another value. A level 1 layout stays valid on hosts that advertise a higher level.

What the user sees when something goes wrong. "Ends" means the content disappears, the ordinary app name returns and the host asks again only when the icon is focused again. "Grid" is the packaged `DEFAULT_GRID`; without one, the content ends.

| Case | 3.7.19–3.7.29 | 3.7.30–3.7.35 | 3.7.36 and later |
|---|---|---|---|
| Invalid snapshot, including an unknown template, first or on refresh | Ends | Ends, **even when the grid or an earlier snapshot is on screen** | Same |
| No first response | One retry after 1 s, then ends | Grid stays; without one the area stays empty | Grid after 2 s with a retry every 5 s |
| `items: []` | Ends | Grid | Same |
| Binding fails or is lost | Ends | Unexpired snapshot stays, else grid | Same |
| No response to a refresh | Ends | Earlier snapshot stays until its TTL ends | Same, with a retry every 5 s |
| Snapshot expires | Ends | Grid | Same |
| A picture fails | Text and actions stay | Same | Same; a layout image node stays empty |

From 3.7.30, an empty refresh from an app with a default grid leaves the earlier snapshot up until its TTL ends. On logout or revocation send INVALIDATE; an empty snapshot is not enough.

An app that declares `MUSIC_PLAYER_DEFAULT` returns to that packaged surface after an invalid snapshot, from 3.7.30.

So the default grid does not protect against an invalid snapshot, and a layout node's `fallback` works only on hosts that already draw `layout`. Check limits and the 65,536-byte size before sending, and fall back to an older template when building the new one fails. Test three requests: no capability fields, `mediaGrid` only, and `layout: 1`. Sample code is in the [developer guide](home-content-development.zh-CN.md#112-app-怎样适配新旧版本).

### Optional layout (layout = 1)

A host can advertise integer `layout` in REQUEST: the highest layout level it draws (this section defines level 1), with integers `layoutWidthDp` and `layoutHeightDp`, the exact canvas for the root node (the content area inset by 10 dp on every side for focus rings). A provider may then return `template: "layout"`: it arranges host-drawn primitives itself, so a new look no longer needs a new host release. Return a base template to a host that does not advertise the level you need. The host still decides where the content area is, the entrance, exit and background motion, the focus ring and what the direction keys do at the content's edge.

In a layout snapshot `items` must be present and empty, `title` is still required (it names the content for accessibility and is not drawn), `subtitle` is ignored and `background` keeps its meaning. The snapshot carries an object `layout`: required integer `level` (at most the advertised value), required node `root` (it always fills the canvas; a layout that draws nothing is treated as no content) and optional `initialFocus`, the `id` of the node that takes focus on entry.

Node `type` is `box` (children stacked, later on top), `row`, `column`, `scroll` (horizontal, exactly one child, cuts content at its own left and right edges and keeps its position across a refresh), `text`, `image` or `progress`. Lengths are dp, text sizes sp; out-of-range numbers are clamped.

| Property | Contract |
|---|---|
| id | String, at most 40, unique in the snapshot; required on a node with `action` |
| width / height | Number 0–4000 (never more than the screen), `"fill"` or `"wrap"` (default) |
| weight | 0–100; shares the main axis of a `row` / `column` parent |
| aspect | 0.2–5, width over height; derives the side that is not decided |
| margin / padding | Number, or `[start, top, end, bottom]`; each 0–200 |
| alignX / alignY | `start`/`center`/`end` and `top`/`center`/`bottom` inside a `box`; the cross axis inside a `row` or `column` |
| background | A colour, a host surface, or `{"colors": [2–3 colours], "angle": 0–315 in steps of 45}` (0 start to end, 90 bottom to top, 270 top to bottom, the default) |
| radius | 0–64; also clips children |
| border | `{"width": 0–4, "color": colour}` |
| opacity | 0–1 |
| gap / justify | `row` / `column` only: spacing 0–200; `start`/`center`/`end` along the main axis |
| text: text | Required string, at most 200, same character rules as titles |
| text: size, fontWeight, color | 10–96 (default 14); `light`/`regular`/`medium`/`bold`; default `@text` |
| text: maxLines, textAlign, letterSpacing, lineSpacing, shadow | 1–6 (default 1, ellipsised); `start`/`center`/`end`; −0.05–0.5 em; 0.8–2.0; Boolean, default true |
| image: src | Required image URI, same rules as section 4. Both sides must be decided before the picture arrives (number, `fill`, `weight` or `aspect`), never `wrap` |
| image: fit, tint, alpha | `cover` (default) or `contain`; a colour that tints a monochrome glyph; Boolean keeping the alpha channel |
| progress: value, color, trackColor | Required 0–1; colours. Fills the width and is 3 dp high by default |
| action | `{"activity", "actionId"}`, validated and launched exactly like an item's; allowed on `box`, `row`, `column`, `image` and `text`, never inside another action |
| label | Required with `action`, at most 120: the accessibility text |
| focus | `{"scale": 1.0–1.08, "background": colour or gradient, "ring": colour}` |
| fallback | A node used in place of this one when the host does not know its `type` |

Colours are `#RRGGBB` or `#AARRGGBB`; a malformed `#` colour rejects the snapshot. Host colours start with `@`: `@text`, `@textSecondary`, `@textMuted`, and for `background` only `@surface` and `@surfaceMedia`, which switch to their focused form on a focused node.

A node with `action` takes focus; one without is display-only, and so is an action that got no room or lies wholly outside the canvas and outside a `scroll`. The host always draws the focus ring (a provider may recolour it, never below about 70% opacity) and moves focus by position: first the nearest action in the same row or column in that direction, otherwise the nearest diagonal one. Up with nothing above goes to the top bar, Down with nothing below and Back return to the source icon, Left and Right with nothing that way stay put; inside a `scroll` they only look along the same row and stop at its end rather than jump to another row. Of two equally near targets the earlier in document order wins. A refresh keeps focus by node `id`, then by the same `activity` and `actionId`.

Limits for level 1: 96 nodes, tree depth 8, 24 actions, 16 images, 2 `scroll` nodes (not nested). A snapshot over a limit is rejected, not truncated. Unknown properties are ignored, unknown enumeration strings and host colour names use the default, a known property of the wrong JSON type rejects the snapshot when it applies to that node's type (one that does not apply is ignored like an unknown one), and a node of an unknown `type` is skipped with its subtree unless it carries a `fallback`. New node types or properties raise the layout level; new kinds of node and new interactions still need a host release. Examples are in the [developer guide](home-content-development.zh-CN.md#59-可选声明式布局).

## 4. Images and actions

Images support only `android.resource://<your package>/<resource id>` and `content://<your own provider>/...`. Maximum URI length is 1,024 characters; query, fragment and user-info are rejected. The provider must belong to the extension's own package/UID. No arbitrary filesystem path or HTTP(S) download is performed by GenTV. For mutable image versions use distinct owned resource paths; the same background URI within a session is treated as unchanged.

If a content provider needs grants, pass the verified caller package to `grantUriPermission` with `Intent.FLAG_GRANT_READ_URI_PERMISSION` for the specific image URI. Revoke the grant when access ends. A URI in a Messenger Bundle confers no permissions. Private image providers must enforce the same host authorization as snapshots.

Image reads and decoding are asynchronous, best effort and bounded: 2 MiB encoded bytes per image, input edges at most 8,192 pixels, sampled to at most approximately 480×300 for item art / 1280×720 for backgrounds. Background preparation deadline is two seconds; a late image does not suddenly appear. Control/JSON, image reads, and cancellation use separate process-wide bounded executors (2 / 2 / 1 workers). An uncooperative image provider cannot grow threads across Activity recreation or starve other providers’ text/control work; exhausted image capacity falls back to text. Decode ownership has a 12 MiB session budget, with additional transient decode/render overhead to be measured on real devices. Images are never saved into a desktop export, disk snapshot cache, telemetry or logs. Optional unreadable/foreign/invalid image resources fall back to text/default wallpaper; malformed JSON field types or forbidden URI schemes reject the malformed snapshot.

For an actionable item, GenTV revalidates that `activity` is enabled/exported, accessible, and in the same current package/UID before launching it. The launch is an explicit `ACTION_VIEW` with **one** string extra:

```java
getIntent().getStringExtra("com.gentv.tv.home.ACTION_ID");
```

No caller-provided Intent flags, extras, grant flags or cross-package destinations are accepted. Activities must perform their own authorization and confirmation before any side effect. The host's child restriction still applies. Standard item actions navigate to the app.

### Optional music player (musicPlayer = 1)

Music template identifiers use the `music_` prefix. Each template still requires explicit host support.

A host can advertise integer `musicPlayer=1` in REQUEST. A host that also supports seeking can advertise integer `musicSeek=1`. A provider returning template `music_player` supplies a standard snapshot with one item identifying the surface. The top-level `background` supplies a full-screen wallpaper when the surface is visible. Hosts that omit this capability can receive an empty standard snapshot.

The provider supplies localized copy in the snapshot object `musicLabels`. Required fields are `start`, `play`, `pause`, `previous` and `next` (up to 40 characters each). Optional `loading` and `noLyrics` allow up to 100 characters each. A non-empty track title makes the playback surface visible. A provider with a ready starting queue can send the first track's metadata with status `idle`. The main transport button sends `start` in that state.

The launch activity can declare `com.gentv.tv.home.MUSIC_PLAYER_DEFAULT` as an `android:resource` pointing to a packaged XML resource. Its root is `music_player`. Use the same label names as XML attributes referencing owned string resources, with optional `idleTitle` (80 characters), `unavailable` (100 characters) and `background` (an owned drawable). A compatible host can show this playback surface before a connection or live track is available. Selecting the start control connects if needed and sends one `start` after the host validates the snapshot. Receiving a snapshot or track state leaves playback under user control.

The provider sends `what=4` with the request token in `arg1` and a JSON object in Bundle string `state`. Use up to 4,096 UTF-16 code units per update. The object carries `status` (`idle`, `loading`, `playing` or `paused`), title and artist (up to 80 and 100 characters), optional owned `image` URI, position and duration as integer seconds, exactly five lyric lines of up to 100 characters each, `activeLine` (-1 or 0–4), and Boolean `previous` and `next` flags. An empty title returns the surface to its packaged presentation when declared. With an empty title, optional `notice` (100 characters) indicates that data is unavailable. Optional Boolean `imagePending` lets the host keep the decoded artwork while a replacement is being fetched. Optional Boolean `seekable` lets the host focus its progress control only after the provider advertised `musicSeek=1` and the media supports accurate seeking. Providers send state after accepting a request and on changes. A ready queue may include lyric lines with `activeLine=-1` so the host can show lyrics before playback starts.

The host sends `what=5` with the active token in `arg1` and Bundle string `action`. Supported actions are `start`, `play`, `pause`, `previous` and `next`. When both sides support `musicSeek`, the action `seek` also includes integer `position` in whole seconds; providers bound it to the current duration and seekable state. Providers validate the host UID and the active token on every command. Providers can fulfill a start request once data arrives while the requesting session is active. The host ignores stale tokens and bounds validation and rendering. If the connection is lost, the packaged presentation lets the user try to connect again. A snapshot refresh can reuse the active binding and controls.

## 5. Default presentation and keys

The normative [presentation contract](home-content-presentation.zh-CN.md) applies to all templates:

- No app background by default. Content floats above the owner's existing wallpaper; covers are not automatically used as wallpaper.
- An allowed extension's icon does not show the app name above the first row first; the content fades in directly. The ordinary name returns only if content fails, times out or ends.
- About 200 ms focus dwell, then native content moves a short distance and fades in (initial 280 ms; exit 180 ms; about 20 dp).
- Optional background loads independently and softly fades over approximately 700 ms; content never waits for it. Background failure does not remove valid text.
- Rapid navigation cancels old work/animations; late images cannot replace the current source. At most two temporary background layers during fading.
- Reduced motion removes movement and uses a short fade; disabled system animations snap to final state.
- Up from a first-row icon enters actionable content; Left/Right navigate; Down/Back returns to source; Up from content reaches the top bar. Back's key-up is consumed so it cannot also trigger the screensaver.
- Leaving the first row does not hide content. Up to the top bar keeps it as it is. Down from the top bar enters content that has actions (back to the item that went up, else the top-edge item nearest the focused button); display-only and channel-preview content is skipped and focus returns to the source icon. Moving to a lower row scrolls the content up together with the first row, clipped below the header. Focusing another first-row icon replaces it.
- Leaving Home, losing window focus, opening menus/screen saver, revoking consent or changing packages clears the active session. Personal content is hidden immediately at expiry/revocation.

### Focus: display-only or actionable

Focus is decided by the data. An item with `activity` is an action and the host gives it focus; an item without one is display-only. The host never makes content focusable just because it is shown, and never guesses a deep link.

- Glanceable information (weather, time, device status, a daily summary) is display-only: omit `activity` and `actionId`. OK on the app's icon opens the app for details.
- Do not add an action whose destination is the same as the icon's ordinary launch; it only adds a focus stop that duplicates the icon.
- Add `activity` and `actionId` only for items that open a specific thing: resume an episode, open an album, tune a channel. `media_row` and `feature` cards usually qualify; `summary` items usually do not.
- Display-only items must not say "tap to open" or "press OK".
- When every item is display-only, focus never enters the content: Left/Right change source, Up skips the content straight to the top bar, OK opens the app.

The official Gen Weather follows this rule and never takes focus. Gen Extensions catalogue review checks it too.

The current native preview renderer does not implement every exploratory screenshot layout. Summary, media row and feature are the base templates. A host advertising the optional Boolean `channelPreview` in REQUEST also accepts the [channel preview extension](home-content-development.zh-CN.md#55-可选频道预览). A host advertising `itemIcon` accepts an optional item `icon` (same URI rules as `image`, a white glyph on transparent) and draws such summary items, and media-row items without `image`, as text cards with a large glyph ([item icons](home-content-development.zh-CN.md#56-可选条目图标)). Media-row items with a cover are one rounded glass card: cover, then title and subtitle; the whole card takes focus, and progress is a thin line on the cover. A host advertising `mediaGrid` accepts the [grid](home-content-development.zh-CN.md#57-可选宫格) `media_grid` (up to 9 items, up to four columns, centred with margins): item 1 is a tall lead card (about 4:5, cover decoded within 600 × 600, title and subtitle at its top left), items 2–3 two stacked 16:10 cards (artwork only by default, with a bottom caption when `showCaption` is true), items 4–9 up to two lists of three rows on glass panels (small 16:10 thumbnail, one line of title, one of subtitle). Consecutive rows sharing the optional item string `group` (at most 24 characters) form one list headed by it. Columns are equal height (at most about 280 dp); slots never stretch. Only the snapshot title is shown (the subtitle only when there is ample height). Up/Down move within a column (top bar above, dock below), Left/Right to the nearest item of the next column; the dock enters the lead card. Return `media_row` to hosts that do not advertise it. Runtime images are memory-only; return-to-Home fetches a fresh snapshot.

## 6. Build and verify

```sh
# JDK 17, Android SDK 34
./launcher/gradlew -p launcher --no-daemon :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :home-content-example:assembleDebug :home-content-example:lintDebug
```

On an isolated authorized emulator/device, install both debug APKs, open the reference app to choose a template, then allow it under Desktop content and add its icon to the first row. Do not overwrite a differently signed installed GenTV or uninstall it to make this test work. The sample does not change default Home.

The emulator-only integration fixture is run through the existing test runner with `-e home_content_only true` (`-e home_layout_only true` for the `layout` template); it writes an isolated emulator's GenTV order/consent for the sample. It must never be used on an owner TV. See [validation](../home-content-validation-2026-11-24.zh-CN.md) for exact checks and remaining real-device boundaries.

Official Android references: [Messenger Message and sendingUid](https://developer.android.com/reference/android/os/Message), [ContentResolver image access/cancellation](https://developer.android.com/reference/android/content/ContentResolver).
