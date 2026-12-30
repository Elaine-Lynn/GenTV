package com.gentv.tv;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Surface;
import android.graphics.SurfaceTexture;
import android.view.TextureView;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.InputStream;
import java.io.File;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import com.google.android.exoplayer2.ExoPlayer;
import com.google.android.exoplayer2.DefaultLoadControl;
import com.google.android.exoplayer2.MediaItem;
import com.google.android.exoplayer2.PlaybackException;
import com.google.android.exoplayer2.Player;
import com.google.android.exoplayer2.video.VideoSize;

/** Silent fullscreen aerial playback, allocated only by the screensaver. */
final class AerialPlayer implements TextureView.SurfaceTextureListener {
    private final TextureView video;
    private Surface surface;
    private static String lastPlayedUrl;
    private final View fallback;
    private final FrameLayout root;
    private final Handler handler = new Handler(Looper.getMainLooper());
    interface Listener {
        void onFrame(AerialCaptions captions, int positionMs);
        void onPosition(int positionMs);
    }
    private static final class Film {
        final String url;
        final AerialCaptions captions;
        Film(String url, AerialCaptions captions) { this.url = url; this.captions = captions; }
    }
    private final List<Film> videos = new ArrayList<>();
    private final List<Film> round = new ArrayList<>();
    private final AerialCache cache;
    private final PageWorker downloads = new PageWorker(Executors.newSingleThreadExecutor());
    private AtomicBoolean cancelled = new AtomicBoolean(true);
    private final java.util.Set<Film> badFilms = new java.util.HashSet<>();
    private Film currentFilm, lastFilm;
    private int downloadFailures;
    private boolean downloading;
    private final Runnable downloadRetry = this::warmCache;
    private Listener listener;
    private final Runnable progress = this::reportProgress;
    void setListener(Listener listener) { this.listener = listener; }
    private ExoPlayer player;
    private File playingFile;
    private boolean cacheReady;
    private boolean active, closed, prepared, firstFrameRendered;
    private int failures, videoWidth, videoHeight;
    private final Runnable retry = this::play;
    private final Runnable timeout = () -> failed(player);

