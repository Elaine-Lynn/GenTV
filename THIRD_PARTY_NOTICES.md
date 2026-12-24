# GenTV third-party notices

GenTV is built on modified open-source projects. GenTV's own work is copyright (c) 2026 Elaine-Lynn and the GenTV contributors under the MIT License in [LICENSE](LICENSE). The projects below keep their original copyrights and licences; GenTV branding and application identifiers do not replace them, and none of these projects endorses GenTV.

## Origins

| Project | Licence and copyright | What GenTV uses | Baseline |
|---|---|---|---|
| [cleanyourtv](https://github.com/Gathin23/cleanyourtv) | MIT, copyright (c) 2026 Gathin — [LICENSE](LICENSE) | The native TV home screen in `launcher/` (focus, scrolling, module cards, theme provider); the per-model device lists in `phone/framework/data/devices/`; the `default`, `aurora`, `glass` and `scenes` themes in `phone/framework/data/themes/`, including their wallpaper and preview images | `57733360177173c880a023380a864114a03feb25`, with local changes |
| [TidyTV](https://github.com/jolan94/tidytv) | MIT, copyright (c) 2026 Winkle Studios and the tidytv contributors — [mobile-framework-MIT.txt](licenses/mobile-framework-MIT.txt), [phone/framework/LICENSE](phone/framework/LICENSE) | The phone framework in `phone/framework/` (ADB connection, list parsing, package protection, backup and restore) and parts of the phone app | `309515d209106715fa86aa3f07468bd59da3e3aa` (0.9.0) |
| [tv-detox](https://github.com/Ansub/tv-detox) | MIT, copyright (c) 2026 Ansub Khan — [legacy-integration-MIT.txt](licenses/legacy-integration-MIT.txt) | Install, undo and check patterns carried into the phone framework through TidyTV. Its home-screen application and artwork are not included. | — |

Signal-source configuration records in `phone/framework/data/source-profiles.json` and `phone/framework/data/input-profiles/` additionally include records from [cleanyourtv](https://github.com/Gathin23/cleanyourtv) v3.2.0 (`42fe7b09d61fb9175cb03b8c659cd63c9c1dd9a4`), MIT, copyright (c) 2026 Gathin. These are configuration references, not additional device-validation claims.

GenTV has since changed package namespaces, integration, UI, delivery, updates and the server. The current code is not an unchanged checkout of any of these projects.

## Libraries, fonts and icons

| Component | Licence | Notes |
|---|---|---|
| [Kadb](https://github.com/Flyfish233/Kadb) | Apache License 2.0 — [Apache-2.0.txt](licenses/Apache-2.0.txt) | ADB client used by the phone |
| [AndroidAutoSize 1.2.1](https://github.com/JessYanCoding/AndroidAutoSize/tree/v1.2.1) | Apache License 2.0, copyright 2018 JessYan — [Apache-2.0.txt](licenses/Apache-2.0.txt) | TV app screen adaptation, using a 1280×720 dp landscape design canvas |
| [ExoPlayer 2.19.1](https://github.com/google/ExoPlayer) | Apache License 2.0 — [Apache-2.0.txt](licenses/Apache-2.0.txt) | Local MP4 playback for the TV's dynamic wallpaper; legacy version retained for Android 4.2 compatibility |
| [ZXing Core 3.3.3](https://github.com/zxing/zxing) | Apache License 2.0 — [Apache-2.0.txt](licenses/Apache-2.0.txt) | QR code generation for LAN wallpaper transfer; 3.3.x retained for Android 4.2 compatibility |
| [OkHttp 3.12.13](https://github.com/square/okhttp), [Okio 1.15.0](https://github.com/square/okio) | Apache License 2.0 — [Apache-2.0.txt](licenses/Apache-2.0.txt) | HTTPS and DNS over HTTPS for the GenTV API on Android 4.2 and newer |
| AndroidX, Kotlin and the Gradle wrapper | Apache License 2.0 | Other build and test dependencies keep their own licences; all are declared in the Gradle build files with their real coordinates |
| [Outfit](https://github.com/Outfitio/Outfit-Fonts) | SIL Open Font License 1.1, copyright 2021 The Outfit Project Authors — [Outfit-OFL.txt](licenses/Outfit-OFL.txt) | TV typeface |
| [Roboto](https://github.com/googlefonts/roboto) | Apache License 2.0, copyright Google LLC — [Apache-2.0.txt](licenses/Apache-2.0.txt) | Bold glyph outlines of the "GenTV" wordmark in the TV banner (`tools/generate_tv_branding.py`); no font file is shipped |
| [Nunito](https://github.com/googlefonts/nunito) | SIL Open Font License 1.1, copyright 2014 The Nunito Project Authors — [Nunito-OFL.txt](licenses/Nunito-OFL.txt) | Phone typeface |
| [Simple Icons](https://simpleicons.org) | CC0 1.0 | App marks in `phone/framework/assets/icons.json`, used only to identify third-party apps |
| [ChinaGeoJson](https://github.com/zhChuXiao/ChinaGeoJson) | MIT, copyright (c) 2024 ChuXiao — [ChinaGeoJson-MIT.txt](licenses/ChinaGeoJson-MIT.txt) | Previously used mainland region data for the removed built-in TV weather feature; attribution retained for historical distributions, snapshot `4ff8c091ff9347345d523c88729844d89c9286e5` |

## Third-party names

The TV analytics integration uses [Umeng U-App](https://devs.umeng.com/sdk) (`com.umeng.umsdk:common` and `com.umeng.umsdk:asms`). It runs in official release builds, which carry an Umeng AppKey; builds without one never start it. See [Privacy](PRIVACY.md) and [友盟隐私政策](https://www.umeng.com/page/policy).

Television manufacturers, system services, streaming apps and their package identifiers appear where GenTV must recognise, protect or display them. These names and trademarks belong to their owners. The device lists are inherited community records, not GenTV compatibility certification.

Online wallpapers served by the GenTV wallpaper service are not part of this repository.

Aerial video catalogue URLs and labels are derived from aerial-tv (https://github.com/pengchujin/aerial-tv), copyright (c) 2026 pengchujin, MIT licence (licenses/aerial-tv-MIT.txt). Videos are streamed from Apple, are not bundled, and remain the property of their respective rights holders.

## Additional TV care device references

The local supplemental device records in `skills/gentv-tv-care/references/device-supplements.json` retain their source commit and are covered by `licenses/tv-care-device-references-LICENSE.txt`. They supplement the existing GenTV records; they are reference data, not executable cleanup scripts or a guarantee for every firmware.

## Frozen TV Care maintenance bundles

Frozen maintenance bundles include a Python runtime and adb-shell dependencies. Python licence text is retained in `licenses/python-runtime-LICENSE.txt`; the exact interpreter licence and installed dependency licence files are copied under `licenses/frozen-python/` in the bundle. PyInstaller licence files, including its distribution exception, are retained there. Java runtime legal files remain under `runtime/legal/`. This concerns maintenance distribution, not Android APKs.

Desktop guard recovery design references Aerial (https://github.com/pengchujin/aerial-tv), commit 979e574a1edead96743b190984bd094911ee05b2, copyright (c) 2026 pengchujin, MIT licence (licenses/aerial-tv-MIT.txt). The Java implementation integrates the existing GenTV Home key helper.

Vendor settings, network, display and input-picker routes in `DeviceNativeRoutes.java`, LeTV desktop-tag preparation in `LetvDesktopTags.java`, and immediate-return handling in `SettingsFallback.java` / `SystemSettings.java` reference Aerial TV (https://github.com/pengchujin/aerial-tv), commit d38f1f5924c978943f5fd39dc6eb9db534dd3493 (`SystemState.kt`, `SettingsLaunch.kt` and Lite `SystemIntents.kt`), copyright (c) 2026 pengchujin, MIT licence (licenses/aerial-tv-MIT.txt). Route coverage and validation limits are recorded in `docs/native-routes-audit.md`.

The Philips/Tencent HiSilicon HDMI implementation in `PhilipsHdmiSources.java`, the Xiaomi HDMI numbering in `InputSources.java`, and the XGIMI and Konka fallbacks in `DeviceNativeRoutes.java` reference Aerial TV v2.28, copyright (c) 2026 pengchujin, MIT licence (licenses/aerial-tv-MIT.txt).

The Xiaomi API 17–20 port mapping and DTMB entry in `LegacyXiaomiInputs.java` reference Aerial TV Lite, commit `7fe396146816532534c5213b59a65dcf0f2b1b66` (`SystemIntents.kt`, [MiTV2-49 report #1094](https://github.com/pengchujin/aerial-tv/issues/1094)), copyright (c) 2026 pengchujin, MIT licence ([aerial-tv-MIT.txt](licenses/aerial-tv-MIT.txt)).

The firmware that restarts while a controller or mouse is connected (`GamepadPassthrough.java`) and the broadcast for apps on adopted USB storage (`MainActivity.java`) reference Aerial TV v2.35 (`HomeGuardService.kt`, `GamepadDevices.kt`, `MainActivity.kt`), copyright (c) 2026 pengchujin, MIT licence ([aerial-tv-MIT.txt](licenses/aerial-tv-MIT.txt)).

The OPPO M632 input and picture routes, Hisense HDMI release and backlight, Sony Home guard exceptions, Xiaomi backlight probe, JMGO/VIMGO light-engine control, and Tianci backlight reference Aerial TV commits 24186ef, cb245c0, 0501ce0, fa0c270, 9a3bd7c and d1067cf, copyright (c) 2026 pengchujin and contributors, MIT licence (licenses/aerial-tv-MIT.txt).

The Smartisan settings priority, TCL RT51 source panel, Haier YunOS settings and input routes, MiTV4S network recovery, and HiMW/MStar backlight adapters reference Aerial TV commits `c975ffe`, `ec04b04`, `6cd4985`, `b01785f` and `3e993ca`. Copyright (c) 2026 pengchujin and contributors, MIT licence ([aerial-tv-MIT.txt](licenses/aerial-tv-MIT.txt)).
