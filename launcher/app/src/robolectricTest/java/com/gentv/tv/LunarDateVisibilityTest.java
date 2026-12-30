package com.gentv.tv;

import android.app.Application;
import android.view.View;
import android.widget.TextView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.util.ReflectionHelpers.setStaticField;

@RunWith(RobolectricTestRunner.class)
@org.robolectric.annotation.Config(sdk = 34, qualifiers = "w1280dp-h720dp-land-mdpi", application = Application.class)
public class LunarDateVisibilityTest {
    @Test public void lunarBesideClock() throws Exception { check(true, false); }
    @Test public void lunarBelowClock() throws Exception { check(true, true); }
    @Test public void defaultHeaderStillOmitsDateColumnAndDivider() throws Exception { check(false, false); }

    private void check(boolean enabled, boolean below) throws Exception {
        File theme = File.createTempFile("lunar", ".json");
        String json = enabled ? "{\"lunar_date\":true,\"date_below_clock\":" + below + "}" : "{}";
        Files.write(theme.toPath(), json.getBytes(StandardCharsets.UTF_8));
        setStaticField(Config.class, "theme", ThemeSnapshot.cached(theme));
        setStaticField(Config.class, "nextThemeCheck", Long.MAX_VALUE);
        try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity home = controller.get();
            TextView lunar = home.findViewById(R.id.lunarDate);
            View column = (View) lunar.getParent();
            assertSame(home.findViewById(R.id.date).getParent(), column);
            assertSame(below ? home.findViewById(R.id.leftBlock) : home.findViewById(R.id.clock).getParent(),
                    column.getParent());
            assertEquals(enabled ? View.VISIBLE : View.GONE, column.getVisibility());
            assertEquals(enabled ? View.VISIBLE : View.GONE, lunar.getVisibility());
            if (enabled) {
                assertTrue(lunar.isShown());
                assertTrue(lunar.getText().length() > 0);
            }
            if (!enabled || below) assertEquals(View.GONE, home.findViewById(R.id.clockDivider).getVisibility());
        } finally {
            setStaticField(Config.class, "theme", null);
            setStaticField(Config.class, "nextThemeCheck", 0L);
            Files.deleteIfExists(theme.toPath());
        }
    }
}