    AerialPlayer(Context context, FrameLayout root, View fallback) {
        cache = new AerialCache(context);
        this.root = root;
        this.fallback = fallback;
        video = new TextureView(context);
        video.setFocusable(false);
        video.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        video.setSurfaceTextureListener(this);
        root.addView(video, 0, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER));
        try (InputStream in = context.getAssets().open("aerials.json")) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[4096]; int n;
            while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
            JSONArray entries = new JSONObject(out.toString("UTF-8")).getJSONArray("videos");
            for (int i = 0; i < entries.length(); i++) {
                JSONObject entry = entries.getJSONObject(i);
                String url = entry.getString("url");
                android.net.Uri uri = android.net.Uri.parse(url);
                if ("https".equals(uri.getScheme()) && "sylvan.apple.com".equals(uri.getHost())
                        && uri.getUserInfo() == null) {
                    List<AerialCaptions.Cue> cues = new ArrayList<>();
                    JSONArray captions = entry.optJSONArray("captions");
                    if (captions != null) for (int j = 0; j < captions.length(); j++) {
                        JSONArray cue = captions.optJSONArray(j);
                        if (cue != null && cue.optInt(0, -1) >= 0)
                            cues.add(new AerialCaptions.Cue(cue.getInt(0), cue.optString(1, ""), cue.optString(2, "")));
                    }
                    videos.add(new Film(url, new AerialCaptions(entry.optString("label", ""), cues)));
                }
            }
            Collections.shuffle(videos);
        } catch (Exception error) {
            android.util.Log.w("GenTV.Aerial", "Catalogue unavailable; using screensaver image", error);
        }
    }

    void start() {
        if (closed || active) return;
        active = true;
        cacheReady = false;
        cancelled = new AtomicBoolean(false);
        downloadFailures = 0;
        // Reuse a full cache; only fill empty slots, rather than rotating network downloads.
        warmCache();
        if (surface != null && surface.isValid()) play();
    }


    private void warmCache() {
        if (!active || closed || downloading || cancelled.get()) return;
        downloading = true;
        AtomicBoolean token = cancelled;
        downloads.execute(() -> {
            try {
                cache.trim();
                handler.post(() -> {
                    if (!token.get() && active) {
                        cacheReady = true;
                        if (player == null && surface != null && surface.isValid()) play();
                    }
                });
                // Resume unfinished files before starting another video.
                List<Film> pending = new ArrayList<>(videos);
                pending.sort((a, b) -> Boolean.compare(cache.partial(b.url), cache.partial(a.url)));
                for (Film film : pending) {
                    if (token.get() || cache.count() >= AerialCache.MAX_VIDEOS) break;
                    if (cache.cached(film.url) != null) continue;
                    int before = cache.count();
                    File result = cache.download(film.url, token::get);
                    if (result == null) {
                        // A later, smaller film may still fit without evicting anything.
                        continue; // The first candidate may itself exceed the entire budget.
                    }
                    handler.post(() -> {
                        if (!token.get() && active && player == null) play();
                    });
                    // Two large films may not fit together. Do not churn through the whole catalogue.
                    if (cache.count() <= before) break;
                }
            } catch (java.io.IOException | RuntimeException error) {
                if (!token.get()) {
                    Log.w("GenTV.Aerial", "Cache fill failed; keeping the current video or image", error);
                    handler.post(() -> {
                    if (!token.get() && active && ++downloadFailures < 3)
                        handler.postDelayed(downloadRetry, 60_000);
                    });
                }
            } finally {
                handler.post(() -> {
                    downloading = false;
                    if (active && !closed && token != cancelled) warmCache();
                });
            }
        });
    }

    private Film pickCached() {
        round.removeIf(film -> cache.cached(film.url) == null || badFilms.contains(film));
        if (round.isEmpty()) {
            for (Film film : videos) if (cache.cached(film.url) != null && !badFilms.contains(film)) round.add(film);
            Collections.shuffle(round);
            if (round.size() > 1 && round.get(0).url.equals(lastPlayedUrl))
                Collections.swap(round, 0, 1);
        }
        if (round.isEmpty()) return null;
        lastFilm = round.remove(0);
        lastPlayedUrl = lastFilm.url;
        return lastFilm;
    }

    private void play() {
        if (!active || closed || !cacheReady || (surface == null || !surface.isValid()) || videos.isEmpty()) return;
        release();
        showFallback();
        currentFilm = pickCached();
        if (currentFilm == null) return;
        File local = cache.pin(currentFilm.url);
        if (local == null) return;
        playingFile = local;
        ExoPlayer next;
        try {
            Context context = video.getContext();
            boolean constrained = CompatApi.constrainedHeap(CompatApi.service(context, android.app.ActivityManager.class));
            // Films are already local. Bound compressed buffering instead of retaining the streaming default.
            next = new ExoPlayer.Builder(context)
                    .setLoadControl(new DefaultLoadControl.Builder()
                            .setBufferDurationsMs(1000, 5000, 500, 1000)
                            .setTargetBufferBytes((constrained ? 8 : 12) * 1024 * 1024)
                            .setPrioritizeTimeOverSizeThresholds(false)
                            .build())
                    .build();
        } catch (RuntimeException | LinkageError | OutOfMemoryError error) {
            Log.w("GenTV.Aerial", "Cannot initialize screensaver player", error);
            stop(); // A player initialization failure is independent of the selected film.
            return;
        }
        player = next;
        try {
            next.setVideoSurface(surface);
            next.setVolume(0f);
            next.setMediaItem(MediaItem.fromUri(Uri.fromFile(local)));
            next.addListener(new Player.Listener() {
                @Override public void onVideoSizeChanged(VideoSize size) {
                    if (player != next) return;
                    videoWidth = size.width;
                    videoHeight = size.height;
                    crop();
                }

                @Override public void onPlaybackStateChanged(int state) {
                    if (player != next || !active) return;
                    if (state == Player.STATE_READY) prepared = true;
                    else if (state == Player.STATE_BUFFERING) {
                        handler.removeCallbacks(timeout);
                        handler.postDelayed(timeout, 30_000);
                    } else if (state == Player.STATE_ENDED) {
                        handler.removeCallbacks(timeout);
                        handler.post(AerialPlayer.this::play);
                    }
                }

                @Override public void onRenderedFirstFrame() {
                    if (player != next || !active || firstFrameRendered) return;
                    firstFrameRendered = true;
                    prepared = true;
                    handler.removeCallbacks(timeout);
                    failures = 0;
                    if (listener != null) listener.onFrame(currentFilm.captions, (int) next.getCurrentPosition());
                    reportProgress();
                    if (CompatApi.animatorsEnabled()) {
                        fallback.animate().alpha(0f).setDuration(900)
                                .withEndAction(() -> fallback.setVisibility(View.GONE)).start();
                    } else fallback.setVisibility(View.GONE);
                    Log.i("GenTV.Aerial", "Screensaver video rendering");
                }

                @Override public void onPlayerError(PlaybackException error) {
                    Log.w("GenTV.Aerial", "Screensaver video failed", error);
                    failed(next);
                }
            });
            next.prepare();
            if (player == next && active) {
                next.play();
                handler.postDelayed(timeout, 30_000);
            }
        } catch (RuntimeException | LinkageError | OutOfMemoryError error) {
            Log.w("GenTV.Aerial", "Cannot start screensaver video", error);
            failed(next);
        }
    }

    private void reportProgress() {
        handler.removeCallbacks(progress);
        if (!active || !prepared || player == null || listener == null) return;
        int position = (int) player.getCurrentPosition();
        listener.onPosition(position);
        if (position < ScreensaverInfo.SHOW_MS) handler.postDelayed(progress, 250);
    }

    private void failed(ExoPlayer failed) {
        if (failed == null || player != failed) return;
        android.util.Log.w("GenTV.Aerial", "Video unavailable; using screensaver image");
        showFallback();
        release();
        // Bad local files are excluded this session; never repeatedly redownload an undecodable film.
        if (currentFilm != null) { badFilms.add(currentFilm); round.remove(currentFilm); }
        // Bounded local playback retries.
        if (active && !closed) handler.postDelayed(retry, ++failures < 3 ? 2000 : 60_000);
    }

    private void crop() {
        int w = root.getWidth(), h = root.getHeight();
        if (w == 0 || h == 0 || videoWidth == 0 || videoHeight == 0) return;
        float scale = Math.max((float) w / videoWidth, (float) h / videoHeight);
        video.setLayoutParams(new FrameLayout.LayoutParams(
                Math.round(videoWidth * scale), Math.round(videoHeight * scale), Gravity.CENTER));
    }

    private void showFallback() {
        fallback.animate().cancel();
        fallback.setAlpha(1f);
        fallback.setVisibility(View.VISIBLE);
    }

    private void release() {
        handler.removeCallbacks(timeout);
        handler.removeCallbacks(retry);
        handler.removeCallbacks(progress);
        ExoPlayer previous = player;
        player = null;
        prepared = false;
        firstFrameRendered = false;
        if (previous != null) {
            try { previous.release(); }
            catch (RuntimeException | LinkageError error) { Log.w("GenTV.Aerial", "Cannot release screensaver player", error); }
        }
        cache.unpin(playingFile);
        playingFile = null;
    }

    private void cancelDownload() {
        cancelled.set(true);
        cache.cancel();
        handler.removeCallbacks(downloadRetry);
    }

    void pause() {
        active = false;
        cancelDownload();
        handler.removeCallbacks(timeout);
        handler.removeCallbacks(retry);
        handler.removeCallbacks(progress);
        // Keep the last frame through the exit fade; release the decoder on destruction.
        if (player != null && prepared) player.pause();
        else release();
    }
    void stop() { active = false; cancelDownload(); release(); showFallback(); }
    void close() { closed = true; stop(); downloads.close(); }
    @Override public void onSurfaceTextureAvailable(SurfaceTexture texture, int width, int height) {
        try {
            surface = new Surface(texture);
        } catch (RuntimeException | LinkageError | OutOfMemoryError error) {
            Log.w("GenTV.Aerial", "Cannot create screensaver surface", error);
            stop();
            return;
        }
        if (active) play();
    }
    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture texture, int width, int height) { }
    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture texture) {
        release();
        if (surface != null) { surface.release(); surface = null; }
        if (active) showFallback();
        return true;
    }
    @Override public void onSurfaceTextureUpdated(SurfaceTexture texture) { }
}
