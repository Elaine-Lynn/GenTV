package com.gentv.tv;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.content.res.AssetFileDescriptor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** GHCP 1 native host. Explicit async IPC; no downloaded code, network or ADB permissions. */
final class HomeContentController {
    interface Host {
        boolean allowedNow();
        void returnToTile(String key);
        void topBar();
        void contentVisible(boolean visible);
        /** The session for {@code key} ended (failed, expired or was stopped), not replaced by a focus move. */
        void contentEnded(String key);
        boolean openContent(Intent intent);
        boolean isSourceTileFocused(String key);
    }
    static final int REQUEST=1, SNAPSHOT=2, INVALIDATE=3;
    private static final int MUSIC_STATE=4, MUSIC_COMMAND=5;
    private static final int IMAGE_BYTES=2*1024*1024;
    private static final String TIVPLAY_PACKAGE = "com.ai.playtv";
    private final Activity activity;
    private final Host host;
    private final FrameLayout root, content, backgrounds;
    private final Handler main=new Handler(Looper.getMainLooper());
    // Even a broken remote provider cannot create an unbounded collection of blocked reader threads.
    private static final ThreadPoolExecutor workers=pool(2,8,"control");
    private static final ThreadPoolExecutor imageWorkers=pool(2,8,"images");
    private static final ThreadPoolExecutor cancellations=pool(1,16,"cancel");
    private static ThreadPoolExecutor pool(int size,int queue,String name){
        ThreadPoolExecutor result=new ThreadPoolExecutor(size,size,10,TimeUnit.SECONDS,new ArrayBlockingQueue<>(queue),
                r->{Thread t=new Thread(r,"GenTV-content-"+name);t.setDaemon(true);return t;});
        result.allowCoreThreadTimeOut(true);return result;
    }
    private final List<Future<?>> jobs=new ArrayList<>();
    private final List<android.os.CancellationSignal> signals=new ArrayList<>();
    private final List<Bitmap> images=new ArrayList<>();
    private final HomeContentReturnFocus returnFocus=new HomeContentReturnFocus();
    private final float density;
    private final boolean animations,reduced;
    private HomeContentRegistry.Extension extension;
    private HomeContentModel snapshot, defaultGrid;
    private ServiceConnection connection;
    private Messenger reply;
    private Messenger provider;
    private HomeMusicState musicState;
    private HomeMusicPanel musicPanel;
    private HomeContentModel musicSnapshot, musicDefault;
    private boolean musicStartPending, musicUnavailable;
    private String key;
    private String backgroundKey;
    private int generation, direction;
    private long expiresAt, imageBytes, lastInvalidation;
    private View pane, outgoing;
    private View firstAction;
    private boolean disposed, received, acceptingImages, retried;
    private int availableHeight;
    private HomeChannelPreview channelPreview;
    /** Media-grid cards with another card below them in their column. */
    private final java.util.Set<View> movesDown=new java.util.HashSet<>();
    /** Actions along the content's top edge, for Down from the top bar; the one that last went up there. */
    private final List<View> topEdge=new ArrayList<>();
    private View topReturn;
    private final Runnable requestTimeout=this::requestTimedOut;
    private void requestTimedOut(){
        if(musicDefault!=null || musicSnapshot!=null || defaultGrid!=null || validAction(snapshot,extension)){
            useDefaultAfterFailure(generation);
            return;
        }
        // One cold-start retry per focus, never an unbounded polling loop. Home remains usable throughout.
        if(!retried&&key!=null&&extension!=null&&snapshot==null&&host.allowedNow()){
            retried=true;disconnect();int token=++generation;
            main.postDelayed(()->request(token),500);
        }else stop(false);
    }
    private final Runnable expiry=this::expireSnapshot;
    private void expireSnapshot(){
        if (musicSnapshot != null) {
            useDefaultAfterFailure(generation);
            return;
        }
        if(defaultGrid==null||!host.allowedNow()||!HomeContentRegistry.allowed(activity,extension)){
            stop(true);
            return;
        }
        show(defaultGrid,generation);
        main.postDelayed(refresh,5000);
    }
    private final Runnable refresh=this::refreshSnapshot;
    private void refreshSnapshot(){
        if (key == null || !host.allowedNow()) return;
        if (musicSnapshot != null && provider != null) {
            received = false;
            sendSnapshotRequest(generation, extension, provider);
        } else {
            request(++generation);
        }
    }

    HomeContentController(Activity activity,FrameLayout root,boolean animations,boolean reduced,Host host) {
        this.activity=activity;this.root=root;this.animations=animations;this.reduced=reduced;this.host=host;
        density=activity.getResources().getDisplayMetrics().density;
        backgrounds=new FrameLayout(activity);backgrounds.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        // Remote/local wallpaper layers already exist. Our temporary artwork sits above them, below UI.
        root.addView(backgrounds,root.indexOfChild(root.findViewById(R.id.heroScrim)),new FrameLayout.LayoutParams(-1,-1));
        content=new FrameLayout(activity);content.setClipChildren(false);content.setClipToPadding(false);
        root.addView(content,new FrameLayout.LayoutParams(-1,1));
    }
    private int dp(float n){return Math.round(n*density);}
    private long duration(long n){
        if(!animations||!CompatApi.animatorsEnabled())return 0;
        return reduced?Math.min(n,120):n;
    }
    boolean owns(View view){for(View v=view;v!=null;){if(v==content)return true;android.view.ViewParent p=v.getParent();v=p instanceof View?(View)p:null;}return false;}
    boolean inContent(){return owns(activity.getCurrentFocus());}
    boolean visible(){return pane!=null&&pane.getAlpha()>0;}
    boolean hasContentPixels(){return pane!=null||outgoing!=null||backgrounds.getChildCount()>0;}
    /**
     * Keeps the content just above the first row while the grid scrolls to lower rows: it moves up by the
     * same amount and is clipped at its own top edge, so it never covers the clock or the top bar.
     */
    void followGrid(int scrolled){
        int shift=Math.max(0,scrolled);
        content.setTranslationY(-shift);
        // Only the top edge is clipped: the sides keep room for a focused edge card's scale.
        if(android.os.Build.VERSION.SDK_INT>=18)content.setClipBounds(shift==0?null:new android.graphics.Rect(-dp(24),shift,Math.max(1,content.getWidth())+dp(24),Math.max(shift,content.getHeight())+dp(24)));
        else content.setAlpha(content.getHeight()<=0?1f:Math.max(0f,1f-shift/(float)content.getHeight()));
    }
    /** Down stays inside the content (instead of returning to the dock) for channel lists and a grid's upper row. */
    boolean canMoveDown(){
        if(channelPreview!=null)return channelPreview.canMoveDown();
        View focus=activity.getCurrentFocus();
        return focus!=null&&(movesDown.contains(focus)||musicPanel!=null&&musicPanel.isTransportFocus(focus));
    }
    boolean enter(){if(snapshot==null||SystemClock.elapsedRealtime()>=expiresAt||!host.allowedNow()||firstAction==null)return false;return firstAction.requestFocus();}
    boolean back(){if(!inContent())return false;host.returnToTile(key);return true;}
    /** Content with something to focus (not display-only, not a channel list) takes Down from the top bar. */
    boolean canEnterFromTop(){return snapshot!=null&&channelPreview==null&&!topEdge.isEmpty()&&SystemClock.elapsedRealtime()<expiresAt&&host.allowedNow();}
    /** Down from the top bar: back to the item that went up, else the top-edge item nearest {@code from} horizontally. */
    void enterFromTop(View from){
        View target=topReturn!=null&&owns(topReturn)&&topReturn.isShown()?topReturn:null;
        if(target==null&&from!=null){float x=centerX(from),best=Float.MAX_VALUE;
            for(View v:topEdge){float d=Math.abs(centerX(v)-x);if(d<best){best=d;target=v;}}}
        if(target==null)target=firstAction;
        if(target!=null)target.requestFocus();
    }
    private void toTopBar(View from){topReturn=from;host.topBar();}
    private static float centerX(View v){int[] at=new int[2];v.getLocationInWindow(at);return at[0]+v.getWidth()*v.getScaleX()/2f;}
    String sourceKey(){return key;}

    void focus(String next,int visualDirection,int top,int bottom) {
        returnFocus.sourceChanged(next);
        int margin=dp(28);
        int height=bottom-top-margin;
        if(!host.allowedNow()||next==null||height<dp(110)){stop(true);return;}
        FrameLayout.LayoutParams lp=(FrameLayout.LayoutParams)content.getLayoutParams();
        lp.width=Math.max(1,root.getWidth()-dp(112));lp.height=height;lp.leftMargin=dp(56);lp.topMargin=top;
        content.setLayoutParams(lp);availableHeight=height;
        if(next.equals(key)&&snapshot!=null&&SystemClock.elapsedRealtime()<expiresAt)return;
        if(next.equals(key)&&connection!=null)return;
        direction=visualDirection;end(true,false);key=next;
        int token=generation;
        boolean musicSupported = supportsMusic();
        main.post(()->{
            if(!current(token)){abandon(token);return;}
            submit(()->{HomeContentRegistry.Extension e=HomeContentRegistry.find(activity,next);
                HomeContentModel initial=readDefaultGrid(e);
                HomeContentModel initialMusic=musicSupported ? readMusicDefault(e) : null;
                main.post(()->{if(!current(token)){abandon(token);return;}if(e==null||!HomeContentRegistry.allowed(activity,e)){stop(false);return;}
                    extension=e;
                    defaultGrid=initial;
                    musicDefault=initialMusic;
                    if (musicDefault != null) {
                        expiresAt = Long.MAX_VALUE;
                        show(musicDefault, token);
                    }
                    request(token);
                    if(defaultGrid!=null)main.postDelayed(()->{
                        if(current(token)&&snapshot==null&&musicSnapshot==null)show(defaultGrid,token);
                    },150);});});
        });
    }

