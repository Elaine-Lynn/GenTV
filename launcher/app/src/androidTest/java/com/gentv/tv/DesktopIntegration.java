package com.gentv.tv;

import android.app.Instrumentation;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import android.widget.ScrollView;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Runs against Android storage and PackageManager, without changing Home or system settings. */
public final class DesktopIntegration extends Instrumentation {
    private int checks;
    private static AppAdapter.LoadedApps fixtureApps(List<android.content.pm.ResolveInfo> fixture) {
        List<AppAdapter.LoadedApp> apps = new ArrayList<>();
        java.util.Set<String> packages = new java.util.HashSet<>();
        for (android.content.pm.ResolveInfo info : fixture) {
            packages.add(info.activityInfo.packageName);
            apps.add(new AppAdapter.LoadedApp(info, info.activityInfo.nonLocalizedLabel.toString(), null, null));
        }
        return new AppAdapter.LoadedApps(apps, packages, false);
    }
    private boolean cloudUiOnly;
    private boolean homeContentOnly;
    private boolean homeContentReloadOnly;
    private boolean homeLayoutOnly;
    private boolean resetCloudPolicy;
    private boolean recoveryFixture;
    private boolean wallpaperFallbackOnly;
    private boolean aerialSourceOnly;
    private boolean screensaverInfoOnly;
    private boolean inputSourcesOnly;
    private boolean cloudFocusOnly;
    private boolean hdmiPreview;
    private void check(boolean value, String message) { if (!value) throw new AssertionError(message); checks++; }
    private List<String> originalOrder(JSONArray order) { List<String> result=new ArrayList<>();for(int i=0;i<order.length();i++)result.add(order.optString(i));return result; }
    private android.graphics.Bitmap renderNetwork(boolean ethernet,boolean online,boolean validated,int level) {
        android.graphics.Bitmap bitmap=android.graphics.Bitmap.createBitmap(56,56,android.graphics.Bitmap.Config.ARGB_8888);
        NetworkStatusDrawable glyph=new NetworkStatusDrawable(2,ethernet,online,validated,level);
        glyph.setBounds(0,0,56,56);glyph.draw(new android.graphics.Canvas(bitmap));return bitmap;
    }
    @Override public void onCreate(Bundle args) { super.onCreate(args); homeContentOnly=args!=null && "true".equals(args.getString("home_content_only")); homeLayoutOnly=args!=null && "true".equals(args.getString("home_layout_only")); homeContentReloadOnly=args!=null && "true".equals(args.getString("home_content_reload_only")); hdmiPreview=args!=null && "true".equals(args.getString("hdmi_preview")); cloudFocusOnly=args!=null && "true".equals(args.getString("cloud_focus_only")); inputSourcesOnly=args!=null && "true".equals(args.getString("input_sources_only")); cloudUiOnly=args!=null && "true".equals(args.getString("cloud_ui_only")); resetCloudPolicy=args!=null && "true".equals(args.getString("reset_cloud_policy")); recoveryFixture=args!=null && "true".equals(args.getString("recovery_fixture")); wallpaperFallbackOnly=args!=null && "true".equals(args.getString("wallpaper_fallback_only")); aerialSourceOnly=args!=null && "true".equals(args.getString("aerial_source_only")); screensaverInfoOnly=args!=null && "true".equals(args.getString("screensaver_info_only")); start(); }
    private android.view.View findCloudText(android.view.View view,CharSequence text) {
        if(view instanceof android.widget.TextView && text.equals(((android.widget.TextView)view).getText()))return view;
        if(view instanceof android.view.ViewGroup) {android.view.ViewGroup group=(android.view.ViewGroup)view;for(int i=0;i<group.getChildCount();i++){android.view.View found=findCloudText(group.getChildAt(i),text);if(found!=null)return found;}}
        return null;
    }
    private void runCloudUi(Runnable action) {
        Throwable[] failure=new Throwable[1];
        runOnMainSync(()->{try{action.run();}catch(Throwable error){failure[0]=error;}});
        if(failure[0]!=null)throw new AssertionError(failure[0]);
    }

