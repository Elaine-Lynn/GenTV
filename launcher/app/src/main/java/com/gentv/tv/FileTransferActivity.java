package com.gentv.tv;

import android.animation.ValueAnimator;
import android.app.Dialog;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInstaller;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.text.TextUtils;
import android.text.format.Formatter;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.webkit.MimeTypeMap;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.FileProvider;
import androidx.leanback.widget.BaseGridView;
import androidx.leanback.widget.VerticalGridView;
import androidx.leanback.widget.ViewHolderTask;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;

import java.io.File;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.Executors;

/** Receive files from a phone or computer while this page is visible; opening files stays a user action. */
public final class FileTransferActivity extends ActivityTransitions.Page {
    private static final String TAG = "GenTVTransfer";
    private static final int INK = 0xFFF5F7FA, SOFT = 0xD1F5F7FA, MUTED = 0xA6DDE3ED, FAINT = 0x6BDDE3ED, DARK = 0xFF15191F;
    private static final int SIGNAL = 0xFF9CD4FF, DONE = 0xFF86E3B2, ALERT = 0xFFFFC27A;
    /** The QR, its caption, the address plate and the progress line all share this width. */
    private static final int BLOCK = 288;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final PageWorker disk = new PageWorker(Executors.newSingleThreadExecutor());
    private final FilesAdapter adapter = new FilesAdapter();
    private ReceivedFiles storage;
    private LanFileReceiver receiver;
    private volatile boolean active;
    private volatile int generation;
    private float scale;
    private Typeface medium, regular;
    private ImageView qr;
    private FrameLayout stage;
    private View dot, emptyState;
    private ValueAnimator dotPulse;
    private TextView address, status, detail, location, count, clear;
    private FrameLayout progress;
    private ClipDrawable progressFill;
    private VerticalGridView fileList;
    private final Set<File> deletingFiles = new HashSet<>();
    private Dialog deletePrompt;
    private boolean clearingFiles;

    /** The APK a session is installing, offered to the install screen if the session fails. */
    private File sessionApk;
    private ApkInstaller.SessionAttempt installSession;
    private final InstallHandoff installHandoff = new InstallHandoff();

