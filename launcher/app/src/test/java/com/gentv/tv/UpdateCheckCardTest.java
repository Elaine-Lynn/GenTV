package com.gentv.tv;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class UpdateCheckCardTest {
    @Test public void scanStartsOnAttachReversesAndStopsOnDetach() throws Exception {
        UpdateCheckCard.ScanMotion motion = new UpdateCheckCard.ScanMotion(true);
        assertFalse(motion.running());
        long start = 200;
        long pass = UpdateCheckCard.ScanMotion.PASS_MS;
        motion.attach(start);
        assertTrue(motion.running());
        assertEquals(0f, motion.position(start), .001f);
        assertEquals(.5f, motion.position(start + pass / 2), .001f);
        assertEquals(1f, motion.position(start + pass), .001f);
        assertEquals(.5f, motion.position(start + 3 * pass / 2), .001f);
        assertEquals(0f, motion.position(start + 2 * pass), .001f);
        motion.detach();
        assertFalse(motion.running());
        assertEquals(.5f, motion.position(start + 2 * pass), .001f);
        motion.attach(start + 2 * pass);
        assertEquals(0f, motion.position(start + 2 * pass), .001f);

        String card = source("UpdateCheckCard");
        assertTrue(card.contains("super.onAttachedToWindow();\n            motion.attach(SystemClock.uptimeMillis())"));
        assertTrue(card.contains("onDetachedFromWindow() {\n            motion.detach();"));
        assertTrue(card.contains("if (motion.running() && getWindowVisibility() == VISIBLE) postInvalidateOnAnimation()"));
    }

    @Test public void disablingMotionKeepsTheSoftHighlightStill() {
        UpdateCheckCard.ScanMotion motion = new UpdateCheckCard.ScanMotion(false);
        motion.attach(0);
        assertFalse(motion.running());
        assertEquals(.5f, motion.position(250), 0f);
        assertEquals(.5f, motion.position(9999), 0f);
    }

    @Test public void checkingCardUsesTheExistingGlassAndKeepsTheOriginalCancelAction() throws Exception {
        assertEquals(385, UpdateCheckCard.WIDTH_DP);
        assertEquals(20, UpdateCheckCard.CORNER_DP);
        assertEquals(5, UpdateCheckCard.TRACK_DP);
        String card = source("UpdateCheckCard");
        int title = card.indexOf("title.setText(R.string.cloud_settings)");
        int version = card.indexOf("version.setText(\"v\" + BuildConfig.VERSION_NAME)");
        int status = card.indexOf("status.setText(R.string.update_checking_title)");
        int scan = card.indexOf("addView(new ScanBar(context, motion)");
        int cancel = card.indexOf("context.getString(R.string.folder_cancel)");
        assertTrue(title >= 0 && version > title && status > version && scan > status && cancel > scan);
        assertTrue(card.contains("footer.setGravity(Gravity.END)"));
        assertTrue(card.contains("cancel.requestFocusFromTouch()"));

        String activity = source("CloudSettingsActivity");
        assertTrue(activity.contains("new DialogBackdrop(cardFrame, cardGlass, QuickSettingsGlass.takeUnderlay(this), null, null)"));
        assertTrue(activity.contains("new UpdateCheckCard(this, motion, this::finish)"));
        assertTrue(activity.contains("checking.setCancelVisible(!mandatory)"));
        assertTrue(activity.contains("if (mandatory) Toast.makeText(this, R.string.cloud_required, Toast.LENGTH_SHORT).show();\n        else finish();"));
        assertTrue(activity.contains("cardFrame.removeView(checking)"));
        assertTrue(activity.contains("onDestroy() {\n        cancelCheck();\n        removeCheckingCard();"));
    }

    private static String source(String type) throws Exception {
        return new String(Files.readAllBytes(Paths.get("src/main/java/com/gentv/tv", type + ".java")),
                StandardCharsets.UTF_8);
    }
}
