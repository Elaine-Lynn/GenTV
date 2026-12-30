package com.gentv.tv;

import android.content.Context;
import android.app.ActivityManager;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;

import java.io.File;
import java.lang.ref.WeakReference;
import java.util.concurrent.RejectedExecutionException;

import com.google.android.exoplayer2.ExoPlayer;
import com.google.android.exoplayer2.DefaultLoadControl;
import com.google.android.exoplayer2.MediaItem;
import com.google.android.exoplayer2.PlaybackException;
import com.google.android.exoplayer2.Player;
import com.google.android.exoplayer2.video.VideoSize;

/** Plays an imported, downloaded or phone-supplied video behind Home's controls. */
final class VideoWallpaperPlayer implements TextureView.SurfaceTextureListener {
    private static final long MAX_BYTES = 100L * 1024 * 1024;
    // The temporary still is only a transition placeholder, not the actual video texture.
    private final Context context;
    private final boolean constrainedHeap;
    private final int holdWidth;
    private final int holdHeight;
    private final File file;
    private final WallpaperVideoCache.Pin cachePin = new WallpaperVideoCache.Pin();
    /** The selected user video's saved still, repaired from playback when it is blank; null otherwise. */
    private final File preview;
    private static final PageWorker PREVIEW_WORKER = PageWorker.bounded(2);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private final Runnable repairPreview = this::repairPreview;
    private final TextureView video;
    private final ImageView heldFrame;
    private Bitmap sampledFrame;
    private long sampledAt;
    private final Runnable sampleOpeningFrame = this::sampleFrame;
    private final WallpaperPlaybackDebounce rowPlayback =
            new WallpaperPlaybackDebounce(MAIN::postDelayed, MAIN::removeCallbacks);
    private Surface surface;
    private ExoPlayer player;
    private boolean active;
    private boolean paused;
    private boolean closed;
    private int videoWidth;
    private int videoHeight;
    private long lastLoopAt;
    private long resumePositionMs;
    private String playbackSource;
    private Runnable onFirstFrame, onSampleChanged;

