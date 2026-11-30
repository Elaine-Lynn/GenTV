package com.gentv.tv;

import android.app.Activity;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.text.format.Formatter;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.MimeTypeMap;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.FileProvider;
import androidx.leanback.widget.BaseGridView;
import androidx.leanback.widget.VerticalGridView;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;

import java.io.File;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Receive files from a phone or computer while this page is visible; opening files stays a user action. */
public final class FileTransferActivity extends Activity {
    private static final int INK = 0xFFF5F7FA, MUTED = 0xAADDDFE6, DARK = 0xFF15191F;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService disk = Executors.newSingleThreadExecutor();
    private final FilesAdapter adapter = new FilesAdapter();
    private ReceivedFiles storage;
    private LanFileReceiver receiver;
    private volatile boolean active;
    private volatile int generation;
    private float scale;
    private Typeface medium, regular;
    private ImageView qr;
    private TextView address, status, detail, empty, location;
    private ProgressBar progress;
    private VerticalGridView fileList;

    @Override protected void attachBaseContext(Context base) { super.attachBaseContext(LauncherLocale.wrap(base)); }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        scale = Math.max(.65f, Math.min(1f, getResources().getDisplayMetrics().heightPixels
                / getResources().getDisplayMetrics().density / 720f));
        medium = UiFont.get(this, R.string.font_medium);
        regular = UiFont.get(this, R.string.font_regular);
        build();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN
                && event.getKeyCode() == KeyEvent.KEYCODE_DPAD_UP
                && fileList != null && fileList.hasFocus()) {
            View focused = getCurrentFocus();
            RecyclerView.ViewHolder holder = focused == null ? null : fileList.findContainingViewHolder(focused);
            if (holder != null && holder.getBindingAdapterPosition() == 0) {
                return findViewById(R.id.file_transfer_back).requestFocus();
            }
        }
        return super.dispatchKeyEvent(event);
    }

    private void build() {
        FrameLayout root = new FrameLayout(this);
        root.setClipChildren(false);
        root.setClipToPadding(false);
        root.setBackground(new SettingsBackdrop());

        LinearLayout content = column();
        content.setPadding(dp(44), dp(32), dp(44), dp(24));
        root.addView(content, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout heading = new LinearLayout(this);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        heading.addView(text(getString(R.string.file_transfer_title), 28, INK, true), new LinearLayout.LayoutParams(0, -2, 1));
        TextView back = button(R.string.file_transfer_back, v -> finish());
        back.setId(R.id.file_transfer_back);
        heading.addView(back, new LinearLayout.LayoutParams(dp(96), dp(42)));
        content.addView(heading);
        content.addView(text(getString(R.string.file_transfer_subtitle), 13, MUTED, false), gap(-1, -2, 7));

        LinearLayout body = new LinearLayout(this);
        body.setClipChildren(false);
        body.setClipToPadding(false);
        content.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout connection = column();
        connection.setPadding(dp(24), dp(22), dp(24), dp(20));
        connection.setBackground(QuickSettingsGlass.dialogSurface(dp(24), dp(1)));
        LinearLayout.LayoutParams connectionParams = new LinearLayout.LayoutParams(dp(324), -1);
        connectionParams.topMargin = dp(22);
        body.addView(connection, connectionParams);

        FrameLayout code = new FrameLayout(this);
        code.setPadding(dp(10), dp(10), dp(10), dp(10));
        code.setBackground(round(Color.WHITE, 0, 17));
        qr = new ImageView(this);
        qr.setContentDescription(getString(R.string.file_transfer_connect));
        code.addView(qr, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout.LayoutParams codeParams = new LinearLayout.LayoutParams(dp(176), dp(176));
        codeParams.gravity = Gravity.CENTER_HORIZONTAL;
        connection.addView(code, codeParams);
        TextView connect = text(getString(R.string.file_transfer_connect), 12, MUTED, false);
        connect.setGravity(Gravity.CENTER);
        connection.addView(connect, gap(-1, -2, 12));
        address = text("", 12, INK, false);
        address.setId(R.id.file_transfer_address);
        address.setTextIsSelectable(false);
        address.setGravity(Gravity.CENTER);
        connection.addView(address, gap(-1, -2, 6));
        status = text(getString(R.string.file_transfer_waiting), 14, INK, true);
        status.setId(R.id.file_transfer_status);
        status.setMaxLines(2);
        status.setEllipsize(TextUtils.TruncateAt.END);
        connection.addView(status, gap(-1, -2, 20));
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        progress.setVisibility(View.INVISIBLE);
        if (Build.VERSION.SDK_INT >= 21) progress.setProgressTintList(ColorStateList.valueOf(0xFF9CD4FF));
        connection.addView(progress, gap(-1, dp(5), 9));
        detail = text("", 11, MUTED, false);
        connection.addView(detail, gap(-1, -2, 6));
        connection.addView(text(getString(R.string.file_transfer_limit,
                Formatter.formatShortFileSize(this, ReceivedFiles.MAX_BYTES)), 11, MUTED, false), gap(-1, -2, 14));
        View spacer = new View(this);
        connection.addView(spacer, new LinearLayout.LayoutParams(1, 0, 1));
        TextView reconnect = button(R.string.file_transfer_retry, v -> restart());
        reconnect.setId(R.id.file_transfer_retry);
        connection.addView(reconnect, gap(-1, dp(40), 10));

        LinearLayout received = column();
        received.setPadding(dp(20), dp(22), 0, 0);
        body.addView(received, new LinearLayout.LayoutParams(0, -1, 1));
        received.addView(text(getString(R.string.file_transfer_files), 19, INK, true));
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
        received.addView(files, new LinearLayout.LayoutParams(-1, 0, 1));
        VerticalGridView list = new VerticalGridView(this);
        fileList = list;
        list.setId(R.id.file_transfer_files);
        list.setNumColumns(1);
        list.setVerticalSpacing(dp(10));
        list.setPadding(dp(10), dp(18), dp(10), dp(16));
        list.setClipToPadding(false);
        list.setClipChildren(false);
        list.setHasFixedSize(true);
        list.setItemAnimator(null);
        list.setWindowAlignment(BaseGridView.WINDOW_ALIGN_BOTH_EDGE);
        list.setWindowAlignmentOffsetPercent(50);
        list.setItemAlignmentOffsetPercent(50);
        list.setAdapter(adapter);
        files.addView(list, new FrameLayout.LayoutParams(-1, -1));
        empty = text(getString(R.string.file_transfer_empty) + "\n\n" + getString(R.string.file_transfer_empty_hint), 15, MUTED, false);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(dp(40), 0, dp(40), 0);
        files.addView(empty, new FrameLayout.LayoutParams(-1, -1));
        location = text("", 10, 0x85DDE3ED, false);
        location.setMaxLines(2);
        content.addView(location, gap(-1, -2, 12));
        setContentView(root);
        back.requestFocus();
    }

    @Override protected void onStart() { super.onStart(); active = true; restart(); }

    private void restart() {
        if (receiver != null) receiver.close();
        receiver = null;
        int request = ++generation;
        qr.setImageDrawable(null);
        address.setText("");
        detail.setText("");
        progress.setVisibility(View.INVISIBLE);
        String host = TvLan.localAddress();
        if (host == null) {
            status.setText(R.string.file_transfer_no_network);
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
                    main.post(() -> { if (current(request)) status.setText(R.string.file_transfer_unavailable); });
                }
            });
            return;
        }
        status.setText(R.string.file_transfer_waiting);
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
                            status.setText(getString(R.string.file_transfer_receiving, name));
                            progress.setVisibility(View.VISIBLE);
                            progress.setProgress(total == 0 ? 0 : (int) Math.min(99, received * 100 / total));
                            detail.setText(getString(R.string.file_transfer_progress,
                                    Formatter.formatShortFileSize(FileTransferActivity.this, received),
                                    Formatter.formatShortFileSize(FileTransferActivity.this, total)));
                        });
                    }
                    @Override public void received(File file) {
                        main.post(() -> {
                            if (!current(request)) return;
                            status.setText(getString(R.string.file_transfer_received, file.getName()));
                            progress.setProgress(100);
                            String size = Formatter.formatShortFileSize(FileTransferActivity.this, file.length());
                            detail.setText(getString(R.string.file_transfer_progress, size, size));
                            reloadFiles();
                        });
                    }
                    @Override public void failed(String name, String reason) {
                        main.post(() -> { if (current(request)) status.setText(R.string.file_transfer_interrupted); });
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
                    address.setText(ready.url());
                    location.setText(getString(R.string.file_transfer_location, saved.directory().getAbsolutePath()));
                    adapter.replace(previous);
                    ready.start();
                });
            } catch (Exception | OutOfMemoryError failure) {
                if (candidate != null) candidate.close();
                main.post(() -> { if (current(request)) status.setText(R.string.file_transfer_unavailable); });
            }
        });
    }

    private boolean current(int request) { return active && request == generation && !isDestroyed(); }

    private ReceivedFiles openStorage() throws java.io.IOException {
        // App-owned external storage needs no broad storage permission from KitKat onward.
        File external = Build.VERSION.SDK_INT >= 19 ? getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) : null;
        return new ReceivedFiles(new File(external != null ? external : getFilesDir(), "received"));
    }

    private void reloadFiles() {
        ReceivedFiles saved = storage;
        if (saved == null) return;
        disk.execute(() -> {
            List<File> entries = saved.recent();
            main.post(() -> { if (!isDestroyed()) adapter.replace(entries); });
        });
    }

    @Override protected void onStop() {
        active = false;
        generation++;
        if (receiver != null) receiver.close();
        receiver = null;
        super.onStop();
    }

    @Override protected void onDestroy() { disk.shutdownNow(); super.onDestroy(); }

    private void open(File file) {
        if (!file.isFile()) { reloadFiles(); return; }
        String name = file.getName();
        int dot = name.lastIndexOf('.');
        String extension = dot >= 0 ? name.substring(dot + 1).toLowerCase(Locale.ROOT) : "";
        boolean apk = extension.equals("apk");
        if (apk && Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
            Toast.makeText(this, R.string.file_transfer_install_permission, Toast.LENGTH_LONG).show();
            try { startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName()))); }
            catch (RuntimeException unavailable) { Toast.makeText(this, R.string.file_transfer_open_failed, Toast.LENGTH_LONG).show(); }
            return;
        }
        String mime = apk ? "application/vnd.android.package-archive" : MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension);
        try {
            Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".updates", file);
            @SuppressWarnings("deprecation")
            Intent open = new Intent(apk ? Intent.ACTION_INSTALL_PACKAGE : Intent.ACTION_VIEW)
                    .setDataAndType(uri, mime == null ? "application/octet-stream" : mime)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            // Some vendor installers crash in their own UI. Keep their task separate from the receiver.
            if (apk) open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            open.setClipData(ClipData.newRawUri(name, uri));
            startActivity(open);
        } catch (RuntimeException unavailable) {
            Toast.makeText(this, R.string.file_transfer_open_failed, Toast.LENGTH_LONG).show();
        }
    }

    private final class FilesAdapter extends RecyclerView.Adapter<FileHolder> {
        private List<File> entries = new ArrayList<>();

        void replace(List<File> next) {
            List<File> old = entries;
            DiffUtil.DiffResult changes = DiffUtil.calculateDiff(new DiffUtil.Callback() {
                @Override public int getOldListSize() { return old.size(); }
                @Override public int getNewListSize() { return next.size(); }
                @Override public boolean areItemsTheSame(int a, int b) { return old.get(a).equals(next.get(b)); }
                @Override public boolean areContentsTheSame(int a, int b) { return true; }
            });
            entries = next;
            changes.dispatchUpdatesTo(this);
            empty.setVisibility(entries.isEmpty() ? View.VISIBLE : View.GONE);
            // New uploads should be visible without moving a focus the user is already navigating.
            if (!fileList.hasFocus() && !entries.isEmpty()) fileList.setSelectedPosition(0);
        }

        @Override public FileHolder onCreateViewHolder(ViewGroup parent, int type) {
            LinearLayout row = new LinearLayout(FileTransferActivity.this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(20), dp(14), dp(20), dp(14));
            row.setFocusable(true);
            row.setClickable(true);
            CompatApi.disableDefaultFocusHighlight(row);
            row.setBackground(pill());
            // Leanback requires its own GridLayoutManager.LayoutParams subclass, including on inserts.
            RecyclerView.LayoutParams params = ((RecyclerView) parent).getLayoutManager().generateDefaultLayoutParams();
            params.width = ViewGroup.LayoutParams.MATCH_PARENT;
            params.height = dp(82);
            row.setLayoutParams(params);
            LinearLayout words = column();
            TextView name = text("", 16, INK, true);
            name.setSingleLine();
            name.setEllipsize(TextUtils.TruncateAt.END);
            TextView meta = text("", 11, MUTED, false);
            words.addView(name);
            words.addView(meta, gap(-1, -2, 6));
            row.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
            TextView hint = text(getString(R.string.file_transfer_row_hint), 11, MUTED, false);
            row.addView(hint, gap(-2, -2, 0));
            row.setOnFocusChangeListener((v, focused) -> {
                name.setTextColor(focused ? DARK : INK);
                meta.setTextColor(focused ? 0x9915191F : MUTED);
                hint.setTextColor(focused ? 0x9915191F : MUTED);
                v.animate().scaleX(focused ? 1.018f : 1).scaleY(focused ? 1.018f : 1).setDuration(140).start();
            });
            return new FileHolder(row, name, meta);
        }

        @Override public void onBindViewHolder(FileHolder holder, int position) {
            File file = entries.get(position);
            holder.name.setText(file.getName());
            holder.meta.setText(Formatter.formatShortFileSize(FileTransferActivity.this, file.length()) + "  ·  "
                    + DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT,
                    CompatApi.locale(getResources().getConfiguration())).format(new Date(file.lastModified())));
            holder.itemView.setOnClickListener(v -> open(file));
        }
        @Override public int getItemCount() { return entries.size(); }
    }

    private static final class FileHolder extends RecyclerView.ViewHolder {
        final TextView name, meta;
        FileHolder(View item, TextView name, TextView meta) { super(item); this.name = name; this.meta = meta; }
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
        TextView view = text(getString(label), 13, INK, true);
        view.setGravity(Gravity.CENTER);
        view.setFocusable(true);
        view.setClickable(true);
        view.setBackground(pill());
        CompatApi.disableDefaultFocusHighlight(view);
        view.setTextColor(new ColorStateList(new int[][]{new int[]{android.R.attr.state_focused}, new int[]{}}, new int[]{DARK, INK}));
        view.setOnClickListener(click);
        return view;
    }
    private StateListDrawable pill() {
        StateListDrawable drawable = new StateListDrawable();
        drawable.addState(new int[]{android.R.attr.state_focused}, round(0xF7FFFFFF, 0, 17));
        drawable.addState(new int[]{}, round(0x22FFFFFF, 0x25FFFFFF, 17));
        return drawable;
    }
    private GradientDrawable round(int fill, int border, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setCornerRadius(dp(radius));
        if (border != 0) drawable.setStroke(Math.max(1, dp(1)), border);
        return drawable;
    }
    private LinearLayout.LayoutParams gap(int width, int height, int top) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(width, height);
        params.topMargin = dp(top);
        return params;
    }
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density * scale); }
}
