package com.gentv.tv;

import android.app.Activity;
import android.app.Application;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Looper;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowPackageManager;
import org.robolectric.util.ReflectionHelpers;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "w1280dp-h720dp-land-mdpi", application = Application.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class AppLibraryPickerTest {
    @Test public void replacementShelfKeepsFocusedCardsWholeAndFadesThePeekingCards() throws Exception {
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = controller.get();
            layoutWindow(activity.getWindow().getDecorView());
            installLaunchers(activity);
            AtomicReference<ResolveInfo> result = new AtomicReference<>();
            AppLibraryDialog library = AppLibraryDialog.picker(activity, true, false,
                    pkg -> false, "com.example.app0", result::set, () -> { });
            try {
                library.show();
                ExecutorService loader = ReflectionHelpers.getStaticField(AppLibraryDialog.class, "LOADER");
                loader.submit(() -> { }).get(5, TimeUnit.SECONDS);
                shadowOf(Looper.getMainLooper()).idle();
                TvDialog dialog = ReflectionHelpers.getField(library, "dialog");
                assertTrue(dialog.isShowing());
                assertTrue(dialog.hasFullscreenBackdrop());
                layoutWindow(dialog.getWindow().getDecorView());
                shadowOf(Looper.getMainLooper()).idle();

                LinearLayout panel = ReflectionHelpers.getField(library, "panel");
                LinearLayout header = (LinearLayout) panel.getChildAt(0);
                TextView count = (TextView) header.getChildAt(1);
                assertNotNull(count.getBackground());
                assertEquals(activity.getResources().getQuantityString(R.plurals.library_app_count, 9, 9), count.getText());
                assertEquals(activity.getString(R.string.desktop_folder_edit), ((TextView) panel.getChildAt(1)).getText());
                assertEquals(activity.getString(R.string.open_on_start_remote_hint), ((TextView) panel.getChildAt(3)).getText());

                RecyclerView list = ReflectionHelpers.getField(library, "catalog");
                assertEquals(LinearLayoutManager.HORIZONTAL, ((LinearLayoutManager) list.getLayoutManager()).getOrientation());
                assertTrue(list.isHorizontalFadingEdgeEnabled());
                View first = focusCard(list, 0);
                assertEquals(120, first.getWidth());
                assertEquals(116, first.getHeight());
                View icon = first.findViewById(R.id.icon);
                TextView label = first.findViewById(R.id.title);
                assertEquals(48, icon.getHeight());
                assertEquals(2, label.getLineCount());
                assertTrue(label.getLayout().getHeight() <= label.getHeight());
                assertEquals(View.GONE, first.findViewById(R.id.status).getVisibility());
                for (int i = 0; i < list.getChildCount(); i++) assertEquals(first.getTop(), list.getChildAt(i).getTop());

                list.scrollBy(80, 0);
                assertFade(list);

                list.scrollBy(2000, 0);
                View last = focusCard(list, 8);
                assertTrue(last.performClick());
                assertEquals("com.example.app9", result.get().activityInfo.packageName);
            } finally {
                library.close();
            }
        }
    }

    private static View focusCard(RecyclerView list, int position) {
        RecyclerView.ViewHolder holder = list.findViewHolderForAdapterPosition(position);
        assertNotNull(holder);
        View card = holder.itemView;
        assertTrue(card.requestFocus());
        shadowOf(Looper.getMainLooper()).idleFor(180, TimeUnit.MILLISECONDS);
        assertEquals(QuickSettingsGlass.FOCUS_SCALE, card.getScaleX(), 0.001f);
        assertEquals(QuickSettingsGlass.DARK, ((TextView) card.findViewById(R.id.title)).getCurrentTextColor());
        float extraX = card.getWidth() * (card.getScaleX() - 1f) / 2f;
        float extraY = card.getHeight() * (card.getScaleY() - 1f) / 2f;
        assertTrue(card.getX() - extraX >= list.getHorizontalFadingEdgeLength());
        assertTrue(card.getX() + card.getWidth() + extraX <= list.getWidth() - list.getHorizontalFadingEdgeLength());
        assertTrue(card.getY() - extraY >= 0f);
        assertTrue(card.getY() + card.getHeight() + extraY <= list.getHeight());
        return card;
    }

    private static void assertFade(RecyclerView list) {
        // Opaque cards isolate the framework's fade from the glass and app artwork.
        for (int i = 0; i < list.getChildCount(); i++) list.getChildAt(i).setBackground(new ColorDrawable(Color.WHITE));
        int width = list.getWidth();
        Bitmap screenshot = Bitmap.createBitmap(width, list.getHeight(), Bitmap.Config.ARGB_8888);
        try {
            list.draw(new Canvas(screenshot));
            int midCard = 42;
            int leftEdge = Color.alpha(screenshot.getPixel(1, midCard));
            int leftFade = Color.alpha(screenshot.getPixel(14, midCard));
            int rightEdge = Color.alpha(screenshot.getPixel(width - 2, midCard));
            int rightFade = Color.alpha(screenshot.getPixel(width - 15, midCard));
            assertTrue(leftEdge < leftFade && leftFade < 255);
            assertTrue(rightEdge < rightFade && rightFade < 255);
        } finally {
            screenshot.recycle();
        }
    }

    private static void layoutWindow(View decor) {
        decor.measure(View.MeasureSpec.makeMeasureSpec(1280, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY));
        decor.layout(0, 0, 1280, 720);
    }

    private static void installLaunchers(Activity activity) {
        ShadowPackageManager pm = shadowOf(activity.getPackageManager());
        Intent intent = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER);
        for (int i = 0; i < 10; i++) {
            ResolveInfo app = new ResolveInfo();
            app.nonLocalizedLabel = "App " + i + " Long Name";
            app.activityInfo = new ActivityInfo();
            app.activityInfo.packageName = "com.example.app" + i;
            app.activityInfo.name = "Launcher";
            app.activityInfo.exported = true;
            app.activityInfo.applicationInfo = new ApplicationInfo();
            app.activityInfo.applicationInfo.packageName = app.activityInfo.packageName;
            pm.addResolveInfoForIntent(intent, app);
        }
    }
}