    private boolean supportsMusic() {
        return availableHeight >= dp(200) && content.getLayoutParams().width >= dp(480);
    }

    private static boolean isMusic(HomeContentModel model) {
        return model != null && HomeContentModel.MUSIC_PLAYER.equals(model.template);
    }

    private HomeContentModel readDefaultGrid(HomeContentRegistry.Extension source) {
        if(source==null||source.defaultGrid==0||!HomeContentRegistry.allowed(activity,source))return null;
        try {
            HomeContentModel initial=HomeContentDefaultGrid.read(activity,source);
            if(initial!=null)validate(initial,source);
            return initial;
        } catch(Exception|LinkageError invalid) {
            return null;
        }
    }

    private HomeContentModel readMusicDefault(HomeContentRegistry.Extension source) {
        if (source == null || !HomeContentRegistry.allowed(activity, source)) return null;
        try {
            return HomeMusicDefault.read(activity, source);
        } catch (Exception | LinkageError invalid) {
            android.util.Log.w("GenTV.HomeContent", "Packaged music presentation unavailable", invalid);
            return null;
        }
    }

    private void useDefaultAfterFailure(int token){
        if(!current(token))return;
        if (musicDefault != null && HomeContentRegistry.allowed(activity, extension)) {
            ++generation;
            main.removeCallbacks(requestTimeout);
            main.removeCallbacks(expiry);
            main.removeCallbacks(refresh);
            disconnect();
            musicSnapshot = null;
            musicState = null;
            musicUnavailable |= musicStartPending || snapshot != musicDefault;
            musicStartPending = false;
            expiresAt = Long.MAX_VALUE;
            show(musicDefault, generation);
            return;
        }
        if (musicSnapshot != null) {
            stop(true);
            return;
        }
        boolean keepSnapshot=validAction(snapshot,extension);
        if(!keepSnapshot&&(defaultGrid==null||!HomeContentRegistry.allowed(activity,extension))){
            stop(false);
            return;
        }
        ++generation;
        main.removeCallbacks(requestTimeout);
        disconnect();
        musicState = null;
        if(!keepSnapshot&&snapshot!=defaultGrid)show(defaultGrid,generation);
        main.removeCallbacks(refresh);
        main.postDelayed(refresh,5000);
    }
    private boolean current(int token){return !disposed&&token==generation&&key!=null&&host.allowedNow();}
    /**
     * A step found the session no longer allowed (a popup, a prompt or lost window focus) without anything
     * replacing it. End it properly so the host shows the ordinary dock title again instead of a blank shelf.
     */
    private void abandon(int token){if(!disposed&&token==generation&&key!=null)stop(false);}
    private void request(int token) {
        if(!current(token)||extension==null){abandon(token);return;}
        disconnect();received=false;
        musicState = null;
        final HomeContentRegistry.Extension expected=extension;
        final boolean musicSupported = supportsMusic();
        reply=new Messenger(new Handler(Looper.getMainLooper(),message->{
            if(!current(token)||extension!=expected||CompatApi.sendingUid(message)!=expected.uid||message.arg1!=token)return true;
            if (message.what == MUSIC_STATE) {
                if (!musicSupported) return true;
                try {
                    HomeMusicState next = HomeMusicState.parse(message.getData().getString("state"));
                    if (!next.image.isEmpty()) validateImage(next.image, expected);
                    musicState = next;
                    if (musicSnapshot != null) presentMusic(token);
                } catch (Exception | LinkageError invalid) {
                    if (musicSnapshot != null || musicDefault != null) useDefaultAfterFailure(token);
                }
                return true;
            }
            if(message.what==INVALIDATE){
                String source=key;long now=SystemClock.elapsedRealtime();boolean refetch=now-lastInvalidation>=1000;
                if (musicSnapshot != null && "public".equals(musicSnapshot.privacy)) {
                    if (refetch && received) {
                        lastInvalidation = now;
                        refreshSnapshot();
                    }
                    return true;
                }
                lastInvalidation=now;stop(true);
                if(refetch&&source!=null&&host.allowedNow())host.returnToTile(source);
                return true;
            }
            if(message.what!=SNAPSHOT||received)return true;
            received=true;
            try {
                String json=message.getData().getString("snapshot");
                if(json==null||json.length()>HomeContentModel.MAX_BYTES){invalidSnapshot(token);return true;}
                submit(()->{
                    try {
                        HomeContentModel model=HomeContentModel.parse(json);
                        if (isMusic(model) && !musicSupported) throw new IllegalArgumentException("music capability");
                        validate(model,expected);
                        main.post(()->{
                            if(current(token)&&extension==expected){
                                main.removeCallbacks(requestTimeout);
                                if (isMusic(model) && !model.items.isEmpty()) {
                                    musicSnapshot = model;
                                    scheduleExpiry(model);
                                    presentMusic(token);
                                    if (musicStartPending) sendMusicStart();
                                } else if (musicSnapshot != null || musicDefault != null) {
                                    useDefaultAfterFailure(token);
                                } else if (model.items.isEmpty() && defaultGrid != null) {
                                    useDefaultAfterFailure(token);
                                } else {
                                    show(model,token);
                                }
                            }
                        });
                    } catch(Exception|LinkageError invalid){main.post(()->invalidSnapshot(token));}
                });
            }catch(RuntimeException invalid){invalidSnapshot(token);}
            return true;
        }));
        connection=new ServiceConnection(){
            @Override public void onServiceConnected(ComponentName name,IBinder binder){
                if(!current(token)||extension!=expected)return;
                provider = new Messenger(binder);
                sendSnapshotRequest(token, expected, provider);
            }
            @Override public void onServiceDisconnected(ComponentName name){useDefaultAfterFailure(token);}
            @Override public void onBindingDied(ComponentName name){useDefaultAfterFailure(token);}
            @Override public void onNullBinding(ComponentName name){useDefaultAfterFailure(token);}
        };
        main.removeCallbacks(requestTimeout);main.postDelayed(requestTimeout,1000);
        try{if(!activity.bindService(new Intent(HomeContentRegistry.ACTION).setComponent(expected.service),connection,Context.BIND_AUTO_CREATE))useDefaultAfterFailure(token);}
        catch(RuntimeException failure){useDefaultAfterFailure(token);}
    }

    private void invalidSnapshot(int token) {
        if (!current(token)) return;
        if (musicDefault != null) useDefaultAfterFailure(token);
        else stop(musicSnapshot != null);
    }

    private void sendSnapshotRequest(int token, HomeContentRegistry.Extension source, Messenger remote) {
        Message request = Message.obtain(null, REQUEST);
        request.arg1 = token;
        request.replyTo = reply;
        Bundle data = new Bundle();
        data.putInt("protocolMajor", 1);
        data.putString("component", source.activity.flattenToShortString());
        data.putString("locale", CompatApi.languageTag(CompatApi.locale(activity.getResources().getConfiguration())));
        data.putInt("widthDp", (int)(content.getLayoutParams().width / density));
        data.putInt("heightDp", (int)(availableHeight / density));
        data.putBoolean("channelPreview", true);
        data.putBoolean("itemIcon", true);
        data.putBoolean("mediaGrid", true);
        if (supportsMusic()) {
            data.putInt("musicPlayer", 1);
            data.putInt("musicSeek", 1);
        }
        request.setData(data);
        main.removeCallbacks(requestTimeout);
        main.postDelayed(requestTimeout, 1000);
        submit(() -> {
            try {
                remote.send(request);
            } catch (Exception failure) {
                main.post(() -> useDefaultAfterFailure(token));
            }
        });
    }
    private void validate(HomeContentModel model,HomeContentRegistry.Extension e) throws Exception {
        HomeContentRegistry.Extension now=HomeContentRegistry.find(activity,e.key());
        if(now==null||now.uid!=e.uid||!now.identity().equals(e.identity())||!HomeContentRegistry.allowed(activity,now))
            throw new IllegalArgumentException("changed provider identity");
        for(HomeContentModel.Item item:model.items){
            if(!item.activity.isEmpty())action(item,e);
            if (!item.video.isEmpty()) {
                Uri uri=Uri.parse(item.video);
                if (!e.activity.getPackageName().equals(uri.getAuthority()))
                    throw new IllegalArgumentException("foreign video");
                android.content.res.Resources resources=activity.getPackageManager()
                        .getResourcesForApplication(e.activity.getPackageName());
                int id=Integer.parseInt(uri.getLastPathSegment());
                if (!"raw".equals(resources.getResourceTypeName(id)))
                    throw new IllegalArgumentException("video resource type");
                try (AssetFileDescriptor file=resources.openRawResourceFd(id)) {
                    if (file==null||file.getLength()<=0||file.getLength()>4*1024*1024)
                        throw new IllegalArgumentException("video size");
                }
            }
        }
    }
    private Uri validateImage(String value,HomeContentRegistry.Extension e) throws Exception {
        if(value.isEmpty())return null;
        Uri uri=Uri.parse(value);
        if(uri.getFragment()!=null||uri.getQuery()!=null||uri.getUserInfo()!=null)throw new IllegalArgumentException("image URI");
        if("android.resource".equals(uri.getScheme())){
            if(!e.activity.getPackageName().equals(uri.getAuthority()))throw new IllegalArgumentException("foreign resource");
        }else if("content".equals(uri.getScheme())){
            ProviderInfo provider=activity.getPackageManager().resolveContentProvider(uri.getAuthority(),0);
            if(provider==null||provider.applicationInfo.uid!=e.uid||!provider.packageName.equals(e.activity.getPackageName()))throw new IllegalArgumentException("foreign provider");
        }else throw new IllegalArgumentException("image scheme");
        return uri;
    }
    private Intent action(HomeContentModel.Item item,HomeContentRegistry.Extension e) throws Exception {
        ComponentName target=ComponentName.unflattenFromString(item.activity);
        if(target==null||!target.getPackageName().equals(e.activity.getPackageName()))throw new IllegalArgumentException("foreign action");
        ActivityInfo a=activity.getPackageManager().getActivityInfo(target,0);
        if(!a.enabled||!a.exported||!a.applicationInfo.enabled||a.applicationInfo.uid!=e.uid
                ||a.permission!=null&&!a.permission.isEmpty()&&!CompatApi.permissionGranted(activity,a.permission))
            throw new IllegalArgumentException("unavailable action");
        if (TIVPLAY_PACKAGE.equals(e.activity.getPackageName()) && "share-code".equals(item.actionId)) {
            return new Intent(activity, ShareCodeActivity.class);
        }
        return new Intent(Intent.ACTION_VIEW).setComponent(target).putExtra("com.gentv.tv.home.ACTION_ID",item.actionId);
    }
    private void openContent(Intent intent,HomeContentModel.Item item,HomeContentRegistry.Extension e,HomeContentModel model){
        returnFocus.prepare(key,e.identity(),item.id,item.activity,item.actionId);
        ProductEvents.send(activity,"home_content_open","template",model.template);
        if(!host.openContent(intent))returnFocus.clear();
    }
    void leftWindow(){returnFocus.leftWindow();}
    private void scheduleExpiry(HomeContentModel model) {
        main.removeCallbacks(expiry);
        main.removeCallbacks(refresh);
        if(model==defaultGrid){
            expiresAt=Long.MAX_VALUE;
        }else{
            expiresAt=SystemClock.elapsedRealtime()+model.ttlSeconds*1000L;
            main.postDelayed(expiry,model.ttlSeconds*1000L);
            if(model.ttlSeconds>2)main.postDelayed(refresh,Math.max(1000,model.ttlSeconds*1000L-1000));
        }
    }