    private void checkRemovedAppsPopup() throws Exception {
        android.content.Context context = getTargetContext();
        if (!Config.load(context).appLibrary) return;
        LauncherSettingsActivity settings = (LauncherSettingsActivity) startActivitySync(
                new android.content.Intent(context, LauncherSettingsActivity.class)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
        try {
            java.lang.reflect.Field libraryField = LauncherSettingsActivity.class.getDeclaredField("removedAppsLibrary");
            libraryField.setAccessible(true);
            View entry = settings.findViewById(R.id.moreAppsChoice);
            runCloudUi(() -> {
                check(entry.requestFocus() && entry.performClick(), "open the removed apps entry");
                check(!settings.isFinishing(), "opening the library keeps Launcher settings alive");
            });
            AppLibraryDialog library = (AppLibraryDialog) libraryField.get(settings);
            check(library != null, "Launcher settings owns the app library");
            boolean[] showing = {false};
            long deadline = android.os.SystemClock.uptimeMillis() + 5000;
            while (!showing[0] && android.os.SystemClock.uptimeMillis() < deadline) {
                runCloudUi(() -> showing[0] = library.popup.isShowing());
                if (!showing[0]) android.os.SystemClock.sleep(25);
            }
            check(showing[0], "the app library opens above settings");
            sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
            deadline = android.os.SystemClock.uptimeMillis() + 5000;
            boolean[] returned = {false};
            while (!returned[0] && android.os.SystemClock.uptimeMillis() < deadline) {
                runCloudUi(() -> returned[0] = settings.hasWindowFocus() && entry.isFocused());
                if (!returned[0]) android.os.SystemClock.sleep(25);
            }
            runCloudUi(() -> check(returned[0] && !settings.isFinishing() && !library.popup.isShowing(),
                    "Back closes the library and returns focus to the same settings row"));
        } finally {
            runCloudUi(settings::finish);
        }
    }
    @SuppressWarnings("deprecation")
    private void checkPendingInstallRecovery() throws Exception {
        android.content.Context ctx=getTargetContext();
        java.io.File fixture=new java.io.File(ctx.getExternalFilesDir(null),"verified-update-fixture.apk");
        check(fixture.isFile(),"recovery fixture present");
        android.content.SharedPreferences prefs=TvCloud.prefs(ctx);
        String oldHash=prefs.getString("pendingHash",null); long oldVersion=prefs.getLong("pendingVersion",0);
        java.io.File ready=new java.io.File(ctx.getCacheDir(),"updates/gentv.apk");
        java.io.File saved=new java.io.File(ready.getPath()+".recovery-test-backup");
        ready.getParentFile().mkdirs();
        boolean hadFile=ready.exists();
        if(hadFile && !ready.renameTo(saved)) throw new java.io.IOException("Cannot preserve cached update");
        android.app.Activity recreated=null;
        try {
            java.nio.file.Files.copy(fixture.toPath(),ready.toPath());
            String hash=UpdatePackage.hex(java.security.MessageDigest.getInstance("SHA-256").digest(java.nio.file.Files.readAllBytes(ready.toPath())));
            long version=ctx.getPackageManager().getPackageArchiveInfo(ready.getPath(),0).versionCode;
            check(prefs.edit().putString("pendingHash",hash).putLong("pendingVersion",version).commit(),"pending state persisted");
            check(UpdatePackage.verified(ctx).equals(ready),"cached signed APK accepted after reload");
            recreated=startActivitySync(new android.content.Intent(ctx,CloudSettingsActivity.class).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
            android.app.Activity screen=recreated;
            runCloudUi(()->check(findCloudText(screen.findViewById(android.R.id.content),ctx.getString(R.string.update_install_now))!=null,"new activity restores Install action"));
            runCloudUi(()->screen.finish());recreated=null;
            try(java.io.RandomAccessFile corrupt=new java.io.RandomAccessFile(ready,"rw")){corrupt.writeByte(0);}
            try {UpdatePackage.verified(ctx);throw new AssertionError("Corrupted cached APK accepted");}catch(java.io.IOException expected){checks++;}
        } finally {
            if(recreated!=null){android.app.Activity screen=recreated;runCloudUi(()->screen.finish());}
            ready.delete();if(hadFile && !saved.renameTo(ready)) throw new java.io.IOException("Cannot restore cached update");
            android.content.SharedPreferences.Editor edit=prefs.edit().putLong("pendingVersion",oldVersion);
            if(oldHash==null)edit.remove("pendingHash");else edit.putString("pendingHash",oldHash);edit.commit();
        }
    }
    private void checkCloudUi() {
        Bundle result=new Bundle(); int status=0;
        android.content.SharedPreferences prefs=getTargetContext().getSharedPreferences("gentv-cloud",android.content.Context.MODE_PRIVATE);
        long original=resetCloudPolicy?0:prefs.getLong("requiredVersion",0);
        long originalUntil=prefs.getLong("requiredUntil",0);
        android.app.Activity[] opened=new android.app.Activity[1];
        try {
            if(!(android.os.Build.HARDWARE.contains("ranchu") || android.os.Build.HARDWARE.contains("goldfish"))) throw new IllegalStateException("Emulator only");
            if(recoveryFixture) checkPendingInstallRecovery();
            android.content.Context ctx=getTargetContext();
            JSONObject metadata=new JSONObject().put("versionCode",BuildConfig.VERSION_CODE+1).put("versionName","test")
                    .put("packageName",ctx.getPackageName()).put("url",TvCloud.BASE+"releases/test.apk")
                    .put("sha256",new String(new char[64]).replace('\0','a')).put("signingCertificateSha256",UpdatePackage.certificate(ctx));
            TvCloud.validate(metadata,ctx);check(true,"valid signed metadata");
            metadata.put("packageName","wrong.package");
            try {TvCloud.validate(metadata,ctx);throw new AssertionError("Wrong package accepted");}catch(java.io.IOException expected){checks++;}
            metadata.put("packageName",ctx.getPackageName()).put("url",TvCloud.BASE+"../unsafe.apk");
            try {TvCloud.validate(metadata,ctx);throw new AssertionError("Unsafe URL accepted");}catch(java.io.IOException expected){checks++;}
            metadata.put("url",TvCloud.BASE+"releases/test.apk").put("signingCertificateSha256","invalid");
            try {TvCloud.validate(metadata,ctx);throw new AssertionError("Wrong signer accepted");}catch(java.io.IOException expected){checks++;}
            prefs.edit().putLong("requiredVersion",BuildConfig.VERSION_CODE+1).putLong("requiredUntil",1).commit();
            check(!TvCloud.required(ctx),"expired mandatory policy releases offline TV");
            try {TvCloud.remember(ctx,metadata);throw new AssertionError("Malformed policy stored");}catch(java.io.IOException expected){checks++;}
            check(prefs.getLong("requiredUntil",0)==1,"bad metadata cannot extend mandatory lease");
            prefs.edit().putLong("requiredVersion",BuildConfig.VERSION_CODE+1L).putLong("requiredUntil",System.currentTimeMillis()+60000).commit();
            opened[0]=startActivitySync(new android.content.Intent(getTargetContext(),CloudSettingsActivity.class)
                    .putExtra(CloudSettingsActivity.EXTRA_FOCUS_TEST, true)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
            runCloudUi(()->{
                try {
                    android.view.View later=findCloudText(opened[0].findViewById(android.R.id.content),"Later");
                    check(later.getVisibility()==android.view.View.GONE,"mandatory Later hidden");
                    opened[0].onBackPressed();check(!opened[0].isFinishing(),"mandatory Back blocked");
                    ((android.view.ViewGroup)opened[0].findViewById(android.R.id.content)).getChildAt(0).performClick();
                    check(!opened[0].isFinishing(),"mandatory outside click blocked");
                } catch(Exception e) {throw new AssertionError(e);}
            });
            waitForIdleSync();
            android.graphics.Bitmap shot=getUiAutomation().takeScreenshot();
            java.io.File file=new java.io.File(getTargetContext().getExternalFilesDir(null),"mandatory-update-test.png");
            try(java.io.FileOutputStream out=new java.io.FileOutputStream(file)) {shot.compress(android.graphics.Bitmap.CompressFormat.PNG,100,out);}
            prefs.edit().putLong("requiredVersion",0).commit();
            runCloudUi(()->opened[0].finish());opened[0]=null;
            opened[0]=startActivitySync(new android.content.Intent(getTargetContext(),CloudSettingsActivity.class)
                    .putExtra(CloudSettingsActivity.EXTRA_FOCUS_TEST, true)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
            runCloudUi(()->{
                try {
                    check(findCloudText(opened[0].findViewById(android.R.id.content),"Later").getVisibility()==android.view.View.VISIBLE,"optional Later visible");
                    findCloudText(opened[0].findViewById(android.R.id.content),"Later").performClick();check(opened[0].isFinishing(),"optional Later closes");
                }catch(Exception e){throw new AssertionError(e);}
            });
            status=-1;result.putString("result","PASS "+checks+" mandatory/optional UI checks");
        }catch(Throwable e){result.putString("error",e.toString());}
        finally {prefs.edit().putLong("requiredVersion",original).putLong("requiredUntil",originalUntil).commit();if(opened[0]!=null)runCloudUi(()->opened[0].finish());}
        finish(status,result);
    }

    private void checkWallpaperFallback() {
        Bundle result=new Bundle();int status=0;
        try {
            if(!(android.os.Build.HARDWARE.contains("ranchu") || android.os.Build.HARDWARE.contains("goldfish"))) throw new IllegalStateException("Emulator only");
            runCloudUi(()->{
                android.content.Context context=getTargetContext();
                android.content.SharedPreferences preferences=context.getSharedPreferences(Config.SETTINGS_NAME,0);
                boolean hadMinutes=preferences.contains(ScreensaverIdle.MINUTES_KEY);
                int saved=preferences.getInt(ScreensaverIdle.MINUTES_KEY,2);
                try {
                    preferences.edit().remove(ScreensaverIdle.MINUTES_KEY).commit();
                    check(preferences.getInt(ScreensaverIdle.MINUTES_KEY,ScreensaverIdle.DEFAULT_MINUTES)==2,"two minute screensaver default");
                    for(int minutes:new int[]{2,10,60,0}) {
                        preferences.edit().putInt(ScreensaverIdle.MINUTES_KEY,minutes).commit();
                        check(ScreensaverIdle.minutes(preferences.getInt(ScreensaverIdle.MINUTES_KEY,2))==minutes,"screensaver choice persists");
                    }
                } finally {
                    if(!hadMinutes) preferences.edit().remove(ScreensaverIdle.MINUTES_KEY).commit();
                    else preferences.edit().putInt(ScreensaverIdle.MINUTES_KEY,saved).commit();
                }
                java.util.Map<String,?> originalSettings=preferences.getAll();
                String[] keys={"columns",Config.ROWS_BELOW_DOCK_KEY,Config.DOCK_OPACITY_KEY};
                try {
                    android.content.SharedPreferences.Editor editor=preferences.edit();
                    for(String key:keys)editor.remove(key);editor.commit();
                    check(context.getResources().getInteger(R.integer.columns)==5,"packaged default: five columns");
                    check(context.getResources().getInteger(R.integer.rows_below_dock)==0,"packaged default: zero rows below dock");
                    check(context.getResources().getInteger(R.integer.dock_opacity)==30,"packaged default: thirty percent dock opacity");
                    Config defaults=Config.load(context);
                    if(!defaults.overlayApplied) {
                        check(defaults.columns==5 && defaults.rowsBelowDock==0 && defaults.dockOpacity==30,"fresh settings resolve to 5, 0, 30 percent");
                    }
                } finally {
                    android.content.SharedPreferences.Editor editor=preferences.edit();
                    for(String key:keys) {
                        if(originalSettings.containsKey(key))editor.putInt(key,((Number)originalSettings.get(key)).intValue());
                        else editor.remove(key);
                    }
                    editor.commit();
                }
                android.widget.FrameLayout root=new android.widget.FrameLayout(context);
                android.view.View ambient=new android.view.View(context);ambient.setId(R.id.ambient);root.addView(ambient);
                boolean[] local={false};
                RemoteWallpaper player=new RemoteWallpaper(context,root,Config.load(context),"",120000,false,()->local[0]);
                try {
                    android.widget.ImageView image=(android.widget.ImageView)root.getChildAt(root.getChildCount()-1);
                    check(image.getDrawable() instanceof android.graphics.drawable.BitmapDrawable,"bundled abstract wallpaper on first frame without API");
                    android.graphics.Bitmap bitmap=((android.graphics.drawable.BitmapDrawable)image.getDrawable()).getBitmap();
                    check(bitmap.getWidth()>0 && bitmap.getHeight()>0,"bundled image decodes");
                    android.graphics.BitmapFactory.Options source=new android.graphics.BitmapFactory.Options();source.inJustDecodeBounds=true;
                    android.graphics.BitmapFactory.decodeResource(context.getResources(),R.raw.wallpaper_default,source);
                    check(source.outWidth>=1600 && source.outHeight>=900,"bundled source retains high-resolution artwork");
                    player.start();check(image.getDrawable()!=null,"disabled or offline API retains fallback");
                    player.releaseForMemoryPressure();check(image.getDrawable()==null,"hidden wallpaper releases texture");
                    player.start();check(image.getDrawable()!=null,"resume restores fallback without network");
                    local[0]=true;player.localWallpaperReady();check(image.getDrawable()==null,"local theme wallpaper takes precedence over fallback");
                    android.view.View panel=new android.view.View(context);panel.setId(R.id.racePanel);root.addView(panel);
                    AerialPlayer aerial=new AerialPlayer(context,root,image);
                    try {
                        android.view.View video=root.getChildAt(0);
                        check(video instanceof android.view.TextureView && root.indexOfChild(video)<root.indexOfChild(image),
                                "screensaver video surface sits behind loading image");
                        aerial.start();aerial.stop();
                        check(image.getVisibility()==android.view.View.VISIBLE,"paused screensaver reveals fallback");
                    } finally {aerial.close();}
                } finally {player.close();}
            });
            result.putString("result","PASS "+checks+" offline wallpaper checks");status=-1;
        }catch(Throwable error){result.putString("error",error.toString());}
        finish(status,result);
    }
    private ScreensaverInfo findScreensaverInfo(android.view.View view) {
        if(view instanceof ScreensaverInfo)return (ScreensaverInfo)view;
        if(view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group=(android.view.ViewGroup)view;
            for(int i=0;i<group.getChildCount();i++) {
                ScreensaverInfo found=findScreensaverInfo(group.getChildAt(i));if(found!=null)return found;
            }
        }
        return null;
    }
    private void saveScreensaverShot(String name) throws Exception {
        android.graphics.Bitmap shot=getUiAutomation().takeScreenshot();
        java.io.File file=new java.io.File(getTargetContext().getExternalFilesDir(null),name);
        try(java.io.FileOutputStream out=new java.io.FileOutputStream(file)) {
            shot.compress(android.graphics.Bitmap.CompressFormat.PNG,100,out);
        }
        shot.recycle();
    }
    private void checkScreensaverInfo() {
        Bundle result=new Bundle();android.app.Activity opened=null;
        try {
            if(!(android.os.Build.HARDWARE.contains("ranchu") || android.os.Build.HARDWARE.contains("goldfish")))throw new IllegalStateException("Emulator only");
            for(int entry=0;entry<2;entry++) {
                opened=startActivitySync(new android.content.Intent(getTargetContext(),AerialScreensaverActivity.class)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
                android.app.Activity activity=opened;
                ScreensaverInfo[] info={null};
                runCloudUi(()->info[0]=findScreensaverInfo(activity.findViewById(android.R.id.content)));
                check(info[0]!=null,"screensaver has info overlay");
                long end=android.os.SystemClock.uptimeMillis()+30000;
                boolean[] visible={false};
                while(android.os.SystemClock.uptimeMillis()<end) {
                    runCloudUi(()->visible[0]=info[0].getVisibility()==android.view.View.VISIBLE);
                    if(visible[0])break;
                    android.os.SystemClock.sleep(100);
                }
                check(visible[0],"info appears after video first frame on every entry");
                android.os.SystemClock.sleep(1200);
                runCloudUi(()->{
                    check(info[0].getContentDescription()!=null && info[0].getContentDescription().toString().matches("(?s).+\\n.+"),"time and localized place caption are populated");
                    check(info[0].getAlpha()>.99f,"info fades in fully");
                });
                if(entry==0) {
                    saveScreensaverShot("screensaver-info-visible.png");
                    android.os.SystemClock.sleep(3000);
                    runCloudUi(()->check(info[0].getVisibility()==android.view.View.VISIBLE,"info remains visible before eight seconds"));
                    android.os.SystemClock.sleep(5000);
                    runCloudUi(()->{
                        check(info[0].getVisibility()==android.view.View.INVISIBLE,"info is hidden after eight seconds and fade");
                        info[0].onFrame(new AerialCaptions("Next film",java.util.Collections.emptyList()),0);
                        check(info[0].getVisibility()==android.view.View.INVISIBLE,"next film does not reopen info in same entry");
                    });
                    saveScreensaverShot("screensaver-info-hidden.png");
                }
                runCloudUi(activity::finish);opened=null;
                android.os.SystemClock.sleep(1100);
            }
            result.putString("result","PASS "+checks+" screensaver info checks");finish(-1,result);
        } catch(Throwable error) {result.putString("error",error.toString());finish(0,result);}
        finally {if(opened!=null){android.app.Activity activity=opened;runCloudUi(activity::finish);}}
    }
    /** Real Android lifecycle test: a hidden optional header must still open a vendor input panel. */
    private void checkInputSources() {
        Bundle result = new Bundle();
        android.app.Activity opened = null;
        android.app.Activity panel = null;
        ActivityMonitor monitor = null;
        try {
            MainActivity home = (MainActivity)startActivitySync(new android.content.Intent(getTargetContext(), MainActivity.class)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
            opened = home;
            java.lang.reflect.Field panelField = MainActivity.class.getDeclaredField("sourcePanelService");
            java.lang.reflect.Field liveField = MainActivity.class.getDeclaredField("liveTvPkg");
            java.lang.reflect.Field showField = MainActivity.class.getDeclaredField("showInputsPill");
            panelField.setAccessible(true); liveField.setAccessible(true); showField.setAccessible(true);
            java.lang.reflect.Method update = MainActivity.class.getDeclaredMethod("updateInputsButton");
            java.lang.reflect.Method request = MainActivity.class.getDeclaredMethod("openInputsIfAsked", android.content.Intent.class);
            update.setAccessible(true); request.setAccessible(true);
            runCloudUi(() -> {
                try {
                panelField.set(home, new android.content.ComponentName(getTargetContext(), QuickSettingsActivity.class).flattenToString());
                liveField.set(home, "");
                showField.setBoolean(home, true);
                update.invoke(home);
                check(home.findViewById(R.id.btnInputs).getVisibility() == android.view.View.GONE,
                        "vendor panel alone does not claim an HDMI connection");
                java.lang.reflect.Method indicator = MainActivity.class.getDeclaredMethod("updateInputIndicator", boolean.class, boolean.class);
                indicator.setAccessible(true);
                indicator.invoke(home, true, true);
                check(home.findViewById(R.id.btnInputs).getVisibility() == android.view.View.VISIBLE,
                        "connected HDMI fixture shows header reminder");
                check(home.getString(R.string.hdmi_connected).contentEquals(home.findViewById(R.id.btnInputs).getContentDescription()),
                        "reminder announces HDMI connection");
                indicator.invoke(home, true, false);
                check(home.findViewById(R.id.btnInputs).getVisibility() == android.view.View.GONE,
                        "HDMI disconnect fixture hides reminder without removing Inputs support");
                showField.setBoolean(home, false);
                update.invoke(home);
                check(home.findViewById(R.id.btnInputs).getVisibility() == android.view.View.GONE, "optional header is hidden");
                } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
            });
            monitor = addMonitor(QuickSettingsActivity.class.getName(), null, false);
            runCloudUi(() -> {
                try {
                    check(Boolean.TRUE.equals(request.invoke(home, new android.content.Intent(MainActivity.ACTION_VIEW_INPUTS))),
                            "settings request handled");
                } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
            });
            panel = waitForMonitorWithTimeout(monitor, 5000);
            check(panel instanceof QuickSettingsActivity, "hidden header still opens the configured source activity");
            if (hdmiPreview) {
                android.app.Activity fixturePanel = panel;
                runCloudUi(fixturePanel::finish); panel = null;
                getTargetContext().startActivity(new android.content.Intent(getTargetContext(), MainActivity.class)
                        .setAction(android.content.Intent.ACTION_MAIN)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK | android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP));
                waitForIdleSync(); android.os.SystemClock.sleep(350);
                runCloudUi(() -> {
                    try {
                        showField.setBoolean(home, true);
                        java.lang.reflect.Method indicator = MainActivity.class.getDeclaredMethod("updateInputIndicator", boolean.class, boolean.class);
                        indicator.setAccessible(true); indicator.invoke(home, true, true);
                    } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
                });
                waitForIdleSync();
                android.os.SystemClock.sleep(250);
                android.graphics.Bitmap preview = getUiAutomation().takeScreenshot();
                java.io.File file = new java.io.File(getTargetContext().getExternalFilesDir(null), "hdmi-connected-fixture.png");
                try (java.io.FileOutputStream out = new java.io.FileOutputStream(file)) {
                    preview.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out);
                }
            }
            result.putString("result", "PASS input sources: " + checks + " checks; vendor panel fixture, not HDMI picture verification");
            finish(-1, result);
        } catch (Throwable error) {
            result.putString("error", error.toString()); finish(0, result);
        } finally {
            if (monitor != null) removeMonitor(monitor);
            if (panel != null) { android.app.Activity screen = panel; runCloudUi(screen::finish); }
            if (opened != null) { android.app.Activity screen = opened; runCloudUi(screen::finish); }
        }
    }

    private void checkCloudFocus() {
        Bundle result = new Bundle();
        android.app.Activity opened = null;
        try {
            setInTouchMode(true);
            CloudSettingsActivity screen = (CloudSettingsActivity)startActivitySync(
                    new android.content.Intent(getTargetContext(), CloudSettingsActivity.class)
                            .putExtra(CloudSettingsActivity.EXTRA_FOCUS_TEST, true)
                            .putExtra("check", true)
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
            opened = screen;
            java.lang.reflect.Field mainField = CloudSettingsActivity.class.getDeclaredField("primary");
            java.lang.reflect.Field laterField = CloudSettingsActivity.class.getDeclaredField("later");
            mainField.setAccessible(true); laterField.setAccessible(true);
            android.view.View primary = (android.view.View)mainField.get(screen);
            android.view.View later = (android.view.View)laterField.get(screen);
            java.lang.reflect.Method working = CloudSettingsActivity.class.getDeclaredMethod("working", String.class, String.class);
            java.lang.reflect.Method offer = CloudSettingsActivity.class.getDeclaredMethod("offer", int.class, Runnable.class);
            java.lang.reflect.Method mandatory = CloudSettingsActivity.class.getDeclaredMethod("mandatory", boolean.class);
            working.setAccessible(true); offer.setAccessible(true); mandatory.setAccessible(true);
            waitForIdleSync();
            runCloudUi(() -> {
                try {
                    String title = screen.getString(R.string.update_checking_title);
                    String detail = screen.getString(R.string.update_checking_detail);
                    Runnable noop = () -> {};
                    mandatory.invoke(screen, false);
                    offer.invoke(screen, R.string.cloud_upgrade_now, noop);
                    check(primary.hasFocus(), "offered update action takes focus in touch mode");
                    working.invoke(screen, title, detail);
                    check(primary.getVisibility() == android.view.View.GONE && later.hasFocus(),
                            "optional checking moves focus to Later");
                    offer.invoke(screen, R.string.cloud_upgrade_now, noop);
                    check(primary.getVisibility() == android.view.View.VISIBLE && primary.hasFocus(),
                            "ready update restores primary focus");
                    later.requestFocus(); screen.onWindowFocusChanged(true);
                    check(later.hasFocus(), "window focus does not steal the owner's Later selection");
                    primary.requestFocus(); mandatory.invoke(screen, true);
                    working.invoke(screen, title, detail);
                    offer.invoke(screen, R.string.cloud_upgrade_now, noop);
                    check(primary.hasFocus() && later.getVisibility() == android.view.View.GONE,
                            "mandatory update restores its only button");
                    check(findCloudText(screen.findViewById(android.R.id.content), getTargetContext().getString(R.string.cloud_stats_off)) == null,
                            "statistics control absent");
                } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
            });
            checkCloudReleaseNotes(screen, primary, later, working);
            result.putString("result", "PASS " + checks + " update focus checks"); finish(-1, result);
        } catch (Throwable error) {
            result.putString("error", error.toString()); finish(0, result);
        } finally {
            if (opened != null) { android.app.Activity screen = opened; runCloudUi(screen::finish); }
        }
    }

    private void checkCloudReleaseNotes(CloudSettingsActivity screen, View primary, View later,
                                        java.lang.reflect.Method working) throws Exception {
        java.lang.reflect.Method available = CloudSettingsActivity.class.getDeclaredMethod("showAvailable",
                long.class, String.class, int.class, String.class, Runnable.class);
        available.setAccessible(true);
        java.lang.reflect.Field scrollField = CloudSettingsActivity.class.getDeclaredField("releaseNotesScroll");
        java.lang.reflect.Field skipField = CloudSettingsActivity.class.getDeclaredField("skip");
        scrollField.setAccessible(true);
        skipField.setAccessible(true);
        ScrollView notesScroll = (ScrollView) scrollField.get(screen);
        TextView body = (TextView) notesScroll.getChildAt(0);
        View skip = (View) skipField.get(screen);
        java.lang.reflect.Field hintField = CloudSettingsActivity.class.getDeclaredField("releaseNotesHint");
        java.lang.reflect.Field topFadeField = CloudSettingsActivity.class.getDeclaredField("notesTopFade");
        java.lang.reflect.Field bottomFadeField = CloudSettingsActivity.class.getDeclaredField("notesBottomFade");
        hintField.setAccessible(true);
        topFadeField.setAccessible(true);
        bottomFadeField.setAccessible(true);
        TextView hint = (TextView) hintField.get(screen);
        View topFade = (View) topFadeField.get(screen);
        View bottomFade = (View) bottomFadeField.get(screen);
        java.lang.reflect.Field panelField = CloudSettingsActivity.class.getDeclaredField("releaseNotesPanel");
        java.lang.reflect.Field dividerField = CloudSettingsActivity.class.getDeclaredField("columnDivider");
        panelField.setAccessible(true);
        dividerField.setAccessible(true);
        View notesPanel = (View) panelField.get(screen);
        View divider = (View) dividerField.get(screen);
        android.view.ViewGroup sheet = (android.view.ViewGroup) notesPanel.getParent();
        View decision = sheet.getChildAt(0);

        setInTouchMode(false);
        int[] compactWidth = {0};
        showCloudOffer(screen, available, UpdatePolicy.STANDARD, "");
        runCloudUi(() -> {
            compactWidth[0] = sheet.getWidth();
            check(!notesPanel.isShown() && !divider.isShown() && !notesScroll.isFocusable() && primary.hasFocus(),
                    "a release with no notes opens a single column on Upgrade");
        });

        showCloudOffer(screen, available, UpdatePolicy.STANDARD, "One short note.");
        runCloudUi(() -> check(sheet.getWidth() > compactWidth[0] && divider.isShown()
                && decision.getRight() <= divider.getLeft() && divider.getRight() <= notesPanel.getLeft()
                && Math.abs(3 * decision.getWidth() - 2 * notesPanel.getWidth()) <= 3
                && decision.getHeight() == notesPanel.getHeight() && divider.getHeight() == notesPanel.getHeight()
                && notesScroll.getHeight() > notesPanel.getHeight() * 0.7f,
                "short notes also open a wider 40/60 layout with a full-height reading pane"));
        runCloudUi(() -> check(notesScroll.isShown() && notesScroll.getHeight() > 0 && !notesScroll.canScrollVertically(1)
                && !notesScroll.isFocusable() && primary.hasFocus() && !hint.isShown()
                && !notesScroll.isVerticalScrollBarEnabled() && !topFade.isShown() && !bottomFade.isShown(),
                "short notes have no focus stop, hint, scrollbar or fades"));
        sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_RIGHT);
        runCloudUi(() -> check(primary.hasFocus(), "Right from Upgrade skips short notes"));
        sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN);
        runCloudUi(() -> check(later.hasFocus(), "Down from Upgrade reaches Later"));
        sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_RIGHT);
        runCloudUi(() -> check(later.hasFocus(), "Right from Later skips short notes"));
        sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN);
        runCloudUi(() -> check(skip.hasFocus(), "Down from Later reaches Skip"));
        sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_UP);
        runCloudUi(() -> check(later.hasFocus(), "Up from Skip returns to Later"));
        sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_UP);
        runCloudUi(() -> check(primary.hasFocus(), "Up from Later returns to Upgrade"));

