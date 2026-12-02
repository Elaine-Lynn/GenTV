package com.gentv.tv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import java.util.Map;
import org.junit.Test;

public class ProductEventsTest {
    @Test public void acceptsEnumValuesAndCounts() {
        Map<String, Object> a = ProductEvents.attributes("share_code", "step", "resolve", "result", "ok", "apps", 7, "bytes_mb", 12L);
        assertEquals("resolve", a.get("step"));
        assertEquals(7, a.get("apps"));
        assertEquals(12L, a.get("bytes_mb"));
        assertEquals(4, a.size());
    }

    @Test public void refusesFreeTextAndMalformedInput() {
        assertNull(ProductEvents.attributes("share_code", "name", "My Phone"));
        assertNull(ProductEvents.attributes("share_code", "url", "https://github.com/a/b"));
        assertNull(ProductEvents.attributes("share_code", "step", "电视"));
        assertNull(ProductEvents.attributes("Share", "step", "ok"));
        assertNull(ProductEvents.attributes("share_code", "step"));
        assertNull(ProductEvents.attributes("share_code", "step", "ok", "step", "again"));
        assertNull(ProductEvents.attributes("share_code", "count", -1));
        assertNull(ProductEvents.attributes("share_code", "ratio", 0.5));
    }

    @Test public void reasonsCarryNoMessage() {
        assertEquals("timeout", ProductEvents.reason(new java.net.SocketTimeoutException("x")));
        assertEquals("network", ProductEvents.reason(new java.net.UnknownHostException("host")));
        assertEquals("io", ProductEvents.reason(new java.io.IOException("disk")));
        assertEquals("permission", ProductEvents.reason(new SecurityException("no")));
        assertEquals("other", ProductEvents.reason(null));
    }

    @Test public void crashSiteIsTheFirstGenTvFrame() {
        Throwable error = new IllegalStateException("secret text");
        error.setStackTrace(new StackTraceElement[]{
                new StackTraceElement("android.os.Handler", "dispatch", "Handler.java", 10),
                new StackTraceElement("com.gentv.tv.ShareCodeActivity", "onResolved", "ShareCodeActivity.java", 321)});
        assertEquals("sharecodeactivity.onresolved.321", CrashRecorder.site(error));
        assertEquals("java.lang.illegalstateexception", CrashRecorder.token(IllegalStateException.class.getName()));
        String longName = CrashRecorder.token("com.example.some.very.long.package.name.with.many.parts.VeryLongExceptionName");
        assertEquals(true, longName.length() <= 48 && longName.matches("[a-z0-9][a-z0-9_.]*"));
    }
}