    /** Session installs report back here: a confirmation screen to show, or how the install ended. */
    private final BroadcastReceiver installResult = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (installSession == null || !installSession.result(intent)) return;
            int result = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
            Log.i(TAG, "APK session status " + result);
            if (result == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                installHandoff.whenResumed(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (!ApkInstaller.confirm(FileTransferActivity.this, intent)) installOnScreen();
                });
                return;
            }
            ProductEvents.send(context, "file_transfer", "step", "install", "result",
                    result == PackageInstaller.STATUS_SUCCESS ? "ok" : result == PackageInstaller.STATUS_FAILURE_ABORTED ? "cancelled" : "fail",
                    "status", Math.max(0, result));
            if (ApkInstaller.retryOnScreen(result)) {
                installHandoff.whenResumed(FileTransferActivity.this::installOnScreen);
                return;
            }
            closeInstallSession();
            if (result != PackageInstaller.STATUS_SUCCESS && result != PackageInstaller.STATUS_FAILURE_ABORTED)
                installFailed();
        }
    };

    private void closeInstallSession() {
        installHandoff.cancel();
        sessionApk = null;
        if (installSession != null) installSession.close();
        installSession = null;
    }

    private void installOnScreen() {
        File file = sessionApk;
        closeInstallSession();
        if (file == null || !file.isFile()) { installFailed(); return; }
        // Keep delete/clear disabled for this file while the worker prepares its URI.
        sessionApk = file;
        InstallHandoff.Dispatcher delivery = installHandoff.dispatcher();
        ApkInstaller.openScreenOnly(this, file, ApkInstaller.Source.RECEIVED, disk,
                (action, discarded) -> delivery.dispatch(() -> {
                    sessionApk = null;
                    if (file.isFile()) action.run();
                    else {
                        discarded.run();
                        installFailed();
                    }
                }, discarded), this::installFailed);
    }

    @Override protected void onPause() {
        installHandoff.pause();
        if (installSession != null) installSession.pause();
        super.onPause();
    }

    @Override protected void onResume() {
        super.onResume();
        if (installSession != null) installSession.resume();
        installHandoff.resume();
    }

    private void installFailed() {
        Toast.makeText(this, R.string.share_code_install_failed, Toast.LENGTH_LONG).show();
    }

    @Override protected void attachBaseContext(Context base) { super.attachBaseContext(LauncherLocale.wrap(base)); }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        scale = Math.max(.65f, Math.min(1f, getResources().getDisplayMetrics().heightPixels
                / getResources().getDisplayMetrics().density / 720f));
        medium = UiFont.get(this, R.string.font_medium);
        regular = UiFont.get(this, R.string.font_regular);
        build();
        if (ApkInstaller.sessionsSupported()) {
            IntentFilter filter = new IntentFilter(ApkInstaller.ACTION_RESULT);
            listenForInstallResults(filter);
        }
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN && fileList != null && fileList.hasFocus()) {
            View focused = getCurrentFocus();
            RecyclerView.ViewHolder viewHolder = focused == null ? null : fileList.findContainingViewHolder(focused);
            if (viewHolder instanceof FileHolder) {
                FileHolder holder = (FileHolder) viewHolder;
                int position = holder.getBindingAdapterPosition();
                switch (event.getKeyCode()) {
                    case KeyEvent.KEYCODE_DPAD_LEFT:
                        if (focused == holder.open) return FocusBoundaryMotion.atBoundary();
                        holder.open.requestFocus();
                        return true;
                    case KeyEvent.KEYCODE_DPAD_RIGHT:
                        if (focused == holder.delete || !holder.delete.isEnabled()) return FocusBoundaryMotion.atBoundary();
                        holder.delete.requestFocus();
                        return true;
                    case KeyEvent.KEYCODE_DPAD_UP:
                        if (position <= 0) {
                            (clear.getVisibility() == View.VISIBLE && clear.isEnabled()
                                    ? clear : findViewById(R.id.file_transfer_back)).requestFocus();
                        } else focusFile(position - 1, focused == holder.delete);
                        return true;
                    case KeyEvent.KEYCODE_DPAD_DOWN:
                        if (position >= 0 && position + 1 < adapter.entries.size())
                            focusFile(position + 1, focused == holder.delete);
                        else if (position >= 0) FocusBoundaryMotion.atBoundary();
                        return true;
                    default:
                        break;
                }
            }
        }
        return super.dispatchKeyEvent(event);
    }

    private void focusFile(int position, boolean deleteAction) {
        if (adapter.entries.isEmpty()) {
            findViewById(R.id.file_transfer_back).requestFocus();
            return;
        }
        int target = Math.max(0, Math.min(position, adapter.entries.size() - 1));
        fileList.setSelectedPosition(target, new ViewHolderTask() {
            @Override public void run(RecyclerView.ViewHolder viewHolder) {
                if (!active || !(viewHolder instanceof FileHolder)) return;
                FileHolder holder = (FileHolder) viewHolder;
                (deleteAction && holder.delete.isEnabled() ? holder.delete : holder.open).requestFocus();
            }
        });
    }

    private boolean headerKey(int key, KeyEvent event, boolean clearButton) {
        if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
        if (key == KeyEvent.KEYCODE_DPAD_DOWN) {
            if (!clearButton && clear.getVisibility() == View.VISIBLE && clear.isEnabled()) clear.requestFocus();
            else if (!adapter.entries.isEmpty()) focusFile(0, false);
            return true;
        }
        if (clearButton && key == KeyEvent.KEYCODE_DPAD_UP)
            return findViewById(R.id.file_transfer_back).requestFocus();
        if (clearButton && (key == KeyEvent.KEYCODE_DPAD_LEFT || key == KeyEvent.KEYCODE_DPAD_RIGHT))
            return FocusBoundaryMotion.atBoundary();
        return false;
    }

    private void build() {
        FrameLayout root = new FrameLayout(this);
        root.setClipChildren(false);
        root.setClipToPadding(false);
        root.setBackground(new SettingsBackdrop());

        LinearLayout content = column();
        content.setPadding(dp(64), dp(46), dp(64), dp(40));
        root.addView(content, new FrameLayout.LayoutParams(-1, -1));

        // Header: the page name on the left, its two actions on the right.
        LinearLayout heading = new LinearLayout(this);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        heading.setClipChildren(false);
        heading.setClipToPadding(false);
        LinearLayout titles = column();
        titles.addView(text(getString(R.string.file_transfer_title), 34, INK, true));
        titles.addView(text(getString(R.string.file_transfer_subtitle), 14, MUTED, false), gap(-2, -2, 10));
        heading.addView(titles, new LinearLayout.LayoutParams(0, -2, 1));
        TextView reconnect = button(R.string.file_transfer_retry, v -> restart());
        reconnect.setId(R.id.file_transfer_retry);
        reconnect.setOnKeyListener((view, key, event) -> headerKey(key, event, false));
        heading.addView(reconnect, new LinearLayout.LayoutParams(-2, dp(44)));
        TextView back = button(R.string.file_transfer_back, v -> finish());
        back.setId(R.id.file_transfer_back);
        back.setOnKeyListener((view, key, event) -> headerKey(key, event, false));
        LinearLayout.LayoutParams backParams = new LinearLayout.LayoutParams(-2, dp(44));
        backParams.leftMargin = dp(12);
        heading.addView(back, backParams);
        content.addView(heading);

        LinearLayout body = new LinearLayout(this);
        body.setClipChildren(false);
        body.setClipToPadding(false);
        LinearLayout.LayoutParams bodyParams = new LinearLayout.LayoutParams(-1, 0, 1);
        bodyParams.topMargin = dp(30);
        content.addView(body, bodyParams);
        View connection = buildConnection();
        body.addView(connection, new LinearLayout.LayoutParams(dp(470), -1));
        View received = buildReceived();
        LinearLayout.LayoutParams receivedParams = new LinearLayout.LayoutParams(0, -1, 1);
        receivedParams.leftMargin = dp(64);
        body.addView(received, receivedParams);

        setContentView(root);
        reveal(connection, 0);
        reveal(received, 90);
        back.requestFocus();
    }

    /** Left side: one column of equal width holding the QR, the address and live status. */
    private View buildConnection() {
        LinearLayout connection = column();
        // The fixed-width block sits centred in the space left of the file sheet.
        connection.setGravity(Gravity.CENTER_HORIZONTAL);

        stage = new FrameLayout(this);
        stage.setClipChildren(false);
        stage.setClipToPadding(false);
        GradientDrawable halo = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x2E9CD4FF, 0x0D9CD4FF, 0x009CD4FF});
        halo.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        halo.setGradientRadius(dp(260));
        View glow = new View(this);
        glow.setBackground(halo);
        stage.addView(glow, new FrameLayout.LayoutParams(dp(520), dp(520), Gravity.CENTER));
        FrameLayout tile = new FrameLayout(this);
        tile.setPadding(dp(18), dp(18), dp(18), dp(18));
        tile.setBackground(round(Color.WHITE, 0, 28));
        CompatApi.elevation(tile, dp(18));
        qr = new ImageView(this);
        qr.setContentDescription(getString(R.string.file_transfer_connect));
        tile.addView(qr, new FrameLayout.LayoutParams(-1, -1));
        stage.addView(tile, new FrameLayout.LayoutParams(-1, -1));
        stage.setAlpha(.3f);
        connection.addView(stage, new LinearLayout.LayoutParams(dp(BLOCK), dp(BLOCK)));

        TextView connect = text(getString(R.string.file_transfer_connect), 14, MUTED, false);
        connect.setGravity(Gravity.CENTER);
        connection.addView(connect, gap(dp(BLOCK), -2, 22));
        // The address is what people copy by eye from across the room: the largest, brightest thing after the QR.
        address = text("", 26, INK, true);
        address.setId(R.id.file_transfer_address);
        address.setTextIsSelectable(false);
        address.setSingleLine();
        address.setEllipsize(TextUtils.TruncateAt.END);
        CompatApi.letterSpacing(address, .02f);
        address.setGravity(Gravity.CENTER);
        address.setPadding(dp(14), dp(15), dp(14), dp(15));
        GradientDrawable plate = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0x339CD4FF, 0x129CD4FF});
        plate.setCornerRadius(dp(20));
        plate.setStroke(Math.max(1, px(1.5f)), 0x999CD4FF);
        address.setBackground(plate);
        address.setVisibility(View.INVISIBLE);
        connection.addView(address, gap(dp(BLOCK), -2, 12));

        LinearLayout state = new LinearLayout(this);
        state.setGravity(Gravity.CENTER_VERTICAL);
        dot = new View(this);
        dot.setBackground(oval(SIGNAL));
        state.addView(dot, new LinearLayout.LayoutParams(dp(9), dp(9)));
        status = text(getString(R.string.file_transfer_waiting), 17, INK, true);
        status.setId(R.id.file_transfer_status);
        status.setMaxLines(2);
        status.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(0, -2, 1);
        statusParams.leftMargin = dp(12);
        state.addView(status, statusParams);
        connection.addView(state, gap(dp(BLOCK), -2, 22));

        progress = new FrameLayout(this);
        progress.setBackground(round(0x1FFFFFFF, 0, 3));
        progressFill = new ClipDrawable(round(SIGNAL, 0, 3), Gravity.START, ClipDrawable.HORIZONTAL);
        View fill = new View(this);
        fill.setBackground(progressFill);
        progress.addView(fill, new FrameLayout.LayoutParams(-1, -1));
        progress.setVisibility(View.INVISIBLE);
        connection.addView(progress, gap(dp(BLOCK), dp(4), 14));
        detail = text("", 12.5f, MUTED, false);
        connection.addView(detail, gap(dp(BLOCK), -2, 8));

        connection.addView(new View(this), new LinearLayout.LayoutParams(1, 0, 1));
        TextView limit = text(getString(R.string.file_transfer_limit,
                Formatter.formatShortFileSize(this, ReceivedFiles.MAX_BYTES)), 12, FAINT, false);
        limit.setGravity(Gravity.CENTER);
        connection.addView(limit, new LinearLayout.LayoutParams(-1, -2));
        return connection;
    }

    /** Right side: a translucent glass sheet listing what arrived, newest first. */
    private View buildReceived() {
        LinearLayout panel = column();
        panel.setPadding(dp(26), dp(22), dp(26), dp(18));
        GradientDrawable sheet = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x0DFFFFFF, 0x05FFFFFF});
        sheet.setCornerRadius(dp(28));
        sheet.setStroke(Math.max(1, px(1)), 0x14FFFFFF);
        panel.setBackground(sheet);

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(text(getString(R.string.file_transfer_files), 16, MUTED, true));
        count = text("", 11, MUTED, true);
        count.setGravity(Gravity.CENTER);
        count.setMinWidth(dp(26));
        count.setPadding(dp(9), dp(5), dp(9), dp(5));
        count.setBackground(round(0x14FFFFFF, 0, 12));
        count.setVisibility(View.GONE);
        LinearLayout.LayoutParams countParams = new LinearLayout.LayoutParams(-2, -2);
        countParams.leftMargin = dp(12);
        header.addView(count, countParams);
        header.addView(new View(this), new LinearLayout.LayoutParams(0, 0, 1));
        clear = button(R.string.file_transfer_clear, v -> confirmClear());
        clear.setOnKeyListener((view, key, event) -> headerKey(key, event, true));
        clear.setMinWidth(dp(72));
        clear.setPadding(dp(16), 0, dp(16), 0);
        clear.setVisibility(View.GONE);
        header.addView(clear, new LinearLayout.LayoutParams(-2, dp(34)));
        panel.addView(header);

        FrameLayout files = new FrameLayout(this) {
            @Override protected void dispatchDraw(android.graphics.Canvas canvas) {
                // Focus can expand sideways, while scrolled rows stay below the section heading.
                int saved = canvas.save();
                canvas.clipRect(-getWidth(), 0, getWidth() * 2, getHeight());
                super.dispatchDraw(canvas);
                canvas.restoreToCount(saved);
            }
        };
        files.setClipChildren(false);
        files.setClipToPadding(false);
        LinearLayout.LayoutParams filesParams = new LinearLayout.LayoutParams(-1, 0, 1);
        filesParams.topMargin = dp(8);
        panel.addView(files, filesParams);
        VerticalGridView list = new VerticalGridView(this);
        fileList = list;
        list.setId(R.id.file_transfer_files);
        list.setNumColumns(1);
        list.setVerticalSpacing(dp(8));
        list.setPadding(dp(4), dp(12), dp(4), dp(12));
        list.setClipToPadding(false);
        list.setClipChildren(false);
        list.setHasFixedSize(true);
        list.setItemAnimator(null);
        list.setWindowAlignment(BaseGridView.WINDOW_ALIGN_BOTH_EDGE);
        list.setWindowAlignmentOffsetPercent(50);
        list.setItemAlignmentOffsetPercent(50);
        list.setAdapter(adapter);
        files.addView(list, new FrameLayout.LayoutParams(-1, -1));
        emptyState = buildEmpty();
        files.addView(emptyState, new FrameLayout.LayoutParams(-1, -1));

        location = text("", 11, FAINT, false);
        location.setSingleLine();
        location.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        panel.addView(location, gap(-1, -2, 12));
        return panel;
    }

    private View buildEmpty() {
        LinearLayout empty = column();
        empty.setGravity(Gravity.CENTER);
        FrameLayout well = new FrameLayout(this);
        GradientDrawable dashed = new GradientDrawable();
        dashed.setColor(0x06FFFFFF);
        dashed.setCornerRadius(dp(26));
        dashed.setStroke(Math.max(1, px(1.5f)), 0x2EFFFFFF, dp(7), dp(6));
        well.setBackground(dashed);
        ImageView glyph = new ImageView(this);
        glyph.setImageResource(R.drawable.ic_qs_file_upload);
        CompatApi.imageTint(glyph, ColorStateList.valueOf(0x80DDE3ED));
        well.addView(glyph, new FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER));
        empty.addView(well, new LinearLayout.LayoutParams(dp(68), dp(68)));
        TextView title = text(getString(R.string.file_transfer_empty), 15, MUTED, true);
        title.setGravity(Gravity.CENTER);
        empty.addView(title, gap(-2, -2, 18));
        TextView hint = text(getString(R.string.file_transfer_empty_hint), 12.5f, FAINT, false);
        hint.setGravity(Gravity.CENTER);
        hint.setMaxWidth(dp(360));
        hint.setLineSpacing(dp(5), 1f);
        empty.addView(hint, gap(-2, -2, 10));
        return empty;
    }

    // Below Android 13 there is no export flag; the result intent is explicit to this package either way.
    @android.annotation.SuppressLint("UnspecifiedRegisterReceiverFlag")
    private void listenForInstallResults(IntentFilter filter) {
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(installResult, filter, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(installResult, filter);
    }

    @Override protected void onStart() { super.onStart(); active = true; restart(); }

    private void restart() {
        if (receiver != null) receiver.close();
        receiver = null;
        int request = ++generation;
        qr.setImageDrawable(null);
        address.setText("");
        address.setVisibility(View.INVISIBLE);
        detail.setText("");
        progress.setVisibility(View.INVISIBLE);
        listening(false);
        String host = TvLan.localAddress();
        if (host == null) {
            showStatus(getString(R.string.file_transfer_no_network), ALERT, false);
            disk.execute(() -> {
                if (!active || request != generation) return;
                try {
                    ReceivedFiles saved = openStorage();
                    List<File> previous = saved.recent();
                    main.post(() -> {
                        if (!current(request)) return;
                        storage = saved;
                        adapter.replace(previous);
                        location.setText(getString(R.string.file_transfer_location, saved.directory().getAbsolutePath()));
                    });
                } catch (Exception unavailable) {
                    main.post(() -> { if (current(request)) showStatus(getString(R.string.file_transfer_unavailable), ALERT, false); });
                }
            });
            return;
        }
        showStatus(getString(R.string.file_transfer_waiting), SIGNAL, true);
        disk.execute(() -> {
            if (!active || request != generation) return;
            LanFileReceiver candidate = null;
            try {
                ReceivedFiles saved = openStorage();
                byte[] html = TvCloud.read(getResources().openRawResource(R.raw.file_transfer_page), 256 * 1024);
                candidate = new LanFileReceiver(host, saved, html, new LanFileReceiver.Listener() {
                    @Override public void progress(String name, long received, long total) {
                        main.post(() -> {
                            if (!current(request)) return;
                            showStatus(getString(R.string.file_transfer_receiving, name), SIGNAL, true);
                            progress.setVisibility(View.VISIBLE);
                            showProgress(total == 0 ? 0 : (int) Math.min(99, received * 100 / total));
                            detail.setText(getString(R.string.file_transfer_progress,
                                    Formatter.formatShortFileSize(FileTransferActivity.this, received),
                                    Formatter.formatShortFileSize(FileTransferActivity.this, total)));
                        });
                    }
                    @Override public void received(File file) {
                        ProductEvents.send(FileTransferActivity.this, "file_transfer", "step", "receive", "result", "ok",
                                "kind", fileKind(file.getName()), "size_mb", ProductEvents.mib(file.length()));
                        main.post(() -> {
                            if (!current(request)) return;
                            showStatus(getString(R.string.file_transfer_received, file.getName()), DONE, false);
                            progress.setVisibility(View.VISIBLE);
                            showProgress(100);
                            String size = Formatter.formatShortFileSize(FileTransferActivity.this, file.length());
                            detail.setText(getString(R.string.file_transfer_progress, size, size));
                            reloadFiles();
                        });
                    }
                    @Override public void failed(String name, String reason) {
                        ProductEvents.send(FileTransferActivity.this, "file_transfer", "step", "receive", "result", "interrupted",
                                "kind", fileKind(name == null ? "" : name));
                        main.post(() -> { if (current(request)) showStatus(getString(R.string.file_transfer_interrupted), ALERT, false); });
                    }
                });
                LanFileReceiver ready = candidate;
                Bitmap code = TvLan.qrCode(ready.url());
                List<File> previous = saved.recent();
                main.post(() -> {
                    if (!current(request)) { ready.close(); code.recycle(); return; }
                    storage = saved;
                    receiver = ready;
                    qr.setImageBitmap(code);
                    address.setText(shortAddress(ready.url()));
                    address.setVisibility(View.VISIBLE);
                    location.setText(getString(R.string.file_transfer_location, saved.directory().getAbsolutePath()));
                    adapter.replace(previous);
                    listening(true);
                    ready.start();
                });
            } catch (Exception | OutOfMemoryError failure) {
                if (candidate != null) candidate.close();
                ProductEvents.send(FileTransferActivity.this, "file_transfer", "step", "start", "result", "unavailable");
                main.post(() -> { if (current(request)) showStatus(getString(R.string.file_transfer_unavailable), ALERT, false); });
            }
        });
    }

    private boolean current(int request) { return active && request == generation && !isDestroyed(); }

    /** The status line's dot carries its tone; it breathes while the page is waiting or receiving. */
    private void showStatus(String message, int tone, boolean live) {
        status.setText(message);
        ((GradientDrawable) dot.getBackground()).setColor(tone);
        if (live) {
            if (dotPulse == null) {
                dotPulse = ValueAnimator.ofFloat(1f, .3f);
                dotPulse.setDuration(1100);
                dotPulse.setRepeatMode(ValueAnimator.REVERSE);
                dotPulse.setRepeatCount(ValueAnimator.INFINITE);
                dotPulse.addUpdateListener(animation -> dot.setAlpha((float) animation.getAnimatedValue()));
            }
            if (!dotPulse.isStarted()) dotPulse.start();
        } else {
            if (dotPulse != null) dotPulse.cancel();
            dot.setAlpha(1f);
        }
    }

    /** The QR comes up to full strength while a receiver is listening and dims when there is none. */
    private void listening(boolean on) {
        stage.animate().alpha(on ? 1f : .3f).setDuration(on ? 420 : 160).start();
    }

    /** "http://192.168.1.5:38669" reads as "192.168.1.5:38669"; the port is tinted so it is not missed. */
    private CharSequence shortAddress(String url) {
        String bare = url.startsWith("http://") ? url.substring(7) : url;
        if (bare.endsWith("/")) bare = bare.substring(0, bare.length() - 1);
        SpannableString styled = new SpannableString(bare);
        int colon = bare.lastIndexOf(':');
        if (colon > 0) styled.setSpan(new ForegroundColorSpan(SIGNAL), colon, bare.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return styled;
    }

    private void showProgress(int percent) { progressFill.setLevel(Math.max(0, Math.min(100, percent)) * 100); }

    private void reveal(View view, long delay) {
        view.setAlpha(0f);
        view.setTranslationY(dp(18));
        view.animate().alpha(1f).translationY(0f).setStartDelay(delay).setDuration(420)
                .setInterpolator(new DecelerateInterpolator(1.6f)).start();
    }

    private ReceivedFiles openStorage() throws java.io.IOException {
        // App-owned external storage needs no broad storage permission from KitKat onward.
        File external = Build.VERSION.SDK_INT >= 19 ? getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) : null;
        return new ReceivedFiles(new File(external != null ? external : getFilesDir(), "received"));
    }

    private void reloadFiles() {
        reloadFiles(null);
    }

    private void reloadFiles(File removed) {
        reloadFiles(removed, false);
    }

    private void reloadFiles(File removed, boolean cleared) {
        ReceivedFiles saved = storage;
        if (saved == null) return;
        int request = generation;
        disk.execute(() -> {
            List<File> entries = saved.recent();
            main.post(() -> {
                if (!current(request) || storage != saved) return;
                int previous = adapter.entries.indexOf(removed);
                boolean restoreFocus = previous >= 0 && fileList.hasFocus()
                        && fileList.getSelectedPosition() == previous;
                adapter.replace(entries);
                if (cleared && entries.isEmpty()) findViewById(R.id.file_transfer_back).requestFocus();
                else if (restoreFocus) {
                    if (entries.isEmpty()) findViewById(R.id.file_transfer_back).requestFocus();
                    else {
                        focusFile(previous, false);
                    }
                }
            });
        });
    }

    private void confirmDelete(File file) {
        if (storage == null || clearingFiles || deletingFiles.contains(file) || deletePrompt != null) return;
        if (file.equals(sessionApk)) {
            Toast.makeText(this, R.string.file_transfer_delete_installing, Toast.LENGTH_LONG).show();
            return;
        }
        Dialog dialog = GlassInfoDialog.createConfirmation(this, R.string.file_transfer_delete, getString(R.string.file_transfer_delete_confirm, file.getName()),
                R.string.file_transfer_delete, () -> delete(file));
        showDeletePrompt(dialog);
    }

    private void showDeletePrompt(Dialog dialog) {
        dismissDeletePrompt();
        deletePrompt = dialog;
        dialog.setOnDismissListener(ignored -> { if (deletePrompt == dialog) deletePrompt = null; });
        dialog.show();
    }

    private void dismissDeletePrompt() {
        Dialog dialog = deletePrompt;
        deletePrompt = null;
        if (dialog != null) dialog.dismiss();
    }

    private void delete(File file) {
        ReceivedFiles saved = storage;
        if (saved == null || deletingFiles.contains(file)) return;
        if (file.equals(sessionApk)) {
            Toast.makeText(this, R.string.file_transfer_delete_installing, Toast.LENGTH_LONG).show();
            return;
        }
        deletingFiles.add(file);
        int position = adapter.entries.indexOf(file);
        if (position >= 0) adapter.notifyItemChanged(position);
        disk.execute(() -> {
            int message;
            try {
                saved.delete(file);
                message = R.string.file_transfer_deleted;
            } catch (java.io.IOException | SecurityException failure) {
                Log.w(TAG, "Cannot delete received file", failure);
                message = R.string.file_transfer_delete_failed;
            }
            int result = message;
            main.post(() -> {
                deletingFiles.remove(file);
                if (!active || isDestroyed()) return;
                int index = adapter.entries.indexOf(file);
                if (index >= 0) adapter.notifyItemChanged(index);
                reloadFiles(file);
                Toast.makeText(this, result, Toast.LENGTH_SHORT).show();
            });
        });
    }

    private void confirmClear() {
        if (storage == null || clearingFiles || !deletingFiles.isEmpty() || deletePrompt != null) return;
        if (sessionApk != null) {
            Toast.makeText(this, R.string.file_transfer_delete_installing, Toast.LENGTH_LONG).show();
            return;
        }
        Dialog dialog = GlassInfoDialog.createConfirmation(this, R.string.file_transfer_clear, getString(R.string.file_transfer_clear_confirm),
                R.string.file_transfer_clear, this::clearFiles);
        showDeletePrompt(dialog);
    }

    private void clearFiles() {
        ReceivedFiles saved = storage;
        if (saved == null || clearingFiles || !deletingFiles.isEmpty()) return;
        if (sessionApk != null) {
            Toast.makeText(this, R.string.file_transfer_delete_installing, Toast.LENGTH_LONG).show();
            return;
        }
        clearingFiles = true;
        clear.setEnabled(false);
        disk.execute(() -> {
            int message;
            try {
                saved.clear();
                message = R.string.file_transfer_cleared;
            } catch (java.io.IOException | SecurityException failure) {
                Log.w(TAG, "Cannot clear received files", failure);
                message = R.string.file_transfer_delete_failed;
            }
            int result = message;
            main.post(() -> {
                clearingFiles = false;
                if (!active || isDestroyed()) return;
                clear.setEnabled(true);
                reloadFiles(null, true);
                Toast.makeText(this, result, Toast.LENGTH_SHORT).show();
            });
        });
    }

    @Override protected void onStop() {
        active = false;
        generation++;
        dismissDeletePrompt();
        if (receiver != null) receiver.close();
        receiver = null;
        listening(false);
        if (dotPulse != null) dotPulse.cancel();
        super.onStop();
    }

    @Override protected void onDestroy() {
        dismissDeletePrompt();
        installHandoff.close();
        closeInstallSession();
        if (ApkInstaller.sessionsSupported()) unregisterReceiver(installResult);
        disk.close();
        super.onDestroy();
    }

    private void open(File file) {
        if (clearingFiles || deletingFiles.contains(file)) return;
        if (!file.isFile()) { reloadFiles(); return; }
        String name = file.getName();
        String extension = extension(name);
        boolean apk = extension.equals("apk");
        closeInstallSession();
        ProductEvents.send(this, "file_transfer", "step", "open", "kind", fileKind(name));
        if (apk && ApkInstaller.askPermission(this, "file_transfer")) {
            Toast.makeText(this, R.string.file_transfer_install_permission, Toast.LENGTH_LONG).show();
            return;
        }
        if (apk) {
            // A session skips the vendor's file-based install screen; the screen is the fallback (see ApkInstaller).
            sessionApk = file;
            installSession = ApkInstaller.install(this, file, disk, ApkInstaller.ACTION_RESULT,
                    () -> installHandoff.whenResumed(this::installOnScreen), this::closeInstallSession);
            return;
        }
        try {
            Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".updates", file);
            String mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension);
            Intent open = new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, mime == null ? "application/octet-stream" : mime)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            open.setClipData(ClipData.newRawUri(name, uri));
            startActivity(open);
        } catch (RuntimeException unavailable) {
            Toast.makeText(this, R.string.file_transfer_open_failed, Toast.LENGTH_LONG).show();
        }
    }

    /** File type for events: apk, image, video, audio or other (never the name). */
    static String fileKind(String name) {
        switch (extension(name)) {
            case "apk": return "apk";
            case "jpg": case "jpeg": case "png": case "gif": case "webp": case "bmp": case "heic": return "image";
            case "mp4": case "mkv": case "avi": case "mov": case "ts": case "flv": case "webm": case "m4v": return "video";
            case "mp3": case "flac": case "aac": case "wav": case "m4a": case "ogg": return "audio";
            default: return "other";
        }
    }

    private static String extension(String name) {
        int dot = name.lastIndexOf('.');
        return dot >= 0 ? name.substring(dot + 1).toLowerCase(Locale.ROOT) : "";
    }

    /** One hue per kind of file, so a long list can be read at a glance from the sofa. */
    private static int kindColor(String extension) {
        switch (extension) {
            case "apk": case "xapk": case "apks":
                return 0xFF86E3B2;
            case "mp4": case "mkv": case "mov": case "avi": case "ts": case "flv": case "webm": case "m4v": case "wmv":
                return 0xFFFFA08A;
            case "jpg": case "jpeg": case "png": case "gif": case "webp": case "bmp": case "heic":
                return 0xFFFFCD7A;
            case "mp3": case "flac": case "wav": case "aac": case "m4a": case "ogg":
                return 0xFF9CD4FF;
            default:
                return 0xFFC9D0DB;
        }
    }

    private static String kindLabel(String extension) {
        if (extension.isEmpty()) return "FILE";
        return (extension.length() > 4 ? extension.substring(0, 4) : extension).toUpperCase(Locale.ROOT);
    }

    private final class FilesAdapter extends RecyclerView.Adapter<FileHolder> {
        private List<File> entries = new ArrayList<>();

        void replace(List<File> next) {
            List<File> old = entries;
            boolean fileHadFocus = fileList.hasFocus();
            boolean clearHadFocus = clear.hasFocus();
            DiffUtil.DiffResult changes = DiffUtil.calculateDiff(new DiffUtil.Callback() {
                @Override public int getOldListSize() { return old.size(); }
                @Override public int getNewListSize() { return next.size(); }
                @Override public boolean areItemsTheSame(int a, int b) { return old.get(a).equals(next.get(b)); }
                @Override public boolean areContentsTheSame(int a, int b) { return true; }
            });
            entries = next;
            changes.dispatchUpdatesTo(this);
            emptyState.setVisibility(entries.isEmpty() ? View.VISIBLE : View.GONE);
            count.setText(String.valueOf(entries.size()));
            count.setVisibility(entries.isEmpty() ? View.GONE : View.VISIBLE);
            clear.setVisibility(entries.isEmpty() ? View.GONE : View.VISIBLE);
            clear.setEnabled(!clearingFiles);
            if (entries.isEmpty() && (fileHadFocus || clearHadFocus))
                findViewById(R.id.file_transfer_back).requestFocus();
            // New uploads should be visible without moving a focus the user is already navigating.
            if (!fileList.hasFocus() && !entries.isEmpty()) fileList.setSelectedPosition(0);
        }

        @Override public FileHolder onCreateViewHolder(ViewGroup parent, int type) {
            LinearLayout row = new LinearLayout(FileTransferActivity.this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), dp(10), dp(20), dp(10));
            row.setFocusable(false);
            row.setClickable(false);
            row.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
            CompatApi.disableDefaultFocusHighlight(row);
            row.setBackground(pill(16, 0x09FFFFFF, 0x0FFFFFFF));
            // Leanback requires its own GridLayoutManager.LayoutParams subclass, including on inserts.
            RecyclerView.LayoutParams params = ((RecyclerView) parent).getLayoutManager().generateDefaultLayoutParams();
            params.width = ViewGroup.LayoutParams.MATCH_PARENT;
            params.height = dp(64);
            row.setLayoutParams(params);
            TextView badge = text("", 10.5f, INK, true);
            badge.setGravity(Gravity.CENTER);
            row.addView(badge, new LinearLayout.LayoutParams(dp(42), dp(42)));
            LinearLayout words = column();
            TextView name = text("", 15, SOFT, true);
            name.setSingleLine();
            name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            TextView meta = text("", 11.5f, FAINT, false);
            words.addView(name);
            words.addView(meta, gap(-1, -2, 6));
            LinearLayout.LayoutParams wordsParams = new LinearLayout.LayoutParams(0, -2, 1);
            wordsParams.leftMargin = dp(14);
            row.addView(words, wordsParams);
            TextView open = button(R.string.file_transfer_open, null);
            open.setMinWidth(dp(64));
            open.setPadding(dp(12), 0, dp(12), 0);
            LinearLayout.LayoutParams openParams = new LinearLayout.LayoutParams(-2, dp(36));
            openParams.leftMargin = dp(16);
            row.addView(open, openParams);
            TextView delete = button(R.string.file_transfer_delete, null);
            delete.setMinWidth(dp(64));
            delete.setPadding(dp(12), 0, dp(12), 0);
            delete.setTextColor(new ColorStateList(new int[][]{new int[]{android.R.attr.state_focused}, new int[]{}},
                    new int[]{DARK, 0xFFFFABAB}));
            LinearLayout.LayoutParams deleteParams = new LinearLayout.LayoutParams(-2, dp(36));
            deleteParams.leftMargin = dp(12);
            row.addView(delete, deleteParams);
            FileHolder holder = new FileHolder(row, badge, name, meta, open, delete);
            for (TextView action : new TextView[]{open, delete}) {
                View.OnFocusChangeListener animate = action.getOnFocusChangeListener();
                action.setOnFocusChangeListener((view, focused) -> {
                    if (animate != null) animate.onFocusChange(view, focused);
                    holder.paint(open.hasFocus() || delete.hasFocus());
                });
            }
            return holder;
        }

        @Override public void onBindViewHolder(FileHolder holder, int position) {
            File file = entries.get(position);
            String extension = extension(file.getName());
            holder.color = kindColor(extension);
            holder.badge.setText(kindLabel(extension));
            holder.paint(holder.itemView.hasFocus());
            holder.name.setText(file.getName());
            holder.meta.setText(Formatter.formatShortFileSize(FileTransferActivity.this, file.length()) + "  ·  "
                    + DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT,
                    CompatApi.locale(getResources().getConfiguration())).format(new Date(file.lastModified())));
            holder.open.setContentDescription(getString(R.string.file_transfer_open_description, file.getName()));
            holder.open.setOnClickListener(v -> open(file));
            holder.delete.setEnabled(!deletingFiles.contains(file));
            holder.delete.setAlpha(deletingFiles.contains(file) ? .4f : 1f);
            holder.delete.setContentDescription(getString(R.string.file_transfer_delete_description, file.getName()));
            holder.delete.setOnClickListener(v -> confirmDelete(file));
        }
        @Override public int getItemCount() { return entries.size(); }
    }

    private final class FileHolder extends RecyclerView.ViewHolder {
        final TextView badge, name, meta, open, delete;
        int color = 0xFFC9D0DB;
        FileHolder(View item, TextView badge, TextView name, TextView meta, TextView open, TextView delete) {
            super(item);
            this.badge = badge;
            this.name = name;
            this.meta = meta;
            this.open = open;
            this.delete = delete;
        }
        /** A tinted chip at rest; a solid one on the white focused row. */
        void paint(boolean focused) {
            itemView.setBackground(round(focused ? 0x14FFFFFF : 0x09FFFFFF,
                    focused ? 0x33FFFFFF : 0x0FFFFFFF, 16));
            name.setTextColor(focused ? INK : SOFT);
            meta.setTextColor(focused ? MUTED : FAINT);
            badge.setBackground(round(focused ? color : (color & 0x00FFFFFF) | 0x1F000000, 0, 13));
            badge.setTextColor(focused ? DARK : (color & 0x00FFFFFF) | 0xB3000000);
        }
    }

    private LinearLayout column() {
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(LinearLayout.VERTICAL);
        view.setClipChildren(false);
        view.setClipToPadding(false);
        return view;
    }
    private TextView text(String label, float size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(label);
        view.setTextSize(size * scale);
        view.setTextColor(color);
        view.setTypeface(bold ? medium : regular);
        view.setIncludeFontPadding(false);
        return view;
    }
    private TextView button(int label, View.OnClickListener click) {
        TextView view = text(getString(label), 14, INK, true);
        view.setGravity(Gravity.CENTER);
        view.setMinWidth(dp(104));
        view.setPadding(dp(26), 0, dp(26), 0);
        view.setFocusable(true);
        view.setClickable(true);
        view.setBackground(pill(22, 0x1AFFFFFF, 0x29FFFFFF));
        CompatApi.disableDefaultFocusHighlight(view);
        view.setTextColor(new ColorStateList(new int[][]{new int[]{android.R.attr.state_focused}, new int[]{}}, new int[]{DARK, INK}));
        view.setOnFocusChangeListener((v, focused) ->
                v.animate().scaleX(focused ? 1.05f : 1).scaleY(focused ? 1.05f : 1).setDuration(160).start());
        view.setOnClickListener(click);
        return view;
    }
    private StateListDrawable pill(int radius, int fill, int border) {
        StateListDrawable drawable = new StateListDrawable();
        drawable.addState(new int[]{android.R.attr.state_focused}, round(0xF7FFFFFF, 0, radius));
        drawable.addState(new int[]{}, round(fill, border, radius));
        return drawable;
    }
    private GradientDrawable round(int fill, int border, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setCornerRadius(dp(radius));
        if (border != 0) drawable.setStroke(Math.max(1, px(1)), border);
        return drawable;
    }
    private GradientDrawable oval(int fill) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.OVAL);
        drawable.setColor(fill);
        return drawable;
    }
    private LinearLayout.LayoutParams gap(int width, int height, int top) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(width, height);
        params.topMargin = dp(top);
        return params;
    }
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density * scale); }
    private int px(float value) { return Math.round(value * getResources().getDisplayMetrics().density * scale); }
}
