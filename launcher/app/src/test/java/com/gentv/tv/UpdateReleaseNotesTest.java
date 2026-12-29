package com.gentv.tv;

import java.util.Locale;
import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class UpdateReleaseNotesTest {
    private String select(String notes, Locale locale) throws Exception {
        return TvCloud.releaseNotes(new JSONObject("{\"releaseNotes\":" + notes + "}"), locale);
    }

    @Test public void selectsChineseForBothScriptsAndEnglishForOtherLanguages() throws Exception {
        String notes = "{\"zh\":\"修复\",\"en\":\"Fixed\",\"fr\":\"Corrigé\"}";
        for (String tag : new String[]{"zh", "zh-CN", "zh-Hant-TW", "zh-Hant-HK"}) {
            assertEquals("修复", select(notes, Locale.forLanguageTag(tag)));
        }
        for (Locale locale : new Locale[]{Locale.ENGLISH, Locale.FRANCE, Locale.JAPAN, Locale.ROOT, null}) {
            assertEquals("Fixed", select(notes, locale));
        }
    }

    @Test public void fallsBackEitherWayWhenPreferredTextIsUnavailable() throws Exception {
        assertEquals("Fixed", select("{\"en\":\"Fixed\"}", Locale.CHINA));
        assertEquals("修复", select("{\"zh\":\"修复\"}", Locale.ENGLISH));
        assertEquals("Fixed", select("{\"zh\":\" \\n　\",\"en\":\"Fixed\"}", Locale.TAIWAN));
        assertEquals("修复", select("{\"zh\":\"修复\",\"en\":false}", Locale.FRANCE));
        assertEquals("Fixed", select("{\"zh\":null,\"en\":\"Fixed\"}", Locale.CHINA));
    }

    @Test public void ignoresAbsentAndMalformedDisplayMetadata() throws Exception {
        JSONObject older = new JSONObject("{\"versionCode\":42,\"versionName\":\"3.7.20\"}");
        assertEquals("", TvCloud.releaseNotes(older, Locale.ENGLISH));
        assertEquals(42, older.getLong("versionCode"));
        for (String notes : new String[]{"null", "[]", "17", "\"text\"", "{}",
                "{\"zh\":{},\"en\":[\"text\"]}", "{\"zh\":\"　\",\"en\":\" \\t\\r\\n \"}"}) {
            assertEquals(notes, "", select(notes, Locale.CHINA));
        }
    }

    @Test public void normalizesNewlinesAndTrimsOnlyTheEdges() throws Exception {
        String notes = new JSONObject().put("en", "　\tFirst\r\n\r\n  Second\rThird\u2028Fourth\u2029Fifth\u0085Last\n ").toString();
        assertEquals("First\n\n  Second\nThird\nFourth\nFifth\nLast", select(notes, Locale.ENGLISH));
    }

    @Test public void limitsLongNotesWithoutSplittingASurrogatePair() throws Exception {
        String prefix = TestSupport.repeat("x", 8190);
        String notes = new JSONObject().put("en", "  " + prefix + "📺More  ").toString();
        assertEquals(prefix + "…", select(notes, Locale.ENGLISH));
        String exact = TestSupport.repeat("x", 8192);
        assertTrue(exact.equals(select(new JSONObject().put("en", exact).toString(), Locale.ENGLISH)));
    }
}