    VideoWallpaperPlayer(Context context, FrameLayout root) {
        this.context = context;
        constrainedHeap = CompatApi.constrainedHeap(CompatApi.service(context, ActivityManager.class));
        holdWidth = constrainedHeap ? 256 : 480;
        holdHeight = constrainedHeap ? 144 : 270;
        File dir = Config.dir(context);
        String selection = BundledWallpapers.selected(context);
        file = UserWallpaper.isVideo(selection)
                ? UserWallpaper.video(context, selection)
                : dir == null ? null : new File(dir, "wallpaper.mp4");
        preview = UserWallpaper.isVideo(selection) ? UserWallpaper.videoPreview(context, selection) : null;
        cachePin.hold(context, selection);
        video = new TextureView(context);
        heldFrame = new ImageView(context);
        heldFrame.setScaleType(ImageView.ScaleType.CENTER_CROP);
        heldFrame.setVisibility(View.GONE);
        heldFrame.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        root.addView(heldFrame, root.indexOfChild(root.findViewById(R.id.racePanel)),
                new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));
        video.setFocusable(false);
        video.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        video.setSurfaceTextureListener(this);
        video.setVisibility(View.GONE);
        // Above both still-wallpaper layers, below the panel, clock and app tiles.
        root.addView(video, root.indexOfChild(root.findViewById(R.id.racePanel)),
                new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));
        video.addOnLayoutChangeListener((v, l, t, r, b, oldL, oldT, oldR, oldB) -> crop());
    }

    void setOnFirstFrame(Runnable listener) { onFirstFrame = listener; }
    void setOnSampleChanged(Runnable listener) { onSampleChanged = listener; }

    void start() {
        if (closed) return;
        if (active) {
            if (paused && player != null) player.play();
            paused = false;
            return;
        }
        if (!BundledWallpapers.selected(context).isEmpty()
                && !UserWallpaper.isVideo(BundledWallpapers.selected(context))
                || file == null || !file.isFile() || file.length() < 12
                || file.length() > MAX_BYTES) return;
        String source = file.getAbsolutePath() + ":" + file.length() + ":" + file.lastModified();
        if (!source.equals(playbackSource)) {
            playbackSource = source;
            resumePositionMs = 0;
            sampledFrame = null;
            releaseHeldFrame();
        }
        active = true;
        paused = false;
        video.setAlpha(0f);
        video.setVisibility(View.VISIBLE);
        if (surface != null && surface.isValid()) play();
    }

    void stop() {
        rowPlayback.cancel();
        MAIN.removeCallbacks(sampleOpeningFrame);
        active = false;
        paused = false;
        VideoWallpaperCleanup.run(VideoWallpaperPlayer::cleanupFailed,
                () -> video.removeCallbacks(repairPreview),
                this::holdFrame, this::release, () -> video.setVisibility(View.GONE));
    }

    private static void cleanupFailed(Throwable failure) {
        Log.w("GenTV.VideoWallpaper", "Video view cleanup unavailable", failure);
    }

    private void holdFrame() {
        if (sampledFrame == null || heldFrame.getVisibility() == View.VISIBLE) return;
        heldFrame.setImageBitmap(sampledFrame);
        heldFrame.setVisibility(View.VISIBLE);
    }

    /** Keep the decoder ready behind a translucent page or the blurred grid. */
    void pause() {
        rowPlayback.cancel();
        MAIN.removeCallbacks(sampleOpeningFrame);
        if (paused) return;
        paused = true;
        VideoWallpaperCleanup.run(VideoWallpaperPlayer::cleanupFailed, this::holdFrame,
                () -> { if (player != null) player.pause(); });
    }

    void followRow(boolean obscured) {
        rowPlayback.cancel();
        if (obscured ? paused : active && !paused) return;
        rowPlayback.change(() -> {
            if (obscured) {
                sampleFrame();
                pause();
            } else {
                start();
            }
        });
    }

    /** A single readback after the focus or first frame settles. TextureView is accessed on its UI looper. */
    private void sampleFrame() {
        long now = SystemClock.uptimeMillis();
        if (!active || !video.isAvailable() || video.getAlpha() < 1f
                || sampledFrame != null && now - sampledAt < 250) return;
        try {
            Bitmap frame = video.getBitmap(holdWidth, holdHeight);
            if (frame != null) {
                if (WallpaperThumbnail.flat(frame)) frame.recycle();
                else {
                    sampledFrame = frame;
                    sampledAt = now;
                    if (heldFrame.getVisibility() == View.VISIBLE) heldFrame.setImageBitmap(frame);
                    if (onSampleChanged != null) onSampleChanged.run();
                }
            }
        } catch (RuntimeException | OutOfMemoryError ignored) { }
    }

    /** Shared read-only by the software blur, thumbnail and last-frame placeholder. */
    Bitmap cachedFrame() { return sampledFrame; }

    String thumbnailKey() { return file == null ? "" : "video:" + WallpaperThumbnail.fileKey(file); }

    /**
     * Replaces a blank still (a flat green or black frame from the TV's decoder at import) with the frame on
     * screen, so Home, its blurred backdrop and the Control Center no longer flash or show green.
     */
    private void repairPreview() {
        if (closed || !active || preview == null || player == null) return;
        try {
            PREVIEW_WORKER.execute(checkPlaybackPreview(new WeakReference<>(this), new WeakReference<>(player),
                    file, preview, context.getApplicationContext()));
        } catch (RejectedExecutionException busy) {
            // The currently displayed wallpaper does not depend on saving a cover.
        }
    }

    private static Runnable checkPlaybackPreview(WeakReference<VideoWallpaperPlayer> owner,
                                                 WeakReference<ExoPlayer> expected, File source, File still, Context app) {
        return () -> {
            if (UserWallpaper.previewUsable(still)) return;
            MAIN.post(() -> {
                VideoWallpaperPlayer page = owner.get();
                ExoPlayer current = expected.get();
                if (page == null || current == null || page.player != current || page.closed || !page.active || page.paused
                        || page.video.getWindowToken() == null || !page.video.isAvailable() || page.video.getAlpha() < 1f) return;
                Bitmap frame;
                try { frame = page.video.getBitmap(960, 540); }
                catch (RuntimeException | OutOfMemoryError failure) { return; }
                if (frame == null) return;
                try {
                    PREVIEW_WORKER.execute(() -> {
                        try {
                            if (UserWallpaper.replacePreview(source, still, frame)) {
                                Log.i("GenTV.VideoWallpaper", "Replaced a blank video still from playback");
                                WallpaperBackdrop.prepare(app);
                            }
                        } finally {
                            frame.recycle();
                        }
                    });
                } catch (RejectedExecutionException busy) {
                    frame.recycle();
                }
            });
        };
    }

    boolean isActive() { return active; }
    /** A video is starting and its first frame is not on screen yet (nor a held frame in its place). */
    boolean waitingForFirstFrame() {
        return active && video.getVisibility() == View.VISIBLE && video.getAlpha() < 1f
                && heldFrame.getVisibility() != View.VISIBLE;
    }
    void releaseForMemoryPressure() {
        stop();
        sampledFrame = null;
        releaseHeldFrame();
    }

    void close() {
        if (closed) return;
        closed = true;
        releaseForMemoryPressure();
        cachePin.close();
        resumePositionMs = 0;
        Surface previous = surface;
        surface = null;
        VideoWallpaperCleanup.run(VideoWallpaperPlayer::cleanupFailed, this::releaseHeldFrame,
                () -> video.setSurfaceTextureListener(null), () -> { if (previous != null) previous.release(); });
        if (heldFrame.getParent() instanceof ViewGroup) ((ViewGroup) heldFrame.getParent()).removeView(heldFrame);
        if (video.getParent() instanceof ViewGroup) ((ViewGroup) video.getParent()).removeView(video);
    }

    private void play() {
        if (!active || closed || player != null || surface == null || !surface.isValid()) return;
        try {
            // A short local clip does not need the streaming buffer's default size.
            ExoPlayer next = new ExoPlayer.Builder(context)
                    .setLoadControl(new DefaultLoadControl.Builder()
                            .setBufferDurationsMs(1000, 5000, 500, 1000)
                            .setTargetBufferBytes((constrainedHeap ? 8 : 12) * 1024 * 1024)
                            .setPrioritizeTimeOverSizeThresholds(false)
                            .build())
                    .build();
            player = next;
            next.setVideoSurface(surface);
            Uri uri = Uri.fromFile(file);
            next.setMediaItem(MediaItem.fromUri(uri));
            if (resumePositionMs > 0) next.seekTo(resumePositionMs);
            next.setVolume(0f);
            next.setRepeatMode(Player.REPEAT_MODE_ONE);
            next.addListener(new Player.Listener() {
                @Override public void onVideoSizeChanged(VideoSize size) {
                    if (player == next) {
                        videoWidth = size.width;
                        videoHeight = size.height;
                        crop();
                    }
                }
                @Override public void onRenderedFirstFrame() {
                    if (player != next || !active) return;
                    if (lastLoopAt == 0) lastLoopAt = SystemClock.elapsedRealtime();
                    video.setAlpha(1f);
                    releaseHeldFrame();
                    if (onFirstFrame != null) onFirstFrame.run();
                    MAIN.removeCallbacks(sampleOpeningFrame);
                    MAIN.postDelayed(sampleOpeningFrame, 450);
                    // Past the opening frames, which are often black, check the still Home shows before playback.
                    video.removeCallbacks(repairPreview);
                    if (preview != null) video.postDelayed(repairPreview, 1500);
                }
                @Override public void onMediaItemTransition(MediaItem item, int reason) {
                    if (player != next || reason != Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) return;
                    long now = SystemClock.elapsedRealtime();
                    if (lastLoopAt != 0)
                        Log.i("GenTV.VideoWallpaper", "ExoPlayer loop elapsedMs=" + (now - lastLoopAt));
                    lastLoopAt = now;
                }
                @Override public void onPlayerError(PlaybackException error) {
                    Log.w("GenTV.VideoWallpaper", "ExoPlayer video wallpaper failed", error);
                    failed(next);
                }
            });
            next.prepare();
            if (player == next && active && !paused) next.play();
        } catch (RuntimeException | LinkageError | OutOfMemoryError error) {
            Log.w("GenTV.VideoWallpaper", "Cannot open video wallpaper", error);
            showStillWallpaper();
        }
    }

    private void failed(ExoPlayer failed) {
        if (player != failed) return;
        showStillWallpaper();
    }

    private void showStillWallpaper() {
        Log.w("GenTV.VideoWallpaper", "Video wallpaper unavailable; showing still wallpaper");
        stop();
        resumePositionMs = 0;
    }

    private void crop() {
        int width = video.getWidth(), height = video.getHeight();
        if (width == 0 || height == 0 || videoWidth == 0 || videoHeight == 0) return;
        float scale = Math.max((float) width / videoWidth, (float) height / videoHeight);
        Matrix matrix = new Matrix();
        matrix.setScale(videoWidth * scale / width, videoHeight * scale / height,
                width / 2f, height / 2f);
        video.setTransform(matrix);
    }

    private void release() {
        ExoPlayer previous = player;
        player = null;
        lastLoopAt = 0;
        videoWidth = 0;
        videoHeight = 0;
        if (previous == null) return;
        try {
            try {
                long position = previous.getCurrentPosition();
                if (position > 0) resumePositionMs = position;
            } finally {
                previous.release();
            }
        } catch (RuntimeException | LinkageError error) {
            Log.w("GenTV.VideoWallpaper", "Cannot release video wallpaper", error);
        }
    }

    private void releaseHeldFrame() {
        // RenderThread/display lists may still reference a published frame after ImageView clears it.
        // Let the bitmap be collected instead of recycling pixels that an old TV compositor still reads.
        VideoWallpaperCleanup.run(VideoWallpaperPlayer::cleanupFailed,
                () -> heldFrame.setVisibility(View.GONE), () -> heldFrame.setImageDrawable(null));
    }

    @Override public void onSurfaceTextureAvailable(SurfaceTexture texture, int width, int height) {
        try {
            surface = new Surface(texture);
        } catch (RuntimeException | LinkageError | OutOfMemoryError error) {
            Log.w("GenTV.VideoWallpaper", "Cannot create video surface", error);
            showStillWallpaper();
            return;
        }
        if (active) play();
    }
    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture texture, int width, int height) { crop(); }
    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture texture) {
        release();
        if (surface != null) { surface.release(); surface = null; }
        return true;
    }
    @Override public void onSurfaceTextureUpdated(SurfaceTexture texture) { }
}