        runCloudUi(() -> {
            android.view.ViewGroup.LayoutParams layout = notesScroll.getLayoutParams();
            layout.height = body.getHeight() + notesScroll.getPaddingTop() + notesScroll.getPaddingBottom() - 1;
            notesScroll.setLayoutParams(layout);
        });
        waitForIdleSync();
        runCloudUi(() -> check(primary.hasFocus() && notesScroll.isFocusable()
                && body.getHeight() + notesScroll.getPaddingTop() + notesScroll.getPaddingBottom() == notesScroll.getHeight() + 1,
                "notes overflowing by only one pixel enter the focus chain"));
        sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_RIGHT);
        sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN);
        runCloudUi(() -> check(notesScroll.hasFocus() && notesScroll.getScrollY() == 1, "Down scrolls the single remaining pixel"));
        sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN);
        runCloudUi(() -> check(notesScroll.isFocused() && notesScroll.getScrollY() == 1,
                "the next Down stays at the exact bottom"));
        sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_LEFT);
        runCloudUi(() -> {
            check(primary.hasFocus(), "Left at the bottom returns to Upgrade");
            android.view.ViewGroup.LayoutParams layout = notesScroll.getLayoutParams();
            layout.height = android.view.ViewGroup.LayoutParams.MATCH_PARENT;
            notesScroll.setLayoutParams(layout);
        });

        StringBuilder longNotes = new StringBuilder();
        for (int line = 1; line <= 25; line++) longNotes.append("Release note ").append(line).append('\n');
        showCloudOffer(screen, available, UpdatePolicy.STANDARD, longNotes.toString());
        runCloudUi(() -> check(primary.hasFocus() && notesScroll.isFocusable() && notesScroll.isVerticalScrollBarEnabled()
                && hint.isShown() && hint.getText().equals(screen.getString(R.string.update_notes_scroll_hint))
                && !topFade.isShown() && bottomFade.isShown(), "long notes open on Upgrade with the entry hint and bottom fade"));
        sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_RIGHT);
        runCloudUi(() -> check(notesScroll.isFocused() && notesScroll.getScrollY() == 0,
                "Right from Upgrade focuses the first line of the long notes without jumping to the bottom"));
        runCloudUi(() -> check(hint.getText().equals(screen.getString(R.string.update_notes_scroll_focused_hint)),
                "focused notes show the scroll and return shortcuts"));
        sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_UP);
        runCloudUi(() -> check(notesScroll.hasFocus() && notesScroll.getScrollY() == 0, "Up at the top retains focus"));
        int step = Math.round(56 * screen.getResources().getDisplayMetrics().density);
        sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN);
        waitForNotesScroll(notesScroll, step);
        runCloudUi(() -> {
            check(notesScroll.hasFocus() && notesScroll.getScrollY() == step && topFade.isShown() && bottomFade.isShown(),
                    "Down scrolls one step and reveals both fades without moving focus");
            screen.onWindowFocusChanged(false);
            screen.onWindowFocusChanged(true);
            check(notesScroll.hasFocus() && notesScroll.getScrollY() == step, "window focus preserves the notes position and focus");
        });
        sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_UP);
        waitForNotesScroll(notesScroll, 0);
        runCloudUi(() -> check(notesScroll.hasFocus() && notesScroll.getScrollY() == 0, "Up scrolls back toward the top"));
        int[] bottom = {0};
        runCloudUi(() -> {
            bottom[0] = body.getHeight() - notesScroll.getHeight() + notesScroll.getPaddingTop() + notesScroll.getPaddingBottom();
            notesScroll.scrollTo(0, bottom[0] - 1);
            check(notesScroll.hasFocus() && notesScroll.getScrollY() > 0 && notesScroll.getScrollY() == bottom[0] - 1,
                    "long notes have one pixel left to scroll");
        });
        sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN);
        runCloudUi(() -> check(notesScroll.hasFocus() && notesScroll.getScrollY() == bottom[0]
                && topFade.isShown() && !bottomFade.isShown(), "last scroll reaches the exact bottom and hides the bottom fade"));
        sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN);
        runCloudUi(() -> check(notesScroll.isFocused() && notesScroll.getScrollY() == bottom[0],
                "Down at the bottom retains the notes focus"));
        sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_LEFT);
        runCloudUi(() -> check(primary.hasFocus() && notesScroll.getScrollY() == bottom[0],
                "Left immediately returns to Upgrade and keeps the reading position"));
        sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_RIGHT);
        runCloudUi(() -> check(notesScroll.isFocused() && notesScroll.getScrollY() == bottom[0],
                "reentering the notes preserves the last reading position"));
        showCloudOffer(screen, available, UpdatePolicy.STANDARD, longNotes.toString());
        runCloudUi(() -> check(notesScroll.getScrollY() == 0 && primary.hasFocus(), "reoffering long notes resets the scroll"));
        sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN);
        runCloudUi(() -> check(later.hasFocus(), "Down stays in the decision column with long notes"));
        sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_RIGHT);
        runCloudUi(() -> check(notesScroll.isFocused() && notesScroll.getScrollY() == 0, "Right from Later enters long notes at the top"));
        sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_LEFT);
        runCloudUi(() -> check(primary.hasFocus(), "Left from notes always returns to Upgrade"));

        sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_RIGHT);
        sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN);
        waitForNotesScroll(notesScroll, step);
        runCloudUi(() -> check(notesScroll.hasFocus() && notesScroll.getScrollY() == step,
                "long notes are focused and scrolled before showing short notes"));
        showCloudOffer(screen, available, UpdatePolicy.STANDARD, "Short again.");
        runCloudUi(() -> check(notesScroll.isShown() && notesScroll.getScrollY() == 0 && !notesScroll.isFocusable() && primary.hasFocus()
                && primary.getNextFocusRightId() == View.NO_ID && later.getNextFocusRightId() == View.NO_ID,
                "switching from long to short notes resets the scroll and removes the Right link"));
        showCloudOffer(screen, available, UpdatePolicy.STANDARD, "");
        runCloudUi(() -> check(sheet.getWidth() == compactWidth[0] && !notesPanel.isShown() && !divider.isShown()
                && primary.hasFocus(), "removing the notes shrinks the dialog back to one column"));

        showCloudOffer(screen, available, UpdatePolicy.FORCE, longNotes.toString());
        runCloudUi(() -> check(primary.hasFocus() && !later.isShown() && !skip.isShown(),
                "forced updates open on Upgrade with no dismissal actions"));
        sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_RIGHT);
        sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN);
        waitForNotesScroll(notesScroll, step);
        runCloudUi(() -> check(notesScroll.hasFocus() && notesScroll.getScrollY() == step,
                "long notes can scroll before clearing a forced update"));
        runCloudUi(() -> {
            try {
                working.invoke(screen, "Downloading", "");
            } catch (ReflectiveOperationException error) {
                throw new AssertionError(error);
            }
        });
        waitForIdleSync();
        runCloudUi(() -> check(sheet.getWidth() == compactWidth[0] && !divider.isShown() && !notesPanel.isShown()
                && !notesScroll.isFocusable() && body.length() == 0 && notesScroll.getScrollY() == 0,
                "working states clear the notes, remove their focus stop and shrink the dialog"));

        java.lang.reflect.Method failed = CloudSettingsActivity.class.getDeclaredMethod("failed", boolean.class, Runnable.class);
        failed.setAccessible(true);
        showCloudOffer(screen, available, UpdatePolicy.STANDARD, longNotes.toString());
        sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_RIGHT);
        runCloudUi(() -> {
            try {
                failed.invoke(screen, true, (Runnable) () -> {});
            } catch (ReflectiveOperationException error) {
                throw new AssertionError(error);
            }
        });
        waitForIdleSync();
        runCloudUi(() -> check(primary.isFocused() && sheet.getWidth() == compactWidth[0] && !divider.isShown()
                && !notesPanel.isShown() && !notesScroll.isFocusable() && body.length() == 0,
                "failure while reading clears the notes and returns focus to the single-column Retry button"));
    }

    private void waitForNotesScroll(ScrollView notes, int target) {
        int[] actual = {-1};
        long deadline = android.os.SystemClock.uptimeMillis() + 2000;
        do {
            runCloudUi(() -> actual[0] = notes.getScrollY());
            if (actual[0] == target) return;
            android.os.SystemClock.sleep(16);
        } while (android.os.SystemClock.uptimeMillis() < deadline);
    }

    private void showCloudOffer(CloudSettingsActivity screen, java.lang.reflect.Method available, int level, String notes) {
        runCloudUi(() -> {
            try {
                available.invoke(screen, (long) BuildConfig.VERSION_CODE + 1, "9.9.9", level, notes, (Runnable) () -> {});
            } catch (ReflectiveOperationException error) {
                throw new AssertionError(error);
            }
        });
        waitForIdleSync();
    }

    @Override public void onStart() {
        if(homeContentOnly){HomeContentIntegration.run(this);return;}
        if(homeContentReloadOnly){HomeContentReloadIntegration.run(this);return;}
        if(homeLayoutOnly){HomeLayoutIntegration.run(this);return;}
        if(cloudFocusOnly) {checkCloudFocus();return;}
        if(inputSourcesOnly) {checkInputSources();return;}
        if(screensaverInfoOnly) {checkScreensaverInfo();return;}
        if(aerialSourceOnly) {
            Bundle result=new Bundle();
            java.net.HttpURLConnection connection=null;
            try(java.io.InputStream in=getTargetContext().getAssets().open("aerials.json")) {
                java.io.ByteArrayOutputStream out=new java.io.ByteArrayOutputStream();
                byte[] bytes=new byte[4096];int n;while((n=in.read(bytes))!=-1)out.write(bytes,0,n);
                String url=new JSONObject(out.toString("UTF-8")).getJSONArray("videos").getJSONObject(0).getString("url");
                connection=(java.net.HttpURLConnection)new java.net.URL(url).openConnection();
                connection.setConnectTimeout(8000);connection.setReadTimeout(8000);
                connection.setRequestProperty("Range","bytes=0-4095");
                int code=connection.getResponseCode();
                try(java.io.InputStream video=connection.getInputStream()) {
                    check(code==206 && video.read()!=-1,"Apple video range request");
                }
                result.putString("result","PASS aerial HTTPS range request");finish(-1,result);
            } catch(Throwable error) {result.putString("error",error.toString());finish(0,result);}
            finally {if(connection!=null)connection.disconnect();}
            return;
        }
        if(wallpaperFallbackOnly) {checkWallpaperFallback();return;}
        if(cloudUiOnly) {checkCloudUi();return;}
        Bundle result = new Bundle();
        JSONObject original = null;
        int status = -1;
        try {
            android.content.Context ctx = getTargetContext();
            if (!(android.os.Build.HARDWARE.contains("ranchu") || android.os.Build.HARDWARE.contains("goldfish"))) throw new IllegalStateException("Emulator-only test");
            original = DesktopStore.snapshot(ctx).getJSONObject("config");
            JSONObject baseline = DesktopStore.snapshot(ctx);
            check(baseline.getJSONObject("config").getInt("schema") == 2, "schema");
            check(baseline.getJSONArray("apps").length() > 0, "catalog");
            String first = baseline.getJSONArray("apps").getJSONObject(0).getString("id");
            JSONObject profile = new JSONObject(original.toString());
            profile.getJSONObject("names").put(first, "Integration name");
            profile.put("effects", "smooth");
            JSONObject saved = DesktopStore.save(ctx, profile, baseline.getInt("revision"));
            check(saved.getInt("revision") > baseline.getInt("revision"), "revision");
            check(DesktopStore.name(ctx, first, "missing").equals("Integration name"), "name");
            check(saved.getBoolean("smooth"), "smooth");
            int revision = saved.getInt("revision");
            try { DesktopStore.save(ctx, profile, baseline.getInt("revision")); throw new AssertionError("stale accepted"); }
            catch (IllegalArgumentException expected) { checks++; }
            check(DesktopStore.revision(ctx) == revision, "stale mutated state");
            JSONObject invalid = new JSONObject(profile.toString()).put("unexpected", true);
            try { DesktopStore.save(ctx, invalid, revision); throw new AssertionError("unknown accepted"); }
            catch (IllegalArgumentException expected) { checks++; }
            check(DesktopStore.revision(ctx) == revision, "invalid mutated state");
            JSONObject badInput=new JSONObject(profile.toString()).put("pinnedSources",new JSONArray().put("missing-input"));
            try { DesktopStore.save(ctx,badInput,revision); throw new AssertionError("unknown input accepted"); }
            catch(IllegalArgumentException expected) { checks++; }
            JSONObject badTarget=new JSONObject(profile.toString()).put("sourceTargets",new JSONObject().put("missing-input","missing-target"));
            try { DesktopStore.save(ctx,badTarget,revision); throw new AssertionError("unknown target accepted"); }
            catch(IllegalArgumentException expected) { checks++; }
            check(DesktopStore.revision(ctx)==revision,"bad input mutated state");
            JSONObject undo = DesktopStore.undo(ctx, revision);
            check(undo.getJSONObject("config").toString().equals(original.toString()), "exact undo");
            check(!undo.getBoolean("canUndo"), "undo is single use");
            String pkg = android.content.ComponentName.unflattenFromString(first).getPackageName();
            JSONObject remoteHide = new JSONObject(original.toString());
            JSONArray hiddenKeys = remoteHide.getJSONArray("hidden");
            java.util.Set<String> hiddenSet = new java.util.HashSet<>();
            for(int i=0;i<hiddenKeys.length();i++) hiddenSet.add(hiddenKeys.getString(i));
            for(String key:DesktopStore.catalog(ctx).keySet()) if(android.content.ComponentName.unflattenFromString(key).getPackageName().equals(pkg)) hiddenSet.add(key);
            remoteHide.put("hidden", new JSONArray(new ArrayList<>(hiddenSet)));
            DesktopStore.save(ctx,remoteHide,DesktopStore.revision(ctx));
            check(DesktopStore.libraryVisibilityReady(ctx), "derived library state");
            check(LibraryApps.loadRemoved(ctx).contains(pkg), "phone-hidden app restorable without a catalogue refresh");
            check(LibraryApps.save(ctx,pkg,true), "remote restores phone-hidden app");
            check(!DesktopStore.hidden(ctx,first), "restored component visible");
            DesktopStore.save(ctx,original,DesktopStore.revision(ctx));
            int beforeLocal = DesktopStore.revision(ctx);
            check(LibraryApps.save(ctx, pkg, false), "local hide");
            check(DesktopStore.hidden(ctx, first), "local hide visibility");
            check(DesktopStore.revision(ctx) > beforeLocal, "local invalidates draft");
            check(LibraryApps.loadRemoved(ctx).contains(pkg), "library can restore hidden app");
            try { DesktopStore.save(ctx, profile, beforeLocal); throw new AssertionError("local draft overwrite"); }
            catch (IllegalArgumentException expected) { checks++; }
            DesktopStore.undo(ctx, DesktopStore.revision(ctx));
            check(!DesktopStore.hidden(ctx, first) || original.getJSONArray("hidden").toString().contains(first), "local undo");
            DesktopStore.editing(true);
            try { DesktopStore.save(ctx, profile, DesktopStore.revision(ctx)); throw new AssertionError("editing overwrite"); }
            catch (IllegalStateException expected) { checks++; }
            finally { DesktopStore.editing(false); }
            List<String> keys = new ArrayList<>(DesktopStore.catalog(ctx).keySet());
            Collections.reverse(keys);
            int beforeOrder = DesktopStore.revision(ctx);
            Config cfg = Config.load(ctx);
            check(Order.save(Order.file(ctx), new Order(Order.dockKey(cfg.dockApps), keys)), "remote order");
            check(DesktopStore.revision(ctx) > beforeOrder, "remote order invalidates phone");
            List<String> readOrder=Order.load(Order.file(ctx)).keys;
            check(readOrder.size()>=keys.size() && readOrder.subList(0,keys.size()).equals(keys), "order readback");
            check(readOrder.containsAll(original.getJSONArray("order").length()==0 ? Collections.emptyList() : originalOrder(original.getJSONArray("order"))), "missing order keys retained");
            DesktopStore.undo(ctx, DesktopStore.revision(ctx));
            JSONObject dup = new JSONObject(profile.toString());
            dup.put("order", new JSONArray().put(first).put(first));
            try { DesktopStore.validate(dup); throw new AssertionError("duplicate accepted"); }
            catch (IllegalArgumentException expected) { checks++; }
            check(DesktopStore.rename(ctx, first, "Local rename"), "remote rename");
            check(DesktopStore.name(ctx, first, "missing").equals("Local rename"), "remote name readback");
            DesktopStore.undo(ctx, DesktopStore.revision(ctx));
            JSONObject extras = DesktopStore.snapshot(ctx).getJSONObject("config");
            String folderKey=DesktopExtras.newFolderKey();
            extras.getJSONObject("folders").put(folderKey,new JSONObject().put("name","Video").put("apps",new JSONArray().put(first).put("com.missing.app/.Main")));
            extras.getJSONArray("order").put(folderKey);
            android.graphics.Bitmap bitmap=android.graphics.Bitmap.createBitmap(320,180,android.graphics.Bitmap.Config.ARGB_8888);
            bitmap.eraseColor(0xff225588);java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream();
            bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG,80,bytes);bitmap.recycle();
            String picture=android.util.Base64.encodeToString(bytes.toByteArray(),android.util.Base64.NO_WRAP);
            extras.getJSONObject("images").put(first,picture);
            JSONObject extraSaved=DesktopStore.save(ctx,extras,DesktopStore.revision(ctx));
            check(extraSaved.getJSONObject("config").getJSONObject("folders").has(folderKey),"folder persisted");
            check(DesktopExtras.image(ctx,first)!=null,"custom image decoded");
            check(DesktopExtras.members(extras.getJSONObject("folders")).contains("com.missing.app/.Main"),"missing folder app retained");
            JSONObject badFolder=new JSONObject(extras.toString());
            badFolder.getJSONObject("folders").put(DesktopExtras.newFolderKey(),new JSONObject().put("name","Duplicate").put("apps",new JSONArray().put(first)));
            try { DesktopStore.validate(badFolder);throw new AssertionError("duplicate folder app accepted"); }catch(IllegalArgumentException expected){checks++;}
            badFolder=new JSONObject(extras.toString());badFolder.getJSONObject("folders").getJSONObject(folderKey).put("apps",new JSONArray().put(folderKey));
            try { DesktopStore.validate(badFolder);throw new AssertionError("nested folder accepted"); }catch(IllegalArgumentException expected){checks++;}
            JSONObject badPicture=new JSONObject(extras.toString());badPicture.getJSONObject("images").put(first,"bm90LWltYWdl");
            try { DesktopStore.validate(badPicture);throw new AssertionError("bad image accepted"); }catch(IllegalArgumentException expected){checks++;}
            JSONObject oldClient=new JSONObject(extras.toString());oldClient.remove("folders");oldClient.remove("images");
            try { DesktopStore.save(ctx,oldClient,DesktopStore.revision(ctx));throw new AssertionError("old client overwrote extras"); }catch(IllegalArgumentException expected){checks++;}
            JSONObject dissolved=new JSONObject(extras.toString());dissolved.getJSONObject("folders").remove(folderKey);
            JSONArray remaining=new JSONArray();for(int i=0;i<dissolved.getJSONArray("order").length();i++){String key=dissolved.getJSONArray("order").getString(i);if(!key.equals(folderKey))remaining.put(key);}
            dissolved.put("order",remaining);
            DesktopStore.save(ctx,dissolved,DesktopStore.revision(ctx));
            check(!DesktopStore.snapshot(ctx).getJSONObject("config").getJSONArray("order").toString().contains(folderKey),"dissolve removes synthetic order key");
            JSONObject extraUndo=DesktopStore.undo(ctx,DesktopStore.revision(ctx));
            check(extraUndo.getJSONObject("config").getJSONObject("folders").has(folderKey),"undo restores folder");
            check(extraUndo.getJSONObject("config").getJSONObject("images").getString(first).equals(picture),"undo restores image");
            check(RemoteWallpaper.INTERVAL_MS==120000L,"wallpaper two minute interval");
            check(RemoteWallpaper.parse("{\"wallpapers\":[]}",false).isEmpty(),"empty wallpaper feed");
            check(RemoteWallpaper.parse("{\"wallpapers\":[{\"url\":\"https://gentv.me/a.jpg\"},{\"url\":\"https://gentv.me/a.jpg\"}]}",false).size()==1,"wallpaper feed deduplicated");
            try {RemoteWallpaper.parse("{\"wallpapers\":[{\"url\":\"http://example.com/a.jpg\"}]}",false);throw new AssertionError("cleartext wallpaper accepted");}catch(IllegalArgumentException expected){checks++;}
            try {RemoteWallpaper.parse("{\"wallpapers\":[{\"url\":\"https://user:pass@example.com/a.jpg\"}]}",false);throw new AssertionError("wallpaper credentials accepted");}catch(IllegalArgumentException expected){checks++;}
            check(RemoteWallpaper.parse("{\"wallpapers\":[{\"url\":\"http://127.0.0.1:18765/a.jpg\"}]}",true).size()==1,"debug loopback fixture");
            java.io.File cacheDir=new java.io.File(ctx.getCacheDir(),"wallpaper-cache-integration");
            WallpaperCache disk=new WallpaperCache(cacheDir,"https://api.gentv.app/tv/wallpaper");
            String url="https://gentv.me/one.jpg?v=1",newUrl="https://gentv.me/one.jpg?v=2";
            disk.write(url,new byte[]{1,2,3});disk.saveState(java.util.Arrays.asList(url),123,url);
            WallpaperCache restarted=new WallpaperCache(cacheDir,"https://api.gentv.app/tv/wallpaper");
            check(java.util.Arrays.equals(restarted.read(url),new byte[]{1,2,3}),"image survives process recreation");
            check(restarted.state().getString("selected").equals(url),"playlist selection persisted");
            check(restarted.read(newUrl)==null,"versioned URL invalidates image cache");
            restarted.prune(java.util.Collections.emptyList());
            check(restarted.read(url)!=null,"ordinary playlist refresh retains usable cached image");
            restarted.saveState(java.util.Collections.emptyList(),456,url);
            WallpaperCache retained=new WallpaperCache(cacheDir,"https://api.gentv.app/tv/wallpaper");
            retained.state();
            check(retained.available(java.util.Collections.emptyList()).contains(url),"unlisted cached image survives restart");
            retained.remove(url);
            new android.util.AtomicFile(new java.io.File(cacheDir,"playlist.json")).delete();cacheDir.delete();
            android.graphics.Bitmap weak=renderNetwork(false,true,true,1),strong=renderNetwork(false,true,true,4);
            android.graphics.Bitmap wired=renderNetwork(true,true,true,4),offline=renderNetwork(false,false,false,0);
            check(!weak.sameAs(strong),"Wi-Fi strength changes glyph");
            check(!wired.sameAs(strong),"Ethernet has distinct glyph");
            check(!offline.sameAs(strong),"offline has distinct glyph");
            weak.recycle();strong.recycle();wired.recycle();offline.recycle();
            java.util.List<android.content.pm.ResolveInfo> installed=ctx.getPackageManager().queryIntentActivities(new android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LEANBACK_LAUNCHER),0);
            android.content.pm.ResolveInfo template=installed.get(0);
            java.util.List<android.content.pm.ResolveInfo> fixture=new java.util.ArrayList<>();
            for(int i=0;i<31;i++) {
                android.content.pm.ResolveInfo info=new android.content.pm.ResolveInfo(template);
                info.activityInfo=new android.content.pm.ActivityInfo(template.activityInfo);
                info.activityInfo.packageName=String.format(java.util.Locale.ROOT,"com.gentv.fixture.p%02d",i);
                info.activityInfo.applicationInfo = new android.content.pm.ApplicationInfo(template.activityInfo.applicationInfo);
                info.activityInfo.applicationInfo.flags &= ~(android.content.pm.ApplicationInfo.FLAG_SYSTEM
                        | android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP);
                info.activityInfo.name=info.activityInfo.packageName+".Main";
                info.activityInfo.nonLocalizedLabel=String.format(java.util.Locale.ROOT,"Fixture %02d",i);
                info.activityInfo.exported=true;fixture.add(info);
            }
            java.io.File moreFixture = java.io.File.createTempFile("library-apps-integration", ".fixture", ctx.getCacheDir());
            check(moreFixture.delete() && moreFixture.mkdir(), "isolated app library state");
            android.content.Context isolated=new android.content.ContextWrapper(ctx) {
                @Override public java.io.File getFilesDir(){return moreFixture;}
            };
            AppAdapter limited=new AppAdapter(isolated,null,5,Config.load(isolated));
            limited.reload(java.util.Collections.emptyList(),fixtureApps(fixture.subList(0,30)));
            check(limited.movableKeys().size() == 30, "thirty launchable apps on Home");
            limited.reload(java.util.Collections.emptyList(),fixtureApps(fixture));
            check(limited.movableKeys().size() == 31 && limited.containsPackage("com.gentv.fixture.p30"),
                    "the thirty-first app is visible and reorderable");
            check(LibraryApps.save(isolated, "com.gentv.fixture.p30", false), "remove a library shortcut from Home");
            limited.reload(java.util.Collections.emptyList(),fixtureApps(fixture));
            check(limited.movableKeys().size() == 30 && !limited.containsPackage("com.gentv.fixture.p30"),
                    "removed library shortcut stays off Home after reload");
            check(MoreApps.missing(fixture, app -> app.activityInfo.packageName, limited::containsPackage).size() == 1,
                    "library catalog distinguishes the removed shortcut");
            Config libraryConfig = Config.load(isolated);
            String libraryPkg = "com.gentv.fixture.p30";
            check(!AppAdapter.packagesOnHome(isolated, libraryConfig, fixture, Collections.emptyList()).contains(libraryPkg),
                    "settings library also distinguishes the removed shortcut");
            int removedRevision = DesktopStore.revision(isolated);
            check(LibraryApps.save(isolated, libraryPkg, true), "restore a shortcut from the library");
            check(DesktopStore.revision(isolated) > removedRevision, "restoring advances the desktop revision");
            check(AppAdapter.packagesOnHome(isolated, libraryConfig, fixture, Collections.emptyList()).contains(libraryPkg),
                    "restored app leaves the settings library");
            limited.reload(Collections.emptyList(), fixtureApps(fixture));
            check(limited.containsPackage(libraryPkg), "rebuilt Home shows the restored shortcut");
            limited.clear();
            for(java.io.File file:moreFixture.listFiles())file.delete();moreFixture.delete();
            checkRemovedAppsPopup();
            result.putString("result", "PASS " + checks + " Android integration checks");

        } catch (Throwable e) {
            status=0; result.putString("error", android.util.Log.getStackTraceString(e));
        } finally {
            if (original != null) try {
                DesktopStore.save(getTargetContext(), original, DesktopStore.revision(getTargetContext()));
            } catch (Exception e) { status=0; result.putString("restoreError", android.util.Log.getStackTraceString(e)); }
        }
        finish(status,result);
    }
}
