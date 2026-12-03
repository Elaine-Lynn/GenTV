# GenTV implementation and validation

Current public source: [Elaine-Lynn/GenTV](https://github.com/Elaine-Lynn/GenTV). TV identity: `com.gentv.tv`; phone identity: `com.gentv.mobile`; phone debug identity: `com.gentv.mobile.debug`.

The TV source is under `launcher/`. The phone source is under `phone/`, including the shared framework and offline device data. The phone builds the current GenTV TV APK from source and verifies its identity, signing certificate and hash before embedding it. It does not deliver alternative desktop products.

Desktop requests use the authorised ADB shell and the permission-protected receiver described in [desktop-protocol.md](desktop-protocol.md). No receiver permission is relaxed by the branding migration. Legacy schema input and installed-package recognition remain explicit compatibility paths; they do not redefine current GenTV identity.

The website is `https://www.gentv.me`. The API base is build configuration (`gentvApiBaseUrl`); official releases use `https://api.gentv.app/tv/`, and builds without it have no online features. Configuration in source does not independently verify every deployed endpoint.

Validation commands are in [CONTRIBUTING.md](../CONTRIBUTING.md#before-opening-a-pull-request). Historical measurements remain in [emulator-performance.md](emulator-performance.md); they are not new measurements or a comparison against a device verified today. Optional local performance baselines are not part of the distributed product tree.

Existing user data, signing keys, application IDs and update streams are retained. Release version numbers must be incremented for a later published update.

Planned architecture: [Open home content product and implementation plan](home-content-plan.zh-CN.md). Its checklists describe future work and must not be read as validation of the current launcher.

Local source preview: [Gen 插件 App 开发规范](reference/home-content-development.zh-CN.md) (GHCP 1; [English wire reference](reference/home-content.md)), [standalone provider example](../launcher/home-content-example/README.md), and [2026-11-24 validation](home-content-validation-2026-11-24.zh-CN.md). This is not an online release or real-TV acceptance record.

Debug builds of the TV app include a focus-clip audit (`launcher/app/src/debug/java/com/gentv/tv/FocusClipAudit.java`; release builds do not contain it). After each focus change it checks whether an ancestor's `clipChildren`, `clipToPadding`, clip bounds or outline cuts off the focused view's scaled drawing, and logs any overflow under the `FocusClip` tag. To check every focusable in the focused window in turn, run `adb shell am broadcast -a com.gentv.tv.FOCUS_AUDIT -p com.gentv.tv` and read `adb logcat -s FocusClip`. Leanback grids expose only their focused item, so walk those screens with the remote instead.

## TV screen adaptation

The TV app uses [AndroidAutoSize 1.2.1](https://github.com/JessYanCoding/AndroidAutoSize/tree/v1.2.1), configured by `TvScreen` and the manifest for a 1280×720 dp landscape design. The scale follows the drawable app area, rather than the HDMI output resolution or the firmware's DPI: a 4K output can still have a 1080p app compositor. Normal 16:9 screens fit by width; wider screens fit by height so controls keep their proportions and remain within the screen. System font scaling is retained.

Activity lifecycle adaptation covers XML, programmatic views and dialogs, including contexts using `LauncherLocale`. Main also refreshes adaptation when it handles a display configuration change and rebuilds views when their cached density changes. This changes resources inside the app process only; it does not issue display commands or change system density, HDMI resolution or other applications.

`TvScreenTest` checks the scale policy for 720p, 1080p, 1440p, 4K and other aspect ratios. Those calculations are not real-device certification of each output mode. On an Android 14 Google TV Streamer with a 1920×1080 app compositor and system density 320 dpi, the app uses density 1.5: the existing 428dp Control Center panel measures 642px instead of 856px.

All app-owned Dialogs, native alert prompts and PopupWindow menus explicitly use the KeyMappingDialog window transition (`android.R.style.Animation_Dialog`) through `DialogMotion`, `TvDialog`, `TvAlertDialogBuilder` and `TvPopupWindow`. Window size is configured before show, not during an on-show callback or after the first draw. Translucent Control Center, share-code and update panels use that style's enter animation on their panel content. No second content fade, slide or scale is layered over a window transition. Animation-off and reduced-motion settings disable the shared transition; button focus effects remain independent. `tools/test_tv_dialog_motion.py` prevents new app popup constructors from bypassing these shared entry points. System-owned permission and installer windows remain controlled by Android.
