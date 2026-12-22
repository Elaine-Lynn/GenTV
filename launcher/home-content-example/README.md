# Gen 插件 App 开发规范 — reference app (GHCP 1)

中文接入入口：[Gen 插件 App 开发规范](../../docs/reference/home-content-development.zh-CN.md)。

A standalone, offline Android TV app demonstrating [Gen 插件 App 开发规范](../../docs/reference/home-content.md) (GHCP 1). Package: `com.gentv.example.homecontent`. It does not use GenTV's signing key, Module Card spec 1 or ADB desktop configuration permissions. Its only data are fictional metrics, original geometric JPEG artwork and mock media progress. It requests no permissions, reads no personal data, and starts no background service. Its bound service runs only while a host connects.

## Build

JDK 17 and Android SDK 34:

```sh
./launcher/gradlew -p launcher --no-daemon :home-content-example:assembleDebug :home-content-example:lintDebug
```

Output: `launcher/home-content-example/build/outputs/apk/debug/home-content-example-debug.apk`. This is a local debug reference APK, not an official signed weather/media product and not embedded in the Launcher or phone companion.

Install onto an explicit authorized emulator serial:

```sh
adb -s <emulator-serial> install -r launcher/home-content-example/build/outputs/apk/debug/home-content-example-debug.apk
adb -s <emulator-serial> shell am start -n com.gentv.example.homecontent/com.gentv.example.ExampleActivity
```

Choose Summary, Media row, Feature or one of the two Custom layouts (cards, or a panel beside a scrolling shelf of twelve posters). Back in GenTV, open Launcher settings → Desktop content, explicitly allow the example, and place its icon in the first row. Summary is display-only and never takes focus; in Media row and Feature, Up enters content and Down/Back returns. OK on the normal tile still opens the app. Custom layout uses the optional `layout` capability: the app arranges host-drawn primitives itself (a display-only panel and two cards that take focus), and returns the media row to a host that does not advertise it. Empty, malformed, nonresponse and missing-background modes demonstrate safe fallback. The sample Activity also accepts `example.mode` for emulator automation; this only switches fictional fixture data.

## Source map

- AndroidManifest.xml: launch activity metadata and exported bound service.
- ContentService.java: Messenger request/reply, snapshots, the optional `layout` template with its fallback, and an example of granting a URI to the verified caller.
- LayoutGallery.java: more `layout` pages, listed in the app below the basic ones. Ten that a host draws (arrangements the fixed templates cannot make, sixteen awkward pictures, a page that changes every three seconds, values at and past every limit, unknown node types and properties, a snapshot just under 64 KB) and twelve that a host must refuse whole. `-e home_layout_only true` checks all of them on an emulator.
- HomeHostTrust.java: Home activity and sending UID checks for public data.
- ExampleActivity.java: ordinary entry point, template selection and content action destination.
- res/raw/landscape.jpg: original local geometric test artwork, supplied as an android.resource URI.

The repository MIT licence applies. There are no third-party data feeds or bundled copyrighted media.

## Important authorization boundary

The service checks that Android's positive sending UID maps to exactly one non-empty package name and that the package is enabled and has no shared UID. After those checks, it accepts `com.gentv.tv` directly. For other packages, it queries `ACTION_MAIN` with `HOME`, `COMMON_HOME`, then `HOME.CC`, using flags `0`. A match must be an exported activity in the caller's package. It is effectively enabled when its component setting is `ENABLED`, or when the setting is `DEFAULT` and the manifest enables it.

Some TV ROMs, including Dangbei, filter third-party activities from standard `HOME` queries even when a launcher can be opened. The manifest declares visibility for all three intent categories and explicitly for `com.gentv.tv`. A qualifying launcher can request the sample's **public fictional data** when opened from the app list, without being selected as the default Home or using a particular signing certificate.

For private content, ask the user to approve the verified host package and signing certificate. Enforce that approval on snapshots, images and actions, and invalidate sessions and revoke URI access on logout or revocation.

No host SDK dependency is necessary: implement the documented framework Messenger wire contract. Providers may use Java or Kotlin and their own licences and signing keys.
