# Native settings and input route audit

Reference: Aerial TV commit `d38f1f5924c978943f5fd39dc6eb9db534dd3493`:

- [SystemState.kt](https://github.com/pengchujin/aerial-tv/blob/d38f1f5924c978943f5fd39dc6eb9db534dd3493/app/src/main/java/app/orchard/tv/system/SystemState.kt): `settingsIntent`, `settingsActivityIntent`, `settingsFallbacks`, `networkSettingsIntents`, `openPictureSettings`, `openInputPicker`, `openXgimiInput`.
- [SettingsLaunch.kt](https://github.com/pengchujin/aerial-tv/blob/d38f1f5924c978943f5fd39dc6eb9db534dd3493/app/src/main/java/app/orchard/tv/system/SettingsLaunch.kt): same-task AOSP settings and immediate-return fallback.
- [Lite SystemIntents.kt](https://github.com/pengchujin/aerial-tv/blob/d38f1f5924c978943f5fd39dc6eb9db534dd3493/lite/src/main/java/app/orchard/tv/lite/SystemIntents.kt): older LeTV EUI settings and source/network broadcasts.

This checklist covers the four GenTV control-center entry points (Settings, Network,
Display/Picture, Inputs) and their launch fallbacks. GenTV also supplements its
existing source profiles with the Philips/Tencent HiSilicon and Xiaomi routes below.

## Settings and network entries

| Firmware | Settings | Network | Relevant fallback / parameters |
|---|---|---|---|
| Changhong | `Changhong.EasySetting` → `com.changhong.easysetting/.MainService` | Same service, `StatusBar_to_netset=true` | Service failure continues to activities |
| XGIMI | `SettingService`, `data=Settings://com.xgimi.misckey.main/mainPage` | `data=Settings://com.xgimi.settings.net/wifi_misckey` | `packageName=com.xgimi.misckey`, `unlocked=false`; VIEW URI and XK03U Android 8 `com.xgimi.newsettings.mock.MockActivity` fallbacks |
| FengOS | `cn.formovie.fengos.settings/...MainActivity` | Standard Wi-Fi action before AOSP when native panel exists | Network action is not incorrectly restricted to the panel package |
| Konka | `SettingService`, then `MainSettingsActivity` / `com.konka.systemsetting/.MainActivity` | Standard / settings fallback | Service action `com.konka.settings.action.SETTING_MAIN_VIEW` |
| Konka 9652 Smartisan TNT | Prefer the callable system `ACTION_SETTINGS` target in the `com.smartisan.settings.` class namespace | Standard / settings fallback | If the Activity fails to start, try the existing Konka service and other candidates |
| Xiaomi | `com.xiaomi.mitv.settings.SETTINGS` → `entry.MainActivity` | `WIFI_SETTINGS` → `MitvWifiActivity`; Ethernet action on wired connections | MiTV4S `xmen` Android 6.0.1 builds `355` / `8.3.27.355` skip the declared Ethernet Activity whose implementation is missing |
| Haier | `com.haier.tv.menusetting/.RootActivity` on other Haier firmware | Standard / settings fallback | Launch permission is checked |
| Haier YunOS HRA982_ALI7G_A | `com.haier.tv.menusetting.ui/.SettingsService` with `com.haier.settings.intent.action.SettingsService` and integer `command=0` | Standard / settings fallback | Requires Android 9 and a system `com.yunos.tv.homeshell`. Uses a foreground service on API 26+. If the service fails, continue through settings candidates while excluding the HDMI player |
| Hisense | `com.hisense.systemsettings.MainActivity` | Same Activity, `android.settings.NETWORK_SETTINGS` | OEM page before generic AOSP |
| LeTV EUI | `com.stv.globalsetting/.activity.SettingActivity`; older `com.stv.t2.globalsetting/.GlobalSettingActivity` | `com.letv.setting.NETWORK` → `NetworkActivity`; older `com.letv.action.network` broadcast → T2 settings, then settings Activity | No guessed non-exported DisplayActivity |
| Skyworth Digital | `com.skyworthdigital.settings/.activity.MainActivity` | `EthernetSettingActivity` when wired | Wi-Fi fallback chain remains available |
| Baofeng | `com.baofengtv.settings/.MainActivity` | Same Activity contains network settings | Explicit component needed where no standard action resolves |
| Fire TV | Amazon `MainSettingsActivity`, category `LEANBACK_SETTINGS` | Standard / settings fallback | Reject CTSDummy stub handlers |
| CVTE/ASU | `com.android.settings/com.asu.settings.TvMainActivity` | Standard / settings fallback | Component existence checked |
| TCL | Both `com.tcl.settings.ui.MainActivity` and `com.tcl.settings.MainActivity` | AOSP NetworkActivity, standard Wi-Fi, `android.intent.action.WIFISETTING`, TCL settings | Network fallback deduplicates resolved components |
| PPTV | `com.pptv.setting.root.SettingsActivity` | `com.pptv.intent.action.WIFI_ACTIVITY` → `WifiWorkActivity` | Explicit OEM component |
| Huawei | `tvsetting://com.huawei.homevision.settings/main` | `tvsetting://com.huawei.homevision.settings/network` | Android package visibility includes URI scheme |
| Whaley | `com.helios.setting/com.helios.activity.StartActivity` | Same Activity because private network pages cannot be launched | Android package visibility includes package |

## Display / picture entries

| Firmware | Route |
|---|---|
| Changhong | EasySetting service, `StatusBar_to_videoset=true` |
| Xiaomi | `BACKLIGHT_POPUP` → `SettingsBroadcastReceiver` |
| TCL | `PictureActivity` first; `SHOW_WINDOW` service with `Type=Settings`, `flag=1` |
| Skyworth / Coocaa | `HalfScreenService`, `Key=android.settings.PICTURE_SETTINGS`; older `PictureSoundSetting` Activity |
| Hisense | `android.settings.IMAGE_SETTINGS` (resolved system handler) |
| LeTV | Exported EUI settings Activity containing Picture; older T2 settings fallback. Source reference says dedicated DisplayActivity is private on some sets, while AOSP brightness crashes on others. This is an OEM settings page, not a claim of direct display-tab navigation. |
| PPTV | `PICTUREAUDIO_ACTIVITY` → `PictureAudioSettingActivity` |
| Other firmware | Standard display action, configured fallbacks and vendor/main settings |
| OPPO M632 | Prefer the firmware picture entry from Display. |
| Android-based Hisense MSD6A648 | Check the middleware and exported system services. Use the firmware's 0–30 backlight. |
| JMGO / VIMGO | Use ten light-engine levels when the firmware exposes the native DLP manager and returns a valid level. |
| Xiaomi MiTV | Verify a one-step panel change and restoration before offering the native slider. |
| Skyworth Tianci | Check the SkyIPC service descriptor and the native backlight field. Hisense and Tianci connections can bind again after disconnection. |
| Konka 9652 / Coocaa 5S09_A3 | Probe HiMW on Konka `kkm7642` Android 9 or MStar on Coocaa Android 6. Preserve Tianci SkyIPC priority. Run reflection, writes and read-back on the display worker. If probing or write verification fails, use the native picture page. |

## Input picker and direct-player entries

| Firmware | Route / required parameters |
|---|---|
| Changhong | SourceMenuService, `CH_MENU_SOURCE`, `MenuSource=menuSource`, `keyCode=2001` |
| XGIMI | Settings service source page; Android 14+ `xhplayer.InputActivity`, action `com.xgimi.action.hdmiPlayer`, `sw=HDMIn` for matching framework input IDs |
| Hisense | `com.hisense.tv.start_inputs` → InputsUIService; foreground service on API 26+ |
| TCL | Try the SystemUI custom-source service when its feature exists, with `TvStatusBar_Type=Source` and `TvStatusBar_StartFrom=input`. Then try `com.tcl.insrc.SHOW_WINDOW` in `com.tcl.settings` and `com.tcl.tv` in that order. The latter covers 65C715 RT51 on Android 11. |
| Haier YunOS HRA982_ALI7G_A | Source key `KEYCODE_TV_INPUT` (178) / scan 186 can open the checked `.RootActivity` on release from the focused, unlocked desktop. The key goes to firmware on the source page, where the next press opens its list. `.RootActivity` is the last native picker candidate. DroidLogic HDMI selection passes integer `isNewSource=1` and `sourceid=<HW number>` with `NEW_TASK \| CLEAR_TASK`. |
| Coocaa | SOURCE_DIALOG, AIGC source Activity, `com.coocaa.action.SOURCE` → LaunchSourceReceiver |
| Dangbei | Huanglong INPUTSOURCE_CHOOSER; retain GenTV's DBBOX5C Etna X1/browser fix |
| LeTV | Older T2 `com.letv.action.source` broadcast; otherwise check system/exported source app, initialize and read back `DesktopManager` tags `[signal]`, then start `com.stv.signalsourcemanager/.MainActivity` with no action and `NEW_TASK | CLEAR_TASK` |
| Sharp / Foxconn | `FxcInputSourceActitvity` |
| Skyworth | `com.android.sky.SendHotKey` → checked system receiver, integer `specialKey=KEYCODE_TV_INPUT` |
| Baofeng | `baofengtv.action.SOURCE_SWITCH` → TVEventReceiver; then FUI `FRowActivity` |
| Older Coocaa | HomeService with `coocaa.intent.action.SOURCE_SERVICE`, `EXTRA_KEY_EVENT=ACTION_DOWN/KEYCODE_TV_INPUT` |
| Cultraview | SourceActivity first; `com.cultraview.common.signalsource` player fallback |
| MStar | InputSourceListViewActivity before the MStar INPUT_SOURCE action, named source activities and SOURCE_INFO. On API 17–20, the header checks the same eligible MStar candidates without launching them. |
| HiSilicon YunOS | `alliance://start_signal` |
| Konka TV348, Android 4.4 | `com.konka.tvsettings/.RootActivity`, action `com.konka.tvsettings.intent.action.RootActivity`; opens the native TV page as the last picker fallback |
| Philips/Tencent HiSilicon | When the framework has no visible source rows, check `/proc/hisi/msp/hdmirx` and the system source receiver, list HDMI 1–3 with connection state, and use the checked receiver to switch ports |
| Xiaomi DroidLogic / standard | When the Xiaomi player is available, use a valid firmware `hdmiN_order` (23–25) for the HDMI label and player. Existing configured mappings, hidden inputs, explicit DroidLogic player, and system passthrough continue to handle their respective fallbacks |
| Xiaomi TVs on API 17–20 | After the LeTV and Coocaa menus and any working configured panel, show HDMI 1–3, AV and analog TV when the system `com.xiaomi.mitv.tvplayer/.ExternalSourceActivity` is callable. Box and stick identifiers are excluded. HDMI uses a valid `hdmiN_order` (23–25) from firmware configuration or Android Settings, then defaults to 23–25. AV uses 2 and analog TV uses 1. Send integer `input` with `com.xiaomi.mitv.tvplayer.EXTSRC_PLAY` and `NEW_TASK \| CLEAR_TOP`. Offer digital TV only with a callable `.dtmb.DTMBActivity` for `com.xiaomi.mitv.tvplayer.DTMB_PLAY`. |
| OPPO M632 | Hide the absent MediaTek component and VGA inputs. With no configured Live TV app, route the tuner only when it has a unique eligible system package. |
| Android-based Hisense MSD6A648 | After GenTV regains focus, release an external source back to Android through the native SourceService. A newly selected input takes precedence. |
| Sony BRAVIA | Exclude high-priority setup or provisioning activities from stock Home detection. Leave the Sony TV player in front when it opens on CEC wake. |

## Checks and validation limits

- Native Activity, Service and BroadcastReceiver routes require an enabled system component, export permission and launch permission. Broadcasts are pinned to the checked receiver; no broad unverified broadcast is sent.
- LeTV framework initialization runs only after validating LeTV's input Activity. Missing vendor APIs or mismatched read-back are logged, then the checked Activity may still be attempted, matching upstream behavior.
- Network candidates are deduplicated by resolved component. A launch exception continues immediately. Returning within 800 ms continues once through the remaining candidates. Only the confirmed MiTV4S firmware has a 2.5 s window, triggered by a current PatchWall window event or timestamped foreground usage event accepted by Desktop Guard during the same network launch. An explicit Home press cancels that pending return. Settings queues belong to the launching Activity through weak context keys. When the guard lands on GenTV Home over the toolbox, Home can consume the same queue.
- GenTV's Activity-originated settings launches remain in the caller task, keeping the desktop behind translucent AOSP settings. App and input-player task flags remain separate.
- Unit tests cover null/invalid LeTV tags, repeated initialization, failed read-back and missing APIs; settings fallback tests cover timeout, clock reset and one-time consumption.
- `NativeRoutesIntegration` exercises real Android PackageManager resolution, absent LeTV components, export/system/permission gates, duplicate pages and a simulated first-launch failure. It does not emulate LeTV hardware or prove a physical port switches.
- Build the independent runner with `./launcher/gradlew -p launcher -PgentvNativeRoutesTest=true :app:assembleDebugAndroidTest`, then run `adb -s <emulator> shell am instrument -w com.gentv.tv.test/com.gentv.tv.NativeRoutesIntegration`. The default runner remains `DesktopIntegration`. Java compilation verifies both fixtures build. Running either runner requires a signed test build and an emulator.
- Real-device compatibility is still per model/firmware. No LeTV physical TV was available for this change. GenTV's previously recorded DBBOX5C tests do not certify LeTV or the newly added routes.
- The legacy Xiaomi mapping references the MiTV2-49 report in [Aerial TV #1094](https://github.com/pengchujin/aerial-tv/issues/1094) and the [Lite implementation](https://github.com/pengchujin/aerial-tv/blob/7fe396146816532534c5213b59a65dcf0f2b1b66/lite/src/main/java/app/orchard/tv/lite/SystemIntents.kt) (MIT, copyright 2026 pengchujin). MiTV2-40 on Android 4.4.4 still needs physical verification of its callable components, port count, input numbers and repeated HDMI switching.
- The Haier floating panel, two-press source key and repeated HDMI selection need verification on HRA982_ALI7G_A. Verify the TCL RT51 panel, Smartisan settings launch, MiTV4S wired fallback and both vendor backlight implementations on their reported firmware. Check brightness on the physical display as well as the returned value.
