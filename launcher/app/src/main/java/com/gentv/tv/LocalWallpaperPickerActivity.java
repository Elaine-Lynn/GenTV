package com.gentv.tv;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.animation.DecelerateInterpolator;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.RequiresApi;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Future;

/** Remote-friendly browser for shared storage, removable volumes and the system document picker. */
public final class LocalWallpaperPickerActivity extends Activity {
    static final String EXTRA_FILE_PATH = "com.gentv.tv.wallpaper.FILE_PATH";
    static final String EXTRA_FILE_ROOT = "com.gentv.tv.wallpaper.FILE_ROOT";
    private static final int STORAGE_PERMISSION = 12;
    private static final int OPEN_DOCUMENT = 13;
    private static final int POLL_MS = 4000;
    private static final long SCAN_TIMEOUT_MS = 8_000;
    private static final PageWorker SCANS = PageWorker.bounded(4);
    private static final PageWorker MOUNT_PROBES = PageWorker.bounded(4);
    private static final int RECENT_MOUNTS = 16;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final WallpaperLoad<WallpaperStorage.Result> load = new WallpaperLoad<>(handler::post);
    private final LinkedHashMap<String, WallpaperVolumes.MountEvent> mountEvents = new LinkedHashMap<>();
    private List<WallpaperStorage.Entry> entries = Collections.emptyList();
    private WallpaperStorage storage;
    private WallpaperVolumes.Volume volume;
    private String folder = "";
    private RecyclerView grid;
    private TextView path, status, permissionStatus;
    private View refresh, permission, systemPicker;
    private Future<?> pending;
    private CancellationSignal scanSignal;
    private Future<?> probe;
    private CancellationSignal probeSignal;
    private Runnable scanTimeout;
    private WallpaperStorage.Stamp mountStamp;
    private ViewTreeObserver.OnPreDrawListener focusRestore;
    private long seq;
    private boolean active, asked, refused;
    private String requestedFocus;
    private boolean navigating;