    private void show(HomeContentModel model,int token) {
        boolean wasFocused=inContent();
        String selected=wasFocused&&activity.getCurrentFocus().getTag() instanceof String?(String)activity.getCurrentFocus().getTag():null;
        View reusableGrid=snapshot!=null&&validAction(snapshot,extension)
                &&HomeContentModel.MEDIA_GRID.equals(snapshot.template)
                &&"public".equals(snapshot.privacy)&&"public".equals(model.privacy)?pane:null;
        snapshot=model;
        if (!isMusic(model)) scheduleExpiry(model);
        if(model.items.isEmpty()){boolean focused=inContent();clearPresentation(false);if(focused)host.returnToTile(key);host.contentEnded(key);return;}
        if (musicPanel != null && isMusic(model)) {
            musicPanel.setLabels(model.musicLabels, model.items.get(0).id);
            renderMusic();
            updateBackground(model, token);
            return;
        }
        if(outgoing!=null){outgoing.animate().cancel();content.removeView(outgoing);outgoing=null;}
        View previousPane=pane;
        boolean refreshing=previousPane!=null;
        if(!refreshing)ProductEvents.send(activity,"home_content_show","template",model.template);
        boolean channels=HomeContentModel.CHANNEL_PREVIEW.equals(model.template);
        if(channelPreview!=null){channelPreview.release();channelPreview=null;}
        movesDown.clear();topEdge.clear();topReturn=null;
        LinearLayout panel=new LinearLayout(activity);panel.setOrientation(LinearLayout.VERTICAL);
        panel.setClipChildren(false);panel.setClipToPadding(false);
        musicPanel = null;
        if (HomeContentModel.MUSIC_PLAYER.equals(model.template)) {
            HomeContentRegistry.Extension source = extension;
            musicPanel = new HomeMusicPanel(activity, availableHeight, model.musicLabels, new HomeMusicPanel.Actions() {
                @Override public void send(String action) { sendMusic(action); }
                @Override public void seek(int position) { sendMusicCommand("seek", position); }
                @Override public void load(String uri, ImageView target) {
                    HomeContentController.this.load(uri, target, false, false, generation, source);
                }
            });
            panel.addView(musicPanel, new LinearLayout.LayoutParams(-1, -1));
            musicPanel.setLabels(model.musicLabels, model.items.get(0).id);
            firstAction = musicPanel.target();
            topEdge.add(firstAction);
            renderMusic();
        }else if(channels){
            channelPreview=new HomeChannelPreview(activity, model, extension,
                    ()->validAction(model,extension), ()->host.returnToTile(key), host::topBar);
            panel.addView(channelPreview,new LinearLayout.LayoutParams(-1,-1));
            firstAction=channelPreview.initialFocus();
        }else if(HomeContentModel.MEDIA_GRID.equals(model.template)){
            firstAction=gridPanel(panel,model,token,reusableGrid);
        }else{
            boolean isSummary="summary".equals(model.template);
            boolean compactVideo = TIVPLAY_PACKAGE.equals(extension.activity.getPackageName());
            VideoHomeLayout videoLayout = compactVideo ? new VideoHomeLayout(root.getWidth(),
                    content.getLayoutParams().width, availableHeight, density, model.items.size()) : null;
            // Summary cards with glyphs (capability itemIcon) use a smaller type scale so the glyph leads.
            boolean glyphs=isSummary&&hasIcons(model);
            // Media rows sit 10dp inside the content area (header included) so a focused card's lift and ring fit:
            // the home container clips anything drawn outside the content area.
            int lift=compactVideo?videoLayout.inset:isSummary?0:dp(10);
            if(isSummary||compactVideo){
                panel.setContentDescription(extension.label);
            }else{
                // Media rows: the app name is a quiet eyebrow above a light, large snapshot title.
                TextView source=text(extension.label.toUpperCase(java.util.Locale.ROOT),12,0x8CFFFFFF,UiFont.get(activity,R.string.font_medium));
                source.setMaxLines(1);if(Build.VERSION.SDK_INT>=21)source.setLetterSpacing(0.18f);source.setPadding(lift,0,0,0);panel.addView(source);
            }
            TextView title=text(model.title,compactVideo?24:isSummary?(glyphs?24:30):26,isSummary?0xFCFFFFFF:Color.WHITE,
                    UiFont.get(activity,isSummary||compactVideo?R.string.font_regular:R.string.font_light));
            title.setMaxLines(compactVideo?1:2);
            if(compactVideo){title.setPadding(lift,0,lift,0);panel.addView(title);}
            else if(isSummary)panel.addView(title);
            else{title.setPadding(lift,0,0,0);LinearLayout.LayoutParams tlp=new LinearLayout.LayoutParams(-2,-2);tlp.topMargin=dp(2);panel.addView(title,tlp);}
            if(!compactVideo&&!model.subtitle.isEmpty()&&availableHeight>=dp(210)){
                TextView sub=text(model.subtitle,isSummary?13:14,isSummary?0xC2DCE8F6:0xffd4deea,
                        isSummary?UiFont.get(activity,R.string.font_regular):null);sub.setMaxLines(2);
                if(isSummary){LinearLayout.LayoutParams slp=new LinearLayout.LayoutParams(-2,-2);slp.topMargin=dp(3);panel.addView(sub,slp);}
                else{sub.setPadding(lift,0,0,0);panel.addView(sub);}
            }
            LinearLayout row=new LinearLayout(activity);row.setOrientation(LinearLayout.HORIZONTAL);row.setClipChildren(false);row.setClipToPadding(false);
            if(isSummary||compactVideo)row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(lift,dp(isSummary||compactVideo?16:14),lift,dp(isSummary||compactVideo?4:10));
            // Media rows scroll a focused card in with 36dp to spare, so its lift and ring stay on screen. (A fading
            // edge would give the same margin, but it clips the row to its bounds and cuts the first card's ring.)
            final int reveal=isSummary&&!compactVideo?0:dp(36);
            HorizontalScrollView shelf=new HorizontalScrollView(activity){
                @Override protected int computeScrollDeltaToGetChildRectOnScreen(Rect rect){
                    if(reveal==0)return super.computeScrollDeltaToGetChildRectOnScreen(rect);
                    Rect spaced=new Rect(rect);spaced.inset(-reveal,0);
                    return super.computeScrollDeltaToGetChildRectOnScreen(spaced);
                }
            };
            shelf.setClipChildren(false);shelf.setClipToPadding(false);
            shelf.setHorizontalScrollBarEnabled(false);shelf.setFillViewport(true);
            // A ScrollView takes focus itself by default; only action items inside it may. Otherwise
            // display-only content would swallow Up into an invisible target.
            shelf.setFocusable(false);
            shelf.addView(row,new HorizontalScrollView.LayoutParams(-2,-1));
            panel.addView(shelf,new LinearLayout.LayoutParams(-1,0,1));
            firstAction=null;List<View> actions=new ArrayList<>();
            int visibleCount=Math.min(3,model.items.size());
            int gap=compactVideo?videoLayout.gap:dp(isSummary?18:14);
            // A fourth media card peeks in at the edge so the row reads as scrollable.
            int peek=!isSummary&&model.items.size()>3?dp(40):0;
            int cardWidth=compactVideo?videoLayout.cardWidth:isSummary
                    ?Math.max(dp(120),(root.getWidth()-dp(112)-gap*(visibleCount-1))/visibleCount)
                    :Math.max(dp(120),(root.getWidth()-dp(112)-2*lift-gap*visibleCount-peek)/visibleCount);
            int index=0;
            for(HomeContentModel.Item item:model.items){
                FrameLayout frame=new FrameLayout(activity);frame.setClipChildren(true);
                int cardHeight=compactVideo?videoLayout.cardHeight:isSummary?-2:-1;
                LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(cardWidth,cardHeight);
                if(index<model.items.size()-1||(!isSummary&&!compactVideo))cp.setMarginEnd(gap);
                row.addView(frame,cp);
                // Text cards: every summary card, and media items without a cover (shortcuts), in the same style.
                boolean textCard=isSummary||item.image.isEmpty();
                boolean videoCover=compactVideo&&!item.image.isEmpty();
                ImageView glyph=!item.icon.isEmpty()&&textCard&&!videoCover?glyph(frame,item.icon,token):null;
                TextView sub=null;
                if(textCard||compactVideo){
                    boolean small=glyph!=null||glyphs;
                    frame.setBackground(summarySurface(false));
                    if(videoCover){
                        addCover(frame,item.image,token);
                        View shade=new View(activity);
                        shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                                new int[]{0xB8000000,0x60000000,0x30000000}));
                        frame.addView(shade,new FrameLayout.LayoutParams(-1,-1));
                    }
                    LinearLayout card=new LinearLayout(activity);card.setOrientation(LinearLayout.VERTICAL);
                    card.setGravity(Gravity.CENTER_VERTICAL);
                    int verticalPadding=dp(compactVideo?10:20);
                    card.setPadding(dp(24),verticalPadding,dp(24),verticalPadding);
                    if(isSummary&&!compactVideo)card.setMinimumHeight(dp(116));
                    frame.addView(card,new FrameLayout.LayoutParams(-1,isSummary&&!compactVideo?-2:-1));
                    int labelSize=small?26:36;
                    if(compactVideo)labelSize=Math.min(26,Math.max(14,(int)(cardHeight/density-24)/2));
                    TextView label=text(item.title,labelSize,0xFCFFFFFF,UiFont.get(activity,
                            compactVideo?R.string.font_regular:R.string.font_light));
                    label.setMaxLines(compactVideo?1:2);label.setIncludeFontPadding(false);
                    card.addView(label);
                    if(!item.subtitle.isEmpty()){
                        sub=text(item.subtitle,small||compactVideo?12:13,0xC4DCE9F8,UiFont.get(activity,R.string.font_regular));
                        sub.setMaxLines(compactVideo?1:2);
                        LinearLayout.LayoutParams slp=new LinearLayout.LayoutParams(-2,-2);slp.topMargin=dp(small||compactVideo?5:6);card.addView(sub,slp);
                    }
                    if(item.progress>=0)card.addView(progressLine(item.progress),progressParams(false));
                }else{
                    frame.setBackground(mediaSurface(false));
                    LinearLayout column=new LinearLayout(activity);column.setOrientation(LinearLayout.VERTICAL);
                    FrameLayout art=new FrameLayout(activity);
                    addCover(art,item.image,token);
                    if(item.progress>=0)art.addView(progressLine(item.progress),progressParams(true));
                    column.addView(art,new LinearLayout.LayoutParams(-1,0,1));
                    LinearLayout caption=new LinearLayout(activity);caption.setOrientation(LinearLayout.VERTICAL);
                    caption.setPadding(dp(14),dp(11),dp(14),dp(13));
                    TextView label=text(item.title,18,Color.WHITE,UiFont.get(activity,R.string.font_medium));label.setMaxLines(1);
                    caption.addView(label);
                    if(!item.subtitle.isEmpty()){
                        sub=text(item.subtitle,12,0x9EE2EAF6,UiFont.get(activity,R.string.font_regular));sub.setMaxLines(1);
                        LinearLayout.LayoutParams slp=new LinearLayout.LayoutParams(-2,-2);slp.topMargin=dp(3);caption.addView(sub,slp);
                    }
                    column.addView(caption,new LinearLayout.LayoutParams(-1,-2));
                    frame.addView(column,new FrameLayout.LayoutParams(-1,-1));
                }
                // Round the card's content (cover, glyph) with its surface.
                if(Build.VERSION.SDK_INT>=21)frame.setClipToOutline(true);
                if(compactVideo)frame.setForeground(ring(false));
                if(!item.activity.isEmpty()){
                    View target=frame;
                    final TextView caption=sub;final ImageView mark=glyph;final boolean text=textCard;
                    frame.setOnFocusChangeListener((v,f)->{
                        v.setBackground(text||compactVideo?summarySurface(f):mediaSurface(f));
                        ((FrameLayout)v).setForeground(f||compactVideo?ring(f):null);
                        if(mark!=null)mark.setAlpha(f?0.42f:0.28f);
                        if(caption!=null&&!text&&!compactVideo)caption.setTextColor(f?0xCCECF2FA:0x9EE2EAF6);
                        float scale=f&&!reduced?(isSummary||compactVideo?1.025f:1.04f):1f;
                        v.animate().scaleX(scale).scaleY(scale).setDuration(duration(180)).start();
                    });
                    target.setFocusable(true);target.setFocusableInTouchMode(true);target.setClickable(true);target.setTag(item.id);target.setId(View.generateViewId());target.setContentDescription(item.title+" · "+activity.getString(R.string.home_content_open));
                    target.setOnClickListener(v->{
                        HomeContentRegistry.Extension e=extension;
                        if(!validAction(model,e))return;
                        submit(()->{try{HomeContentRegistry.Extension now=HomeContentRegistry.find(activity,e.key());
                            if(now==null||!now.identity().equals(e.identity()))return;
                            Intent intent=action(item,now);main.post(()->{if(validAction(model,e))openContent(intent,item,e,model);});
                        }catch(Exception ignored){main.post(()->{if(current(token))stop(true);});}});
                    });
                    target.setOnKeyListener((v,code,event)->{
                        if(code==KeyEvent.KEYCODE_DPAD_DOWN||code==KeyEvent.KEYCODE_BACK||code==KeyEvent.KEYCODE_ESCAPE){if(event.getAction()==KeyEvent.ACTION_DOWN)host.returnToTile(key);return true;}
                        if(code==KeyEvent.KEYCODE_DPAD_UP){if(event.getAction()==KeyEvent.ACTION_DOWN)toTopBar(v);return true;}
                        return false;
                    });
                    actions.add(target);topEdge.add(target);if(firstAction==null)firstAction=target;
                }
                ++index;
            }
            boolean rtl=root.getLayoutDirection()==View.LAYOUT_DIRECTION_RTL||activity.getResources().getBoolean(R.bool.rtl_app_grid);
            row.setLayoutDirection(rtl?View.LAYOUT_DIRECTION_RTL:View.LAYOUT_DIRECTION_LTR);
            shelf.setLayoutDirection(rtl?View.LAYOUT_DIRECTION_RTL:View.LAYOUT_DIRECTION_LTR);
            for(int i=0;i<actions.size();i++){
                View b=actions.get(i);int left=rtl?Math.min(actions.size()-1,i+1):Math.max(0,i-1);int right=rtl?Math.max(0,i-1):Math.min(actions.size()-1,i+1);
                b.setNextFocusLeftId(actions.get(left).getId());b.setNextFocusRightId(actions.get(right).getId());
            }
        }
        pane=panel;content.addView(panel,new FrameLayout.LayoutParams(-1,-1));
        if(!refreshing&&!HomeContentModel.MEDIA_GRID.equals(model.template)){
            panel.setAlpha(0);panel.setTranslationX(reduced?0:dp(20)*direction);panel.setTranslationY(reduced||direction!=0?0:dp(20));
            panel.animate().alpha(1).translationX(0).translationY(0).setDuration(duration(280)).setInterpolator(new DecelerateInterpolator(2)).start();
        }
        host.contentVisible(true);
        if(wasFocused){View match=selected==null?null:panel.findViewWithTag(selected);if(match!=null)match.requestFocus();else if(firstAction!=null)firstAction.requestFocus();else host.returnToTile(key);}
        else {
            HomeContentReturnFocus.Selection selection=returnFocus.candidate(key,extension.identity(),
                    host.isSourceTileFocused(key),SystemClock.elapsedRealtime());
            View match=selection==null?null:panel.findViewWithTag(selection.id);
            if(match==null&&selection!=null&&!selection.action.isEmpty())for(HomeContentModel.Item item:model.items){
                if(selection.activity.equals(item.activity)&&selection.action.equals(item.actionId)){
                    match=panel.findViewWithTag(item.id);if(match!=null)break;
                }
            }
            if(match!=null&&match.isFocusable()&&match.requestFocus())returnFocus.clear();
        }
        // Transfer input focus before retiring its old parent. Otherwise the global focus observer
        // sees a transient null focus and would cancel a perfectly healthy foreground refresh.
        if(previousPane!=null){
            disable(previousPane);previousPane.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            previousPane.animate().cancel();content.removeView(previousPane);
        }
        pruneImages();
        updateBackground(model, token);
    }

    private void updateBackground(HomeContentModel model, int token) {
        if(model.background.isEmpty())fadeBackground();
        else if(!model.background.equals(backgroundKey)){fadeBackground();load(model.background,null,true,false,token,extension);}
    }

    private void presentMusic(int token) {
        if (!current(token) || SystemClock.elapsedRealtime() >= expiresAt) return;
        if (musicState == null || musicState.title.isEmpty()) {
            if (musicDefault != null) {
                if (snapshot != musicDefault) show(musicDefault, token);
                else renderMusic();
            } else if (pane != null) {
                boolean focused = inContent();
                clearPresentation(true);
                if (focused) host.returnToTile(key);
            }
        } else if (snapshot != musicSnapshot) {
            show(musicSnapshot, token);
        } else {
            renderMusic();
        }
    }

    private void renderMusic() {
        HomeMusicState state = musicState != null && !musicState.title.isEmpty() ? musicState : null;
        boolean starting = musicStartPending || musicState != null && "loading".equals(musicState.status);
        boolean unavailable = musicUnavailable || musicState != null && !musicState.notice.isEmpty();
        musicPanel.render(state, starting, unavailable);
    }

    private void sendMusic(String action) {
        if (musicPanel == null || !validAction(snapshot, extension)) return;
        if ("start".equals(action)) {
            musicUnavailable = false;
            if (musicSnapshot != null && provider != null) sendMusicStart();
            else {
                musicStartPending = true;
                renderMusic();
                if (connection == null) request(++generation);
            }
        } else {
            sendMusicCommand(action);
        }
    }

    private void sendMusicStart() {
        musicStartPending = false;
        sendMusicCommand("start");
    }

    private void sendMusicCommand(String action) {
        sendMusicCommand(action, -1);
    }

    private void sendMusicCommand(String action, int position) {
        Messenger remote = provider;
        int token = generation;
        if (remote == null || !current(token)) return;
        Message command = Message.obtain(null, MUSIC_COMMAND);
        command.arg1 = token;
        Bundle data = new Bundle();
        data.putString("action", action);
        if (position >= 0) data.putInt("position", position);
        command.setData(data);
        submit(() -> {
            try {
                remote.send(command);
            } catch (Exception failure) {
                main.post(() -> {
                    if (!current(token)) return;
                    musicUnavailable = true;
                    useDefaultAfterFailure(token);
                });
            }
        });
    }

    /**
     * {@code media_grid} (capability {@code mediaGrid}): up to four columns, centred with margins. Item 1 is a tall lead
     * card (about 4:5) with its title and subtitle at its top left; items 2–3 are two stacked 16:10 cards with optional cover captions;
     * items 4–9 are rows of up to two lists, three rows each, every row a small 16:10 thumbnail beside
     * its title and subtitle. Consecutive rows with the same {@code group} form one list headed by it (rows without a
     * group are simply taken three at a time). Slots stay where they are when items are missing; nothing stretches. Up/Down move within a
     * column (past its top to the top bar, past its bottom to the dock), Left/Right to the nearest item of the next
     * column. Entering from the dock lands on the lead card.
     */
    private View gridPanel(LinearLayout panel,HomeContentModel model,int token,View reusableGrid){
        int lift=dp(10),columnGap=dp(32),gap=dp(20);
        TextView source=text(extension.label.toUpperCase(java.util.Locale.ROOT),12,0x8CFFFFFF,UiFont.get(activity,R.string.font_medium));
        source.setMaxLines(1);if(Build.VERSION.SDK_INT>=21)source.setLetterSpacing(0.18f);panel.addView(source);
        TextView title=text(model.title,26,Color.WHITE,UiFont.get(activity,R.string.font_light));title.setMaxLines(1);
        LinearLayout.LayoutParams tlp=new LinearLayout.LayoutParams(-2,-2);tlp.topMargin=dp(2);panel.addView(title,tlp);
        if(!model.subtitle.isEmpty()&&availableHeight>=dp(460)){
            TextView sub=text(model.subtitle,14,0xffd4deea,null);sub.setMaxLines(1);panel.addView(sub);
        }
        int width=Math.max(dp(240),root.getWidth()-dp(112)-2*lift);
        int header=0;
        for(int i=0;i<panel.getChildCount();i++){View v=panel.getChildAt(i);
            v.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.AT_MOST),View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED));
            header+=v.getMeasuredHeight()+((LinearLayout.LayoutParams)v.getLayoutParams()).topMargin;}
        int top=dp(20);
        List<List<HomeContentModel.Item>> lists=gridLists(model.items);
        int columnsShown=Math.min(2,model.items.size())+lists.size(),gaps=Math.max(0,columnsShown-1)*columnGap;
        // At most 280 dp tall with room left below; everything scales from this height, never the gaps.
        int h=Math.max(dp(120),Math.min(dp(280),availableHeight-header-top-dp(16)));
        int leadW=h*4/5,cardH=(h-gap)/2,cardW=cardH*16/10,listW=Math.max(dp(200),h*4/5);
        int total=leadW+(model.items.size()>1?cardW:0)+lists.size()*listW+gaps;
        if(total>width){float f=(width-gaps)/(float)(total-gaps);h=(int)(h*f);
            leadW=h*4/5;cardH=(h-gap)/2;cardW=cardH*16/10;listW=h*4/5;total=leadW+(model.items.size()>1?cardW:0)+lists.size()*listW+gaps;}
        int side=lift+Math.max(0,(width-total)/2);
        for(int i=0;i<panel.getChildCount();i++)panel.getChildAt(i).setPadding(side,0,0,0);
        boolean rtl=root.getLayoutDirection()==View.LAYOUT_DIRECTION_RTL||activity.getResources().getBoolean(R.bool.rtl_app_grid);
        LinearLayout row=new LinearLayout(activity);row.setOrientation(LinearLayout.HORIZONTAL);
        row.setClipChildren(false);row.setClipToPadding(false);row.setPadding(side,top,side,0);
        row.setLayoutDirection(rtl?View.LAYOUT_DIRECTION_RTL:View.LAYOUT_DIRECTION_LTR);
        panel.addView(row,new LinearLayout.LayoutParams(-1,0,1));
        List<List<View>> columns=new ArrayList<>();
        for(int i=0;i<2+lists.size();i++)columns.add(new ArrayList<>());
        List<HomeContentModel.Item> items=model.items;
        // Lead.
        if(!items.isEmpty()){
            FrameLayout lead=coverCard(items.get(0),true,token,reusableGrid);
            row.addView(lead,new LinearLayout.LayoutParams(leadW,h));
            if(!items.get(0).activity.isEmpty()){gridAction(lead,items.get(0),model,1.04f,token,false);columns.get(0).add(lead);}
        }
        // Middle stack.
        if(items.size()>1){
            LinearLayout stack=new LinearLayout(activity);stack.setOrientation(LinearLayout.VERTICAL);
            stack.setClipChildren(false);stack.setClipToPadding(false);
            for(int i=1;i<Math.min(3,items.size());i++){
                FrameLayout card=coverCard(items.get(i),false,token,reusableGrid);
                LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(cardW,cardH);if(i>1)lp.topMargin=gap;
                stack.addView(card,lp);
                if(!items.get(i).activity.isEmpty()){gridAction(card,items.get(i),model,1.05f,token,false);columns.get(1).add(card);}
            }
            LinearLayout.LayoutParams sp=new LinearLayout.LayoutParams(cardW,h);sp.setMarginStart(columnGap);row.addView(stack,sp);
        }
        // Lists.
        for(int l=0;l<lists.size();l++){
            List<HomeContentModel.Item> rows=lists.get(l);
            LinearLayout list=new LinearLayout(activity);list.setOrientation(LinearLayout.VERTICAL);
            list.setClipChildren(false);
            String heading=rows.get(0).group;int headingH=0;
            if(!heading.isEmpty()){
                TextView head=text(heading,15,0xE6FFFFFF,UiFont.get(activity,R.string.font_medium));head.setMaxLines(1);
                head.setPadding(dp(12),dp(1),dp(12),dp(8));head.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
                head.measure(View.MeasureSpec.makeMeasureSpec(listW,View.MeasureSpec.AT_MOST),View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED));
                headingH=head.getMeasuredHeight();list.addView(head);
            }
            int rowGap=dp(8);
            int rowH=Math.max(1,(h-headingH-2*rowGap)/3);
            for(HomeContentModel.Item item:rows){
                FrameLayout line=listRow(item,rowH,token,reusableGrid);
                LinearLayout.LayoutParams lineParams=new LinearLayout.LayoutParams(-1,rowH);
                if(list.getChildCount()>(headingH==0?0:1))lineParams.topMargin=rowGap;
                list.addView(line,lineParams);
                if(!item.activity.isEmpty()){gridAction(line,item,model,1f,token,true);columns.get(2+l).add(line);}
            }
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(listW,h);lp.setMarginStart(columnGap);row.addView(list,lp);
        }
        linkColumns(columns,rtl);
        for(List<View> column:columns){for(int i=0;i+1<column.size();i++)movesDown.add(column.get(i));if(!column.isEmpty())topEdge.add(column.get(0));}
        for(List<View> column:columns)if(!column.isEmpty())return column.get(0);
        return null;
    }
    /** Items 4–9 as lists of at most three: a new list starts at a change of {@code group} or after three rows; two at most. */
    private static List<List<HomeContentModel.Item>> gridLists(List<HomeContentModel.Item> items){
        List<List<HomeContentModel.Item>> lists=new ArrayList<>();
        for(int i=3;i<items.size();i++){
            HomeContentModel.Item item=items.get(i);
            List<HomeContentModel.Item> last=lists.isEmpty()?null:lists.get(lists.size()-1);
            if(last==null||last.size()==3||!last.get(0).group.equals(item.group)){
                if(lists.size()==2)break;
                last=new ArrayList<>();lists.add(last);
            }
            last.add(item);
        }
        return lists;
    }
    /** The lead has text at the top; stacked covers can opt into a caption. */
    private FrameLayout coverCard(HomeContentModel.Item item,boolean lead,int token,View reusableGrid){
        FrameLayout frame=new FrameLayout(activity);frame.setClipChildren(true);
        boolean cover=!item.image.isEmpty();
        frame.setBackground(cover ? mediaSurface(false) : gridTextSurface(false));
        if(cover){
            ImageView art=new ImageView(activity);art.setScaleType(ImageView.ScaleType.CENTER_CROP);
            art.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            frame.addView(art,new FrameLayout.LayoutParams(-1,-1));
            loadGridCover(item,art,lead,token,reusableGrid);
        }
        if(cover&&lead){
            View shade=new View(activity);
            shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,new int[]{0x59000000,0x14000000,0x00000000}));
            frame.addView(shade,new FrameLayout.LayoutParams(-1,-1));
        }
        if(cover&&!lead&&item.showCaption){
            LinearLayout caption=new LinearLayout(activity);caption.setOrientation(LinearLayout.VERTICAL);
            caption.setPadding(dp(15),dp(18),dp(15),dp(12));
            caption.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{0x00060910,0xD9060910}));
            TextView label=text(item.title,18,Color.WHITE,UiFont.get(activity,R.string.font_medium));
            label.setMaxLines(1);label.setEllipsize(android.text.TextUtils.TruncateAt.END);caption.addView(label);
            if(!item.subtitle.isEmpty()){
                TextView sub=text(item.subtitle,13,0xE6FFFFFF,UiFont.get(activity,R.string.font_regular));
                sub.setMaxLines(1);sub.setEllipsize(android.text.TextUtils.TruncateAt.END);caption.addView(sub);
            }
            frame.addView(caption,new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM));
        }else if(!cover||lead){
            LinearLayout caption=new LinearLayout(activity);caption.setOrientation(LinearLayout.VERTICAL);
            caption.setGravity(cover?Gravity.TOP|Gravity.START:Gravity.CENTER_VERTICAL|Gravity.START);
            caption.setPadding(dp(22),dp(20),dp(22),dp(20));
            TextView label=text(item.title,lead?24:18,Color.WHITE,UiFont.get(activity,R.string.font_regular));
            label.setMaxLines(2);label.setIncludeFontPadding(false);caption.addView(label);
            if(!item.subtitle.isEmpty()){
                TextView sub=text(item.subtitle,13,0xE6FFFFFF,UiFont.get(activity,R.string.font_regular));sub.setMaxLines(1);
                LinearLayout.LayoutParams slp=new LinearLayout.LayoutParams(-2,-2);slp.topMargin=dp(8);caption.addView(sub,slp);
            }
            if(item.progress>=0)caption.addView(progressLine(item.progress),progressParams(false));
            frame.addView(caption,new FrameLayout.LayoutParams(-1,-1));
        }
        if(Build.VERSION.SDK_INT>=21)frame.setClipToOutline(true);
        return frame;
    }
    /** A list row: small 16:10 thumbnail (when the item has a cover) beside one line of title and one of subtitle. */
    private FrameLayout listRow(HomeContentModel.Item item,int rowH,int token,View reusableGrid){
        FrameLayout frame=new FrameLayout(activity);
        frame.setBackground(rowSurface(false));
        LinearLayout line=new LinearLayout(activity);line.setOrientation(LinearLayout.HORIZONTAL);line.setGravity(Gravity.CENTER_VERTICAL);
        int pad=dp(8);line.setPadding(dp(10),pad,dp(10),pad);
        if(item.imageAsBackground && !item.image.isEmpty()){
            if(Build.VERSION.SDK_INT>=21)frame.setClipToOutline(true);
            ImageView art=new ImageView(activity);
            art.setScaleType(ImageView.ScaleType.CENTER_CROP);
            art.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            frame.addView(art,new FrameLayout.LayoutParams(-1,-1));
            loadGridCover(item,art,false,token,reusableGrid);
            View shade=new View(activity);
            GradientDrawable.Orientation fade=root.getLayoutDirection()==View.LAYOUT_DIRECTION_RTL
                    ?GradientDrawable.Orientation.RIGHT_LEFT:GradientDrawable.Orientation.LEFT_RIGHT;
            shade.setBackground(new GradientDrawable(fade,new int[]{0x9608111D,0x2008111D,0x0008111D}));
            frame.addView(shade,new FrameLayout.LayoutParams(-1,-1));
            line.setPaddingRelative(dp(14),pad,dp(14),pad);
        }else if(!item.image.isEmpty()){
            int th=Math.max(1,Math.min(rowH-2*pad,dp(50))),tw=th*16/10;
            FrameLayout thumb=new FrameLayout(activity);thumb.setBackground(mediaSurface(false));
            ImageView art=new ImageView(activity);art.setScaleType(ImageView.ScaleType.CENTER_CROP);
            art.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            thumb.addView(art,new FrameLayout.LayoutParams(-1,-1));
            loadGridCover(item,art,false,token,reusableGrid);
            if(Build.VERSION.SDK_INT>=21){thumb.setOutlineProvider(new android.view.ViewOutlineProvider(){
                @Override public void getOutline(View v,android.graphics.Outline o){o.setRoundRect(0,0,v.getWidth(),v.getHeight(),dp(10));}});
                thumb.setClipToOutline(true);}
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(tw,th);lp.setMarginEnd(dp(12));line.addView(thumb,lp);
        }else if(!item.icon.isEmpty()){
            ImageView glyph=new ImageView(activity);
            glyph.setScaleType(ImageView.ScaleType.FIT_CENTER);
            glyph.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(24),dp(24));
            lp.setMarginEnd(dp(12));
            line.addView(glyph,lp);
            load(item.icon,glyph,false,true,token,extension);
        }
        LinearLayout text=new LinearLayout(activity);text.setOrientation(LinearLayout.VERTICAL);
        TextView name=text(item.title,15,Color.WHITE,UiFont.get(activity,R.string.font_medium));name.setMaxLines(1);text.addView(name);
        if(!item.subtitle.isEmpty()){
            TextView sub=text(item.subtitle,12,0xC4DCE9F8,UiFont.get(activity,R.string.font_regular));sub.setMaxLines(1);
            LinearLayout.LayoutParams slp=new LinearLayout.LayoutParams(-2,-2);slp.topMargin=dp(4);text.addView(sub,slp);
        }
        line.addView(text,new LinearLayout.LayoutParams(0,-2,1));
        frame.addView(line,new FrameLayout.LayoutParams(-1,-1));
        return frame;
    }
    private GradientDrawable gridTextSurface(boolean focused) {
        int[] colors = focused ? new int[]{0xE523344C, 0xF00B1524} : new int[]{0xD9121D30, 0xED080F1D};
        GradientDrawable surface = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, colors);
        surface.setCornerRadius(dp(20));
        return surface;
    }
    private GradientDrawable rowSurface(boolean focused) {
        GradientDrawable surface = new GradientDrawable();
        surface.setColor(0xFF151F30);
        if (focused) surface.setStroke(dp(1.5f), 0xE0FFFFFF);
        surface.setCornerRadius(dp(12));
        return surface;
    }
    private void gridAction(FrameLayout frame,HomeContentModel.Item item,HomeContentModel model,float focusScale,int token,boolean row){
        boolean text=item.image.isEmpty();
        frame.setOnFocusChangeListener((v,f)->{
            if (row) {
                v.setBackground(rowSurface(f));
                if (item.imageAsBackground && !item.image.isEmpty()) {
                    GradientDrawable outline = rowSurface(f);
                    outline.setColor(Color.TRANSPARENT);
                    ((FrameLayout)v).setForeground(f ? outline : null);
                }
                return;
            }
            v.setBackground(text ? gridTextSurface(f) : mediaSurface(f));
            ((FrameLayout)v).setForeground(f?ring(true):null);
            float scale=f&&!reduced?focusScale:1f;
            v.animate().scaleX(scale).scaleY(scale).setDuration(duration(180)).start();
        });
        frame.setFocusable(true);frame.setFocusableInTouchMode(true);frame.setClickable(true);frame.setTag(item.id);
        frame.setId(View.generateViewId());frame.setContentDescription(item.title+" · "+activity.getString(R.string.home_content_open));
        frame.setOnClickListener(v->{
            HomeContentRegistry.Extension e=extension;
            if(!validAction(model,e))return;
            submit(()->{try{HomeContentRegistry.Extension now=HomeContentRegistry.find(activity,e.key());
                if(now==null||!now.identity().equals(e.identity()))return;
                Intent intent=action(item,now);main.post(()->{if(validAction(model,e))openContent(intent,item,e,model);});
            }catch(Exception ignored){main.post(()->{if(current(token))stop(true);});}});
        });
    }
    /** Up/Down within a column (top bar above, dock below); Left/Right to the nearest item of the next non-empty column. */
    private void linkColumns(List<List<View>> columns,boolean rtl){
        for(int c=0;c<columns.size();c++){
            List<View> column=columns.get(c);
            for(int i=0;i<column.size();i++){
                final int col=c,at=i;
                column.get(i).setOnKeyListener((v,code,event)->{
                    boolean press=event.getAction()==KeyEvent.ACTION_DOWN;
                    switch(code){
                        case KeyEvent.KEYCODE_BACK: case KeyEvent.KEYCODE_ESCAPE:
                            if(press)host.returnToTile(key);return true;
                        case KeyEvent.KEYCODE_DPAD_UP:
                            if(press){if(at>0)column.get(at-1).requestFocus();else toTopBar(v);}return true;
                        case KeyEvent.KEYCODE_DPAD_DOWN:
                            if(press){if(at<column.size()-1)column.get(at+1).requestFocus();else host.returnToTile(key);}return true;
                        case KeyEvent.KEYCODE_DPAD_LEFT: case KeyEvent.KEYCODE_DPAD_RIGHT:
                            if(press){int step=(code==KeyEvent.KEYCODE_DPAD_RIGHT)!=rtl?1:-1;
                                for(int n=col+step;n>=0&&n<columns.size();n+=step)
                                    if(!columns.get(n).isEmpty()){nearestY(v,columns.get(n)).requestFocus();break;}}
                            return true;
                        default: return false;
                    }
                });
            }
        }
    }
    /** The candidate level with {@code from}; near-ties (within 24 dp) go to the upper one, the reading order. */
    private View nearestY(View from,List<View> candidates){
        float y=centerY(from);View best=candidates.get(0);float distance=Math.abs(centerY(best)-y);
        for(View c:candidates){float d=Math.abs(centerY(c)-y);if(d<distance-dp(24)){distance=d;best=c;}}
        return best;
    }
    private static float centerY(View v){int[] at=new int[2];v.getLocationInWindow(at);return at[1]+v.getHeight()*v.getScaleY()/2f;}
    private boolean validAction(HomeContentModel displayed,HomeContentRegistry.Extension source){
        // A background refresh changes the request token, not the validity of the still-visible snapshot.
        return !disposed&&displayed!=null&&source!=null&&extension==source&&snapshot==displayed&&key!=null
                &&host.allowedNow()&&SystemClock.elapsedRealtime()<expiresAt&&HomeContentRegistry.allowed(activity,source);
    }
    private TextView text(String value,int size,int color,Typeface font){TextView t=new TextView(activity);t.setText(value);t.setTextSize(size);t.setTextColor(color);t.setTypeface(font!=null?font:Typeface.create("sans-serif",Typeface.NORMAL));t.setEllipsize(TextUtils.TruncateAt.END);t.setShadowLayer(dp(3),0,dp(1),0x99000000);return t;}
    /** Text-card glass. The focus ring sits in the foreground above images and text. */
    private GradientDrawable summarySurface(boolean focused){GradientDrawable d=new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,focused?new int[]{0x70263D5E,0x441B2D48,0x1C111E32}:new int[]{0x46101E34,0x220D182B,0x06091220});d.setCornerRadius(dp(20));return d;}
    /** Media-card glass behind the cover and caption. */
    private GradientDrawable mediaSurface(boolean focused){GradientDrawable d=new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,focused?new int[]{0xB82A3C5C,0xC21A263C}:new int[]{0x9E1A2234,0xB30E131F});d.setCornerRadius(dp(20));return d;}
    /** Focus ring drawn over the card, so neither the cover nor a glyph hides it. */
    private GradientDrawable ring(boolean focused){GradientDrawable d=new GradientDrawable();d.setColor(Color.TRANSPARENT);d.setCornerRadius(dp(20));d.setStroke(dp(focused?1.5f:1),focused?0xE0FFFFFF:0x1FFFFFFF);return d;}
    private void addCover(FrameLayout frame, String uri, int token) {
        ImageView cover = new ImageView(activity);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        frame.addView(cover, new FrameLayout.LayoutParams(-1,-1));
        load(uri,cover,false,false,token,extension);
    }
    private void loadGridCover(HomeContentModel.Item item,ImageView view,boolean lead,int token,View reusableGrid){
        // Keep decoded public covers across foreground refreshes. A new image URI triggers a new read.
        android.util.Pair<String,String> coverKey=android.util.Pair.create(item.id,item.image);
        String fallback="";
        if(defaultGrid!=null&&item.image.startsWith("content://")){
            for(HomeContentModel.Item local:defaultGrid.items){
                if(local.id.equals(item.id)){fallback=local.image;break;}
            }
        }
        if(reusableGrid!=null){
            ImageView previous=reusableGrid.findViewWithTag(coverKey);
            if(previous!=null&&previous.getDrawable() instanceof android.graphics.drawable.BitmapDrawable){
                view.setImageBitmap(((android.graphics.drawable.BitmapDrawable)previous.getDrawable()).getBitmap());
                view.setTag(coverKey);
                return;
            }
            if(!fallback.isEmpty()){
                android.util.Pair<String,String> fallbackKey=android.util.Pair.create(item.id,fallback);
                previous=reusableGrid.findViewWithTag(fallbackKey);
                if(previous!=null&&previous.getDrawable() instanceof android.graphics.drawable.BitmapDrawable){
                    view.setImageBitmap(((android.graphics.drawable.BitmapDrawable)previous.getDrawable()).getBitmap());
                    view.setTag(fallbackKey);
                }
            }
        }
        load(item.image,view,false,false,lead,token,extension,fallback,coverKey);
    }
    private static boolean hasIcons(HomeContentModel model){for(HomeContentModel.Item item:model.items)if(!item.icon.isEmpty())return true;return false;}
    /** The item's glyph drawn large at the card's right edge, about a third of it cut off, fading out to the left. */
    private ImageView glyph(FrameLayout frame,String uri,int token){
        ImageView v=new ImageView(activity);v.setScaleType(ImageView.ScaleType.FIT_CENTER);
        v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        v.setColorFilter(new android.graphics.PorterDuffColorFilter(Color.WHITE,android.graphics.PorterDuff.Mode.SRC_IN));
        v.setAlpha(0.28f);v.setTranslationY(dp(6));
        FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(dp(150),dp(150),Gravity.END|Gravity.CENTER_VERTICAL);
        lp.setMarginEnd(-dp(48));
        frame.addView(v,lp);
        load(uri,v,false,true,token,extension);
        return v;
    }
    /** A 3dp line: white fill over a faint track. */
    private View progressLine(double progress){
        LinearLayout bar=new LinearLayout(activity);bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        GradientDrawable track=new GradientDrawable();track.setColor(0x3DFFFFFF);track.setCornerRadius(dp(1.5f));bar.setBackground(track);
        float done=(float)Math.max(0,Math.min(1,progress));
        View fill=new View(activity);GradientDrawable f=new GradientDrawable();f.setColor(Color.WHITE);f.setCornerRadius(dp(1.5f));fill.setBackground(f);
        bar.addView(fill,new LinearLayout.LayoutParams(0,-1,done));
        bar.addView(new View(activity),new LinearLayout.LayoutParams(0,-1,1-done));
        return bar;
    }
    private ViewGroup.LayoutParams progressParams(boolean onCover){
        if(onCover){FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(-1,dp(3),Gravity.BOTTOM);lp.setMargins(dp(12),0,dp(12),dp(9));return lp;}
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,dp(3));lp.topMargin=dp(10);return lp;
    }
    /** Glyphs fade in from the left over their first third, so they never sit hard against the title. */
    private static Bitmap fadeLeft(Bitmap source){
        Bitmap out=source.isMutable()?source:source.copy(Bitmap.Config.ARGB_8888,true);
        if(out==null)return source;
        if(out!=source)source.recycle();
        android.graphics.Paint paint=new android.graphics.Paint();
        paint.setShader(new android.graphics.LinearGradient(0,0,out.getWidth()*0.34f,0,0x00000000,0xFF000000,android.graphics.Shader.TileMode.CLAMP));
        paint.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN));
        new android.graphics.Canvas(out).drawRect(0,0,out.getWidth(),out.getHeight(),paint);
        return out;
    }
    private void disable(View v){v.setFocusable(false);v.setEnabled(false);if(v instanceof ViewGroup)for(int i=0;i<((ViewGroup)v).getChildCount();i++)disable(((ViewGroup)v).getChildAt(i));}
    private void load(String value,ImageView view,boolean background,boolean icon,int token,HomeContentRegistry.Extension e){
        load(value,view,background,icon,false,token,e);
    }
    /** {@code lead}: the media-grid lead cover (a tall card), decoded within 600 × 600 instead of 480 × 300. */
    private void load(String value,ImageView view,boolean background,boolean icon,boolean lead,int token,HomeContentRegistry.Extension e){
        load(value,view,background,icon,lead,token,e,"",null);
    }
    private void load(String value,ImageView view,boolean background,boolean icon,boolean lead,int token,HomeContentRegistry.Extension e,String fallback,Object decodedTag){
        acceptingImages=true;
        boolean musicBackground = background && isMusic(snapshot);
        boolean musicCover = musicPanel != null && musicPanel.expectsCover(view, value);
        android.os.CancellationSignal signal=new android.os.CancellationSignal();signals.add(signal);
        long deadline=SystemClock.elapsedRealtime()+2000;
        submitTo(imageWorkers,()->{
            Bitmap bitmap=null;
            try {
                Uri uri=validateImage(value,e);
                if(uri==null)return;
                byte[] bytes;
                try(AssetFileDescriptor file=CompatApi.openAsset(activity,uri,signal)){
                    if(file==null||file.getLength()>IMAGE_BYTES)throw new IllegalArgumentException("image bytes");
                    try(InputStream input=file.createInputStream();ByteArrayOutputStream out=new ByteArrayOutputStream()){
                        byte[] buffer=new byte[8192];int read,total=0;
                        while((read=input.read(buffer))!=-1){if(signal.isCanceled()||(total+=read)>IMAGE_BYTES||SystemClock.elapsedRealtime()>deadline)throw new IllegalArgumentException("image limit");out.write(buffer,0,read);}bytes=out.toByteArray();
                    }
                }
                BitmapFactory.Options bounds=new BitmapFactory.Options();bounds.inJustDecodeBounds=true;BitmapFactory.decodeByteArray(bytes,0,bytes.length,bounds);
                if(bounds.outWidth<=0||bounds.outHeight<=0||bounds.outWidth>8192||bounds.outHeight>8192)throw new IllegalArgumentException("dimensions");
                BitmapFactory.Options decode=new BitmapFactory.Options();decode.inSampleSize=1;
                int maxW=musicBackground?1920:musicCover?720:background?1280:icon?320:lead?600:480;
                int maxH=musicBackground?1080:musicCover?720:background?720:icon?320:lead?600:300;
                while((bounds.outWidth/decode.inSampleSize)>maxW||(bounds.outHeight/decode.inSampleSize)>maxH)decode.inSampleSize*=2;
                decode.inPreferredConfig=icon||musicBackground||musicCover?Bitmap.Config.ARGB_8888:Bitmap.Config.RGB_565;
                bitmap=BitmapFactory.decodeByteArray(bytes,0,bytes.length,decode);
                if(icon&&bitmap!=null)bitmap=fadeLeft(bitmap);
            }catch(Exception|LinkageError invalid){/* A bad optional image never invalidates text. */}
            Bitmap result=bitmap;
            main.post(()->{
                signals.remove(signal);
                boolean currentMusicCover = musicCover && musicPanel != null && musicPanel.expectsCover(view, value);
                if(result==null){
                    if (currentMusicCover && current(token) && extension == e && acceptingImages) {
                        view.setImageDrawable(null);
                        pruneImages();
                    }
                    if(!fallback.isEmpty()&&view.getDrawable()==null&&current(token)&&extension==e&&acceptingImages){
                        load(fallback,view,false,false,lead,token,e);
                    }
                    return;
                }
                if(!current(token)||extension!=e||!acceptingImages||musicCover&&!currentMusicCover
                        ||musicBackground&&(!isMusic(snapshot)||!value.equals(snapshot.background)||value.equals(backgroundKey))
                        ||SystemClock.elapsedRealtime()>deadline
                        ||SystemClock.elapsedRealtime()>=expiresAt||imageBytes+CompatApi.allocationBytes(result)>12L*1024*1024){result.recycle();return;}
                images.add(result);imageBytes+=CompatApi.allocationBytes(result);
                if(background){backgroundKey=value;showBackground(result);}else if(view.getParent()!=null){
                    view.setImageBitmap(result);
                    if(decodedTag!=null)view.setTag(decodedTag);
                    pruneImages();
                }
            });
        });
        main.postDelayed(()->{signals.remove(signal);cancelSignal(signal);},2000);
    }
    private void showBackground(Bitmap bitmap){
        // Only old + new: interrupted transitions never accumulate full-screen layers.
        while(backgrounds.getChildCount()>1)removeImage((ImageView)backgrounds.getChildAt(0));
        ImageView old=backgrounds.getChildCount()==0?null:(ImageView)backgrounds.getChildAt(0);
        if(old!=null){old.animate().cancel();old.animate().alpha(0).setDuration(duration(700)).withEndAction(()->removeImage(old)).start();}
        ImageView next=new ImageView(activity);next.setScaleType(ImageView.ScaleType.CENTER_CROP);next.setImageBitmap(bitmap);
        next.setColorFilter(snapshot != null && HomeContentModel.MUSIC_PLAYER.equals(snapshot.template) ? 0x24000000 : 0x55000000);
        next.setAlpha(0f);
        backgrounds.addView(next,new FrameLayout.LayoutParams(-1,-1));next.animate().alpha(1).setDuration(duration(700)).start();
    }
    private void removeImage(ImageView image){image.animate().cancel();image.setImageDrawable(null);backgrounds.removeView(image);main.post(this::pruneImages);}
    private void fadeBackground(){backgroundKey=null;for(int i=0;i<backgrounds.getChildCount();i++){ImageView v=(ImageView)backgrounds.getChildAt(i);v.animate().cancel();v.animate().alpha(0).setDuration(duration(700)).withEndAction(()->removeImage(v)).start();}}
    private void disconnect(){if(connection!=null){try{activity.unbindService(connection);}catch(RuntimeException ignored){}connection=null;}reply=null;provider=null;}
    private void cancelSignal(android.os.CancellationSignal signal){
        // Cancellation may call a remote provider; never perform it on the UI thread.
        try{cancellations.execute(()->{try{signal.cancel();}catch(RuntimeException ignored){}});}catch(java.util.concurrent.RejectedExecutionException ignored){}
    }
    private void submit(Runnable task){submitTo(workers,task);}
    private void submitTo(ThreadPoolExecutor executor,Runnable task){
        jobs.removeIf(Future::isDone);
        try{jobs.add(executor.submit(task));}catch(java.util.concurrent.RejectedExecutionException busy){/* Bounded timeout recovers. */}
    }
    private void clearPresentation(boolean immediate){
        if(channelPreview!=null){channelPreview.release();channelPreview=null;}
        firstAction=null;snapshot=null;acceptingImages=false;movesDown.clear();topEdge.clear();topReturn=null;
        musicPanel = null;
        // Only a pane that was shown may hand the shelf back. Every focus move stops the previous session, and a
        // spurious "hidden" here cancels the dock title's fade-out before it swaps in the newly focused app's name.
        boolean shown=pane!=null;
        if(outgoing!=null){outgoing.animate().cancel();content.removeView(outgoing);outgoing=null;}
        if(pane!=null){View old=pane;pane=null;disable(old);old.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            old.animate().cancel();if(immediate)content.removeView(old);else{outgoing=old;old.animate().alpha(0).translationX(reduced?0:-dp(20)*direction).translationY(reduced||direction!=0?0:dp(16)).setDuration(duration(180)).withEndAction(()->{content.removeView(old);if(outgoing==old)outgoing=null;}).start();}}
        if(immediate){for(int i=backgrounds.getChildCount()-1;i>=0;i--)removeImage((ImageView)backgrounds.getChildAt(i));}else fadeBackground();
        if(shown)host.contentVisible(false);
        // Bitmaps may still be referenced by an outgoing frame. Drop ownership; Android frees them once views retire.
        images.clear();imageBytes=0;
    }
    void stop(boolean immediate){end(immediate,true);}
    private void end(boolean immediate,boolean notify){
        boolean focused=inContent();String previousKey=key;
        ++generation;main.removeCallbacksAndMessages(null);disconnect();
        for(Future<?> job:jobs)job.cancel(true);jobs.clear();workers.purge();imageWorkers.purge();
        for(android.os.CancellationSignal s:new ArrayList<>(signals))cancelSignal(s);signals.clear();
        clearPresentation(immediate);extension=null;defaultGrid=null;key=null;received=false;retried=false;
        musicDefault = null; musicSnapshot = null; musicState = null;
        musicStartPending = false; musicUnavailable = false;
        if(focused)host.returnToTile(previousKey);
        if(notify&&previousKey!=null)host.contentEnded(previousKey);
    }
    private void pruneImages(){
        // Only live view bitmaps count as retained. Foreground refresh must not accumulate old snapshots.
        java.util.Set<Bitmap> live=java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        collectImages(content,live);collectImages(backgrounds,live);images.retainAll(live);
        imageBytes=0;for(Bitmap bitmap:images)imageBytes+=CompatApi.allocationBytes(bitmap);
    }
    private void collectImages(View view,java.util.Set<Bitmap> live){
        if(view instanceof ImageView){android.graphics.drawable.Drawable drawable=((ImageView)view).getDrawable();
            if(drawable instanceof android.graphics.drawable.BitmapDrawable)live.add(((android.graphics.drawable.BitmapDrawable)drawable).getBitmap());}
        else if(view instanceof ViewGroup)for(int i=0;i<((ViewGroup)view).getChildCount();i++)collectImages(((ViewGroup)view).getChildAt(i),live);
    }
    void trimImages(){
        acceptingImages=false;
        if (musicPanel != null) musicPanel.forgetCover();
        for(android.os.CancellationSignal signal:new ArrayList<>(signals))cancelSignal(signal);signals.clear();
        clearImages(content);
        for(int i=backgrounds.getChildCount()-1;i>=0;i--)removeImage((ImageView)backgrounds.getChildAt(i));
        backgroundKey=null;images.clear();imageBytes=0;
    }
    private void clearImages(View view){
        if(view instanceof ImageView)((ImageView)view).setImageDrawable(null);
        else if(view instanceof ViewGroup)for(int i=0;i<((ViewGroup)view).getChildCount();i++)clearImages(((ViewGroup)view).getChildAt(i));
    }
    void close(){stop(true);disposed=true;root.removeView(content);root.removeView(backgrounds);}
}
