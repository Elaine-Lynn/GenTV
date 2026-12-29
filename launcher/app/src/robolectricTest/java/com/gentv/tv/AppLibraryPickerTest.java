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
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.leanback.widget.HorizontalGridView;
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
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "w1280dp-h720dp-land-mdpi", application = Application.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class AppLibraryPickerTest {
    private static final int APP_COUNT = 50;

    @Test public void replacementShelfCentersFocusAndFadesPeekingCardsWithoutAHighlightLayer() throws Exception {
        assertReplacementShelf(false);
    }

    @Test @Config(qualifiers = "iw-w1280dp-h720dp-land-mdpi")
    public void replacementShelfCentersFocusInHebrewOrder() throws Exception {
        assertReplacementShelf(true);
    }

    private static void assertReplacementShelf(boolean rtl) throws Exception {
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
                assertEquals(activity.getResources().getQuantityString(
                        R.plurals.library_app_count, APP_COUNT, APP_COUNT), count.getText());
                assertEquals(activity.getString(R.string.desktop_folder_edit), ((TextView) panel.getChildAt(1)).getText());
                assertEquals(activity.getString(R.string.open_on_start_remote_hint), ((TextView) panel.getChildAt(3)).getText());

                ViewGroup shelf = (ViewGroup) panel.getChildAt(2);
                assertEquals(1, shelf.getChildCount());
                assertTrue(shelf.getChildAt(0) instanceof HorizontalGridView);
                HorizontalGridView list = (HorizontalGridView) shelf.getChildAt(0);
                assertEquals(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR, list.getLayoutDirection());
                assertNull(list.getTag(R.id.focus_boundary_glass));
                assertEquals(HorizontalGridView.FOCUS_SCROLL_ALIGNED, list.getFocusScrollStrategy());
                assertEquals(HorizontalGridView.WINDOW_ALIGN_BOTH_EDGE, list.getWindowAlignment());
                assertEquals(0, list.getWindowAlignmentOffset());
                assertEquals(50f, list.getWindowAlignmentOffsetPercent(), 0f);
                assertEquals(0, list.getItemAlignmentOffset());
                assertEquals(50f, list.getItemAlignmentOffsetPercent(), 0f);
                assertTrue(list.getFadingLeftEdge());
                assertTrue(list.getFadingRightEdge());
                assertEquals(28, list.getFadingLeftEdgeLength());
                assertEquals(28, list.getFadingRightEdgeLength());
                assertFalse(list.getClipChildren());
                assertFalse(list.getClipToPadding());

                RecyclerView.Adapter<?> adapter = list.getAdapter();
                assertNotNull(adapter);
                ViewGroup.LayoutParams adapterParams = adapter.createViewHolder(list, adapter.getItemViewType(0))
                        .itemView.getLayoutParams();
                assertTrue(adapterParams instanceof ViewGroup.MarginLayoutParams);
                assertFalse(adapterParams instanceof RecyclerView.LayoutParams);
                View first = assertFocusedCard(list, 0);
                assertEquals(list.getLayoutManager().generateDefaultLayoutParams().getClass(),
                        first.getLayoutParams().getClass());
                assertEquals(120, first.getWidth());
                assertEquals(116, first.getHeight());
                View icon = first.findViewById(R.id.icon);
                TextView label = first.findViewById(R.id.title);
                assertEquals(48, icon.getHeight());
                assertEquals(2, label.getLineCount());
                assertTrue(label.getLayout().getHeight() <= label.getHeight());
                assertEquals(View.GONE, first.findViewById(R.id.status).getVisibility());
                for (int i = 0; i < list.getChildCount(); i++) assertEquals(first.getTop(), list.getChildAt(i).getTop());

                int forward = rtl ? View.FOCUS_LEFT : View.FOCUS_RIGHT;
                int backward = rtl ? View.FOCUS_RIGHT : View.FOCUS_LEFT;
                for (int position = 1; position < APP_COUNT; position++) {
                    moveFocus(list, forward);
                    if (position == 3) assertEquals(RecyclerView.SCROLL_STATE_SETTLING, list.getScrollState());
                    View card = assertFocusedCard(list, position);
                    if (position == APP_COUNT / 2) assertFade(list, card.getTop() + 30);
                }
                for (int position = APP_COUNT - 2; position >= 0; position--) {
                    moveFocus(list, backward);
                    assertFocusedCard(list, position);
                }
                assertEquals(1, shelf.getChildCount());
                list.setSelectedPosition(APP_COUNT - 1);
                layoutWindow(dialog.getWindow().getDecorView());
                View last = assertFocusedCard(list, APP_COUNT - 1);
                assertTrue(last.performClick());
                assertEquals("com.example.app50", result.get().activityInfo.packageName);
            } finally {
                library.close();
            }
        }
    }

    private static void moveFocus(HorizontalGridView list, int direction) {
        View next = list.getFocusedChild().focusSearch(direction);
        assertNotNull(next);
        assertTrue(next.requestFocus(direction));
    }

    private static View assertFocusedCard(HorizontalGridView list, int position) {
        shadowOf(Looper.getMainLooper()).idleFor(600, TimeUnit.MILLISECONDS);
        assertEquals(position, list.getSelectedPosition());
        RecyclerView.ViewHolder holder = list.findViewHolderForAdapterPosition(position);
        assertNotNull(holder);
        View card = holder.itemView;
        assertSame(card, list.getFocusedChild());
        assertEquals(QuickSettingsGlass.FOCUS_SCALE, card.getScaleX(), 0.001f);
        assertEquals(Color.WHITE, ((GradientDrawable) card.getBackground().getCurrent()).getColor().getDefaultColor());
        assertEquals(QuickSettingsGlass.DARK, ((TextView) card.findViewById(R.id.title)).getCurrentTextColor());
        ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) card.getLayoutParams();
        int edgeInset = list.getPaddingLeft() + margins.leftMargin;
        int firstCenter = edgeInset + card.getWidth() / 2;
        int lastCenter = list.getWidth() - edgeInset - card.getWidth() / 2;
        int stride = card.getWidth() + margins.leftMargin + margins.rightMargin;
        int edgeDistance = Math.min(position, APP_COUNT - 1 - position) * stride;
        int center = list.getWidth() / 2;
        int expectedCenter = position < APP_COUNT / 2
                ? Math.min(center, firstCenter + edgeDistance) : Math.max(center, lastCenter - edgeDistance);
        if (list.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL) expectedCenter = list.getWidth() - expectedCenter;
        assertEquals("Card center at position " + position, expectedCenter, card.getLeft() + card.getWidth() / 2);
        float extraX = card.getWidth() * (card.getScaleX() - 1f) / 2f;
        float extraY = card.getHeight() * (card.getScaleY() - 1f) / 2f;
        assertTrue(card.getX() - extraX >= list.getFadingLeftEdgeLength());
        assertTrue(card.getX() + card.getWidth() + extraX <= list.getWidth() - list.getFadingRightEdgeLength());
        assertTrue(card.getY() - extraY >= 0f);
        assertTrue(card.getY() + card.getHeight() + extraY <= list.getHeight());
        return card;
    }

    private static void assertFade(HorizontalGridView list, int midCard) {
        // Opaque cards isolate the grid's fade from the glass and app artwork.
        Drawable[] backgrounds = new Drawable[list.getChildCount()];
        for (int i = 0; i < backgrounds.length; i++) {
            View card = list.getChildAt(i);
            backgrounds[i] = card.getBackground();
            card.setBackground(new ColorDrawable(Color.WHITE));
        }
        int width = list.getWidth();
        Bitmap screenshot = Bitmap.createBitmap(width, list.getHeight(), Bitmap.Config.ARGB_8888);
        try {
            list.draw(new Canvas(screenshot));
            int leftEdge = Color.alpha(screenshot.getPixel(1, midCard));
            int leftFade = Color.alpha(screenshot.getPixel(14, midCard));
            int rightEdge = Color.alpha(screenshot.getPixel(width - 2, midCard));
            int rightFade = Color.alpha(screenshot.getPixel(width - 15, midCard));
            assertTrue(leftEdge < leftFade && leftFade < 255);
            assertTrue(rightEdge < rightFade && rightFade < 255);
        } finally {
            screenshot.recycle();
            for (int i = 0; i < backgrounds.length; i++) list.getChildAt(i).setBackground(backgrounds[i]);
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
        for (int i = 0; i <= APP_COUNT; i++) {
            ResolveInfo app = new ResolveInfo();
            app.nonLocalizedLabel = "App " + (i < 10 ? "0" : "") + i + " Long Name";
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