    private final Runnable storageCheck = new Runnable() {
        @Override public void run() {
            if (!active) return;
            if (pending == null && (probe == null || probe.isDone())) probeMounts();
            handler.postDelayed(this, POLL_MS);
        }
    };
    private final BroadcastReceiver storageReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            Uri data = intent.getData();
            String mount = data == null ? null : data.getPath();
            String action = intent.getAction();
            if (mount != null && mount.startsWith("/") && mount.length() > 1 && !Intent.ACTION_MEDIA_EJECT.equals(action)) {
                mountEvents.remove(mount);
                mountEvents.put(mount, new WallpaperVolumes.MountEvent(mount, Intent.ACTION_MEDIA_MOUNTED.equals(action)));
                if (mountEvents.size() > RECENT_MOUNTS) {
                    mountEvents.remove(mountEvents.keySet().iterator().next());
                }
            }
            refresh();
        }
    };

    @Override protected void attachBaseContext(Context base) {
        super.attachBaseContext(LauncherLocale.wrap(base));
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_local_wallpaper_picker);
        storage = new WallpaperStorage(getApplicationContext());
        WallpaperBackdrop.applyImage(this, findViewById(R.id.wallpaper));
        path = findViewById(R.id.path);
        status = findViewById(R.id.empty);
        permissionStatus = findViewById(R.id.storagePermissionStatus);
        grid = findViewById(R.id.files);
        grid.setLayoutManager(new GridLayoutManager(this, 5));
        grid.setClipChildren(false);
        grid.setClipToPadding(false);
        grid.setItemAnimator(null);
        grid.setAdapter(new FilesAdapter());
        refresh = findViewById(R.id.refreshStorage);
        refresh.setOnClickListener(view -> refresh());
        permission = findViewById(R.id.allowStorage);
        permission.setOnClickListener(view -> requestStorage());
        systemPicker = findViewById(R.id.systemPicker);
        systemPicker.setVisibility(Build.VERSION.SDK_INT >= 19 ? View.VISIBLE : View.GONE);
        systemPicker.setOnClickListener(view -> openSystemPicker());
        asked = state != null && state.getBoolean("storageAsked");
        refused = state != null && state.getBoolean("storageRefused");
        refresh.requestFocus();
        showStatus(R.string.wallpaper_picker_loading);
    }

    @Override protected void onStart() {
        super.onStart();
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_MEDIA_MOUNTED);
        filter.addAction(Intent.ACTION_MEDIA_EJECT);
        filter.addAction(Intent.ACTION_MEDIA_UNMOUNTED);
        filter.addAction(Intent.ACTION_MEDIA_REMOVED);
        filter.addAction(Intent.ACTION_MEDIA_BAD_REMOVAL);
        filter.addDataScheme("file");
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(storageReceiver, filter, Context.RECEIVER_EXPORTED);
        else registerReceiver(storageReceiver, filter);
    }

    @Override protected void onResume() {
        super.onResume();
        active = true;
        refresh();
        handler.postDelayed(storageCheck, POLL_MS);
        if (!asked && storageAccess().needsPermission()) requestStorage();
    }

    @Override protected void onPause() {
        active = false;
        cancelScan();
        cancelProbe();
        clearFocusRestore();
        handler.removeCallbacks(storageCheck);
        super.onPause();
    }

    @Override protected void onStop() {
        unregisterReceiver(storageReceiver);
        super.onStop();
    }

    @Override protected void onDestroy() {
        cancelScan();
        cancelProbe();
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override protected void onSaveInstanceState(@NonNull Bundle state) {
        state.putBoolean("storageAsked", asked);
        state.putBoolean("storageRefused", refused);
        super.onSaveInstanceState(state);
    }

    private WallpaperStorage.Access storageAccess() {
        if (Build.VERSION.SDK_INT >= 33) {
            boolean images = checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED;
            boolean videos = checkSelfPermission(Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED;
            boolean selected = Build.VERSION.SDK_INT >= 34 && checkSelfPermission(
                    Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED;
            return new WallpaperStorage.Access(images, videos, selected);
        }
        boolean granted = Build.VERSION.SDK_INT < 23 || checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
        return new WallpaperStorage.Access(granted, granted, false);
    }

    private void requestStorage() {
        if (Build.VERSION.SDK_INT < 23) return;
        WallpaperStorage.Access access = storageAccess();
        if (!access.needsPermission()) return;
        String[] permissions;
        if (Build.VERSION.SDK_INT >= 34) {
            permissions = new String[]{Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO,
                    Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED};
        } else if (Build.VERSION.SDK_INT >= 33) {
            permissions = new String[]{Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO};
        } else {
            permissions = new String[]{Manifest.permission.READ_EXTERNAL_STORAGE};
        }
        boolean rationale = false;
        for (String name : permissions) rationale |= shouldShowRequestPermissionRationale(name);
        if (refused && !access.selected() && !rationale) {
            try {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", getPackageName(), null)));
                return;
            } catch (ActivityNotFoundException | SecurityException unavailable) {
                // Some TVs hide app details. Keep the system picker and retry available.
            }
        }
        asked = true;
        requestPermissions(permissions, STORAGE_PERMISSION);
    }

    @Override public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
            @NonNull int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode != STORAGE_PERMISSION) return;
        for (int result : results) refused |= result != PackageManager.PERMISSION_GRANTED;
        refresh();
    }

    @RequiresApi(19)
    private static Intent systemPickerIntent() {
        return new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
    }

    private void openSystemPicker() {
        if (Build.VERSION.SDK_INT < 19) return;
        try {
            startActivityForResult(systemPickerIntent(), OPEN_DOCUMENT);
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            refresh.requestFocus();
            systemPicker.setVisibility(View.GONE);
            Toast.makeText(this, R.string.wallpaper_picker_system_unavailable, Toast.LENGTH_SHORT).show();
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != OPEN_DOCUMENT || result != RESULT_OK || data == null || data.getData() == null) return;
        setResult(RESULT_OK, new Intent().setData(data.getData()).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        finish();
    }

    private void refresh() {
        if (!active || isFinishing()) return;
        cancelScan();
        cancelProbe();
        long request = load.begin();
        seq = request;
        CancellationSignal signal = new CancellationSignal();
        scanSignal = signal;
        WallpaperVolumes.Volume target = volume;
        String relative = folder;
        scanTimeout = () -> {
            if (!load.finish(request)) return;
            cancelScan();
            endScan(R.string.wallpaper_picker_timeout);
        };
        handler.postDelayed(scanTimeout, SCAN_TIMEOUT_MS);
        try {
            if (entries.isEmpty()) showStatus(R.string.wallpaper_picker_loading);
            WallpaperStorage.Access access = storageAccess();
            updatePermissionUi(access);
            List<WallpaperVolumes.MountEvent> events = new ArrayList<>(mountEvents.values());
            pending = SCANS.submit(scanJob(new WeakReference<>(this), load, request, storage,
                    target, relative, access, events, signal));
        } catch (RejectedExecutionException busy) {
            load.finish(request);
            clearScan();
            endScan(R.string.wallpaper_picker_busy);
        } catch (Throwable error) {
            cancelScan();
            failScan(error);
        }
    }

    private static Runnable scanJob(WeakReference<LocalWallpaperPickerActivity> owner, WallpaperLoad<WallpaperStorage.Result> load,
                                    long request, WallpaperStorage storage, WallpaperVolumes.Volume target, String relative,
                                    WallpaperStorage.Access access, List<WallpaperVolumes.MountEvent> events, CancellationSignal signal) {
        return () -> load.run(request, () -> storage.scan(target, relative, access, events, signal,
                part -> load.publish(request, () -> {
                    LocalWallpaperPickerActivity page = owner.get();
                    if (page != null) page.render(part, false);
                })), (result, error) -> {
                    LocalWallpaperPickerActivity page = owner.get();
                    if (page == null) return;
                    page.clearScan();
                    if (error == null) {
                        page.mountStamp = result.stamp();
                        page.render(result, true);
                    } else page.failScan(error);
                });
    }

    private void failScan(Throwable error) {
        endScan(R.string.wallpaper_picker_scan_failed);
        android.util.Log.w("GenTV.Wallpaper", "Storage listing failed", error);
    }

    private void endScan(int message) {
        navigating = false;
        requestedFocus = null;
        clearFocusRestore();
        showStatus(entries.isEmpty() ? message : 0);
        if (getCurrentFocus() == null) focusEmptyAction();
    }

    private void probeMounts() {
        WallpaperStorage.Stamp baseline = mountStamp;
        if (baseline == null) return;
        long request = seq;
        WallpaperVolumes.Volume current = volume;
        List<WallpaperVolumes.MountEvent> events = new ArrayList<>(mountEvents.values());
        CancellationSignal signal = new CancellationSignal();
        try {
            probe = MOUNT_PROBES.submit(probeJob(new WeakReference<>(this), handler, storage, request,
                    baseline, current, events, signal));
            probeSignal = signal;
        } catch (RejectedExecutionException busy) {
            // A previous probe is still blocked. Broadcasts and manual refresh can still scan.
        }
    }

    private static Runnable probeJob(WeakReference<LocalWallpaperPickerActivity> owner, Handler ui,
                                     WallpaperStorage storage, long request, WallpaperStorage.Stamp baseline,
                                     WallpaperVolumes.Volume current, List<WallpaperVolumes.MountEvent> events,
                                     CancellationSignal signal) {
        return () -> {
            if (storage.mountsChanged(baseline, current, events, signal)) ui.post(() -> {
                LocalWallpaperPickerActivity page = owner.get();
                if (page != null && page.seq == request && page.active && page.probeSignal == signal) page.refresh();
            });
        };
    }

    private void cancelProbe() {
        CancellationSignal signal = probeSignal;
        probeSignal = null;
        PageWorker.cancel(probe, signal == null || probe == null || probe.isDone() ? null : signal::cancel);
        probe = null;
    }

    private void clearScan() {
        if (scanTimeout != null) handler.removeCallbacks(scanTimeout);
        scanTimeout = null;
        scanSignal = null;
        pending = null;
    }

    private void cancelScan() {
        load.invalidate();
        CancellationSignal signal = scanSignal;
        PageWorker.cancel(pending, signal == null || pending == null || pending.isDone() ? null : signal::cancel);
        clearScan();
    }

    private void updatePermissionUi(WallpaperStorage.Access access) {
        boolean needed = access.needsPermission();
        boolean lostFocus = !needed && permission.hasFocus();
        permission.setVisibility(needed ? View.VISIBLE : View.GONE);
        permissionStatus.setVisibility(needed ? View.VISIBLE : View.GONE);
        permissionStatus.setText(access.denied()
                ? refused ? R.string.wallpaper_picker_permission_denied : R.string.wallpaper_picker_permission_prompt
                : R.string.wallpaper_picker_permission_limited);
        if (lostFocus) focusEmptyAction();
    }

    private void navigate(WallpaperVolumes.Volume target, String relative, String focus) {
        navigating = true;
        requestedFocus = focus;
        volume = target;
        folder = relative;
        updatePath();
        showEntries(Collections.emptyList());
        showStatus(R.string.wallpaper_picker_loading);
        refresh();
    }

    private void updatePath() {
        String title = volume == null ? getString(R.string.wallpaper_picker_roots) : volumeName(volume);
        path.setText(folder.isEmpty() ? title : title + " / " + folder);
    }

    private String volumeName(WallpaperVolumes.Volume disk) {
        if (disk.primary()) return getString(R.string.wallpaper_picker_internal);
        if (disk.label() != null && !disk.label().isEmpty()) return disk.label();
        return disk.paths().isEmpty() ? disk.id() : new java.io.File(disk.paths().get(0)).getName();
    }

    private void render(WallpaperStorage.Result result, boolean terminal) {
        View focused = grid.getFocusedChild();
        int old = focused == null ? RecyclerView.NO_POSITION : grid.getChildAdapterPosition(focused);
        String key = requestedFocus;
        if (!navigating && key == null && old >= 0 && old < entries.size()) key = entries.get(old).key();
        boolean restore = focused != null || navigating || focusRestore != null || requestedFocus != null;
        boolean changedFolder = navigating;
        navigating = false;
        volume = result.volume();
        if (volume == null) folder = "";
        updatePath();
        showStatus(result.entries().isEmpty() ? switch (result.status()) {
            case NO_USB -> R.string.wallpaper_picker_no_usb;
            case EMPTY -> R.string.wallpaper_picker_empty;
            case DENIED -> R.string.wallpaper_picker_volume_denied;
            case RESTRICTED -> R.string.wallpaper_picker_restricted;
            case VOLUME_FAILED -> R.string.wallpaper_picker_scan_failed;
            case INDEX_TIMEOUT -> R.string.wallpaper_picker_index_timeout;
            case INDEX_LIMIT -> R.string.wallpaper_picker_index_limit;
            case INDEX_REPEATED -> R.string.wallpaper_picker_index_repeated;
            case INDEX_FAILED -> R.string.wallpaper_picker_index_failed;
            case READY -> 0;
        } : 0);
        if (result.removed()) Toast.makeText(this, R.string.wallpaper_picker_disconnected, Toast.LENGTH_SHORT).show();
        if (!changedFolder && requestedFocus == null && !entries.isEmpty() && entries.equals(result.entries())) return;
        showEntries(result.entries());
        int target = positionOf(entries, key);
        if (terminal && target < 0) requestedFocus = null;
        if (entries.isEmpty() || !restore) return;
        int next = target >= 0 ? target : changedFolder ? 0 : Math.max(0, Math.min(old, entries.size() - 1));
        String targetKey = target < 0 ? null : key;
        long request = seq;
        focusRestore = () -> {
            clearFocusRestore();
            if (request == seq && active) {
                RecyclerView.ViewHolder entry = grid.findViewHolderForAdapterPosition(next);
                if (entry != null && entry.itemView.findViewById(R.id.fileCard).requestFocus()
                        && targetKey != null && targetKey.equals(requestedFocus)) requestedFocus = null;
                if (terminal) requestedFocus = null;
            }
            return true;
        };
        grid.getViewTreeObserver().addOnPreDrawListener(focusRestore);
        grid.scrollToPosition(next);
    }

    static int positionOf(List<WallpaperStorage.Entry> entries, String key) {
        for (int index = 0; key != null && index < entries.size(); index++) {
            if (key.equals(entries.get(index).key())) return index;
        }
        return -1;
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN && requestedFocus != null) {
            switch (event.getKeyCode()) {
                case KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
                        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    requestedFocus = null;
                    clearFocusRestore();
                }
            }
        }
        return super.dispatchKeyEvent(event);
    }

    private void showEntries(List<WallpaperStorage.Entry> updated) {
        clearFocusRestore();
        entries = updated;
        boolean empty = entries.isEmpty();
        View focused = empty ? getCurrentFocus() : null;
        grid.setFocusable(!empty);
        grid.setVisibility(empty ? View.GONE : View.VISIBLE);
        grid.getAdapter().notifyDataSetChanged();
        if (empty && (focused == null || !keepsEmptyFocus(focused.getId(), focused.isShown(),
                focused.isEnabled(), focused.isFocusable()))) focusEmptyAction();
    }

    static boolean keepsEmptyFocus(int id, boolean shown, boolean enabled, boolean focusable) {
        return shown && enabled && focusable
                && (id == R.id.refreshStorage || id == R.id.allowStorage || id == R.id.systemPicker);
    }

    private void clearFocusRestore() {
        if (focusRestore != null && grid.getViewTreeObserver().isAlive()) {
            grid.getViewTreeObserver().removeOnPreDrawListener(focusRestore);
        }
        focusRestore = null;
    }

    private void focusEmptyAction() {
        findViewById(emptyAction(permission.getVisibility() == View.VISIBLE,
                systemPicker.getVisibility() == View.VISIBLE)).requestFocus();
    }

    static int emptyAction(boolean canAuthorize, boolean canUsePicker) {
        if (canAuthorize) return R.id.allowStorage;
        return canUsePicker ? R.id.systemPicker : R.id.refreshStorage;
    }

    private void showStatus(int message) {
        status.setVisibility(message == 0 ? View.GONE : View.VISIBLE);
        if (message != 0) status.setText(message);
    }

    @Override public void onBackPressed() {
        if (volume == null) { super.onBackPressed(); return; }
        if (folder.isEmpty()) navigate(null, "", volume.id());
        else {
            int split = folder.lastIndexOf('/');
            navigate(volume, split < 0 ? "" : folder.substring(0, split), folder);
        }
    }

    private void choose(WallpaperStorage.Entry entry) {
        if (navigating) return;
        switch (entry.kind()) {
            case VOLUME -> navigate(entry.volume(), "", null);
            case FOLDER -> navigate(volume, entry.key(), null);
            case IMAGE, VIDEO -> {
                Intent result = new Intent();
                if (entry.file() != null && entry.root() != null) {
                    result.putExtra(EXTRA_FILE_PATH, entry.file().getPath());
                    result.putExtra(EXTRA_FILE_ROOT, entry.root().getPath());
                }
                if (entry.uri() != null) result.setData(entry.uri());
                setResult(RESULT_OK, result);
                finish();
            }
        }
    }

    private final class FilesAdapter extends RecyclerView.Adapter<FilesAdapter.Holder> {
        @NonNull @Override public Holder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
            View item = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_local_wallpaper_file, parent, false);
            LinearLayout card = item.findViewById(R.id.fileCard);
            if (Build.VERSION.SDK_INT >= 23) {
                card.setForeground(CompatApi.drawable(LocalWallpaperPickerActivity.this, R.drawable.my_apps_focus));
            }
            card.setOnFocusChangeListener((view, focused) -> {
                view.animate().cancel();
                view.animate().scaleX(focused ? 1.12f : 1f).scaleY(focused ? 1.12f : 1f)
                        .setDuration(focused ? 170 : 130)
                        .setInterpolator(new DecelerateInterpolator()).start();
            });
            return new Holder(item);
        }

        @Override public void onBindViewHolder(@NonNull Holder holder, int position) {
            WallpaperStorage.Entry entry = entries.get(position);
            boolean directory = entry.directory();
            boolean video = entry.kind() == WallpaperStorage.Kind.VIDEO;
            holder.symbol.setImageResource(directory ? R.drawable.ic_desktop_folder
                    : video ? R.drawable.ic_wallpaper_video : R.drawable.ic_wallpaper_image);
            holder.name.setText(entry.volume() == null ? entry.label() : volumeName(entry.volume()));
            int first = directory ? 0xFF315578 : video ? 0xFF51447B : 0xFF286E75;
            int second = directory ? 0xFF172B42 : video ? 0xFF24233F : 0xFF17343C;
            GradientDrawable background = new GradientDrawable(
                    GradientDrawable.Orientation.TL_BR, new int[]{first, second});
            background.setCornerRadius(20 * getResources().getDisplayMetrics().density);
            holder.card.setBackground(background);
            holder.card.setOnClickListener(view -> {
                int current = holder.getBindingAdapterPosition();
                if (current != RecyclerView.NO_POSITION && current < entries.size()) choose(entries.get(current));
            });
        }

        @Override public int getItemCount() { return entries.size(); }

        final class Holder extends RecyclerView.ViewHolder {
            final LinearLayout card;
            final ImageView symbol;
            final TextView name;
            Holder(View item) {
                super(item);
                card = item.findViewById(R.id.fileCard);
                symbol = item.findViewById(R.id.fileSymbol);
                name = item.findViewById(R.id.fileName);
            }
        }
    }
}
