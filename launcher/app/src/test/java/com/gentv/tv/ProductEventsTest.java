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
        assertEquals("network", ProductEvents.reason(new java.net.SocketException("reset")));
        assertEquals("network", ProductEvents.reason(new java.io.EOFException("eof")));
        assertEquals("not_found", ProductEvents.reason(new HttpStatusException(404, "HTTP 404")));
        assertEquals("rate_limit", ProductEvents.reason(new HttpStatusException(429, "HTTP 429")));
        assertEquals("server_error", ProductEvents.reason(new HttpStatusException(502, "HTTP 502")));
        assertEquals("http_error", ProductEvents.reason(new HttpStatusException(403, "HTTP 403")));
        assertEquals("io", ProductEvents.reason(new java.io.IOException("disk")));
        assertEquals("permission", ProductEvents.reason(new SecurityException("no")));
        assertEquals("other", ProductEvents.reason(null));
    }

    @Test public void updateReasonsClassifyKnownFailures() {
        assertEquals("min_sdk", ProductEvents.updateReason(new java.io.IOException("Unsupported Android")));
        assertEquals("certificate", ProductEvents.updateReason(new java.io.IOException("Incompatible signing certificate")));
        assertEquals("hash_mismatch", ProductEvents.updateReason(new java.io.IOException("Checksum mismatch")));
        assertEquals("hash_mismatch", ProductEvents.updateReason(new java.io.IOException("Changed update")));
        assertEquals("package_mismatch", ProductEvents.updateReason(new java.io.IOException("Invalid update package")));
        assertEquals("package_mismatch", ProductEvents.updateReason(new java.io.IOException("Wrong package")));
        assertEquals("invalid", ProductEvents.updateReason(new java.io.IOException("Download returned a page")));
        assertEquals("invalid", ProductEvents.updateReason(new IllegalArgumentException("Invalid release policy")));
        assertEquals("invalid", ProductEvents.updateReason(new org.json.JSONException("bad json")));
        assertEquals("server_error", ProductEvents.updateReason(new HttpStatusException(503, "HTTP 503")));
        assertEquals("network", ProductEvents.updateReason(new java.net.SocketException("broken pipe")));
        assertEquals("io", ProductEvents.updateReason(new java.io.IOException("Cannot commit update")));
    }

    @Test public void updateReasonsUnwrapFailoverFailuresByPrecedence() {
        assertEquals("server_error", ProductEvents.updateReason(new UpdateFailover.Failure(
                new HttpStatusException(503, "HTTP 503"), new java.net.SocketTimeoutException("backup"))));
        assertEquals("min_sdk", ProductEvents.updateReason(new UpdateFailover.Failure(
                new java.io.IOException("Unsupported Android"), new java.net.UnknownHostException("backup"))));
        assertEquals("min_sdk", ProductEvents.updateReason(new UpdateFailover.Failure(
                new java.net.UnknownHostException("primary"), new java.io.IOException("Unsupported Android"))));
        assertEquals("certificate", ProductEvents.updateReason(new UpdateFailover.Failure(
                new java.io.IOException("Incompatible signing certificate"), new HttpStatusException(502, "HTTP 502"))));
        assertEquals("server_error", ProductEvents.updateReason(new UpdateFailover.Failure(
                new java.io.IOException("io"), new HttpStatusException(502, "HTTP 502"))));
        assertEquals("rate_limit", ProductEvents.updateReason(new UpdateFailover.Failure(
                new IllegalStateException("unexpected"), new HttpStatusException(429, "HTTP 429"))));
    }

    @Test public void modelIsAlwaysAnAcceptedValue() {
        assertEquals("dangbei.dbb3_pro", ProductEvents.model("Dangbei", "DBB3 Pro"));
        assertEquals("sony.bravia_4k_vh2", ProductEvents.model("Sony", "BRAVIA 4K VH2"));
        String longModel = "A very long marketing name for a television (2026 edition), 65 inch";
        for (String model : new String[]{ProductEvents.model("长虹", "智能电视"), ProductEvents.model(null, null),
                ProductEvents.model("", "p291"), ProductEvents.model("Brand", longModel)}) {
            assertEquals(model, ProductEvents.attributes("install_page_missing", "source", "update", "model", model).get("model"));
        }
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
