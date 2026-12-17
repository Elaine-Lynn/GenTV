package com.gentv.tv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import okhttp3.Dns;
import org.junit.Test;

public class FallbackDnsTest {
    private static final String API = "api.example.com";
    private static final String OTHER = "assets.example.com";
    private static final List<InetAddress> SYSTEM = ip(1);
    private static final List<InetAddress> ALI = ip(2);
    private static final List<InetAddress> TENCENT = ip(3);

    private final List<String> calls = Collections.synchronizedList(new ArrayList<>());
    private final MemoryCache cache = new MemoryCache();
    private long clock;

    @Test public void systemAnswersWithoutDohAndSavesTheAddress() throws Exception {
        FallbackDns dns = resolver(answer("system", SYSTEM), answer("ali", ALI), answer("tencent", TENCENT));

        assertEquals(SYSTEM, dns.lookup(API));
        assertEquals(Collections.singletonList("system"), calls);
        assertEquals(SYSTEM, cache.load(API));
    }

    @Test(timeout = 3000) public void stalledNativeLookupTimesOutAndDohCompletesWhileItIsStillBlocked() throws Exception {
        CountDownLatch nativeStarted = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean nativeReturned = new AtomicBoolean();
        Dns stalls = host -> {
            calls.add("system");
            nativeStarted.countDown();
            // Some Android native resolvers keep blocking after their Java caller is interrupted.
            while (release.getCount() > 0) {
                try { release.await(); } catch (InterruptedException ignored) { }
            }
            nativeReturned.set(true);
            return SYSTEM;
        };
        Dns primary = host -> {
            try { assertTrue(nativeStarted.await(2, TimeUnit.SECONDS)); }
            catch (InterruptedException stopped) { throw new AssertionError(stopped); }
            assertFalse(nativeReturned.get());
            return answer("ali", ALI).lookup(host);
        };
        FallbackDns dns = new FallbackDns(API, stalls, primary, answer("tencent", TENCENT),
                cache, () -> clock, 50);

        try {
            assertEquals(2500, FallbackDns.SYSTEM_TIMEOUT_MS);
            assertEquals(ALI, dns.lookup(API));
            assertEquals(Arrays.asList("system", "ali"), calls);
            assertEquals(ALI, cache.load(API));
        } finally {
            release.countDown();
        }
    }

    @Test public void systemExceptionFallsBackToPrimary() throws Exception {
        FallbackDns dns = resolver(failure("system"), answer("ali", ALI), answer("tencent", TENCENT));

        assertEquals(ALI, dns.lookup(API));
        assertEquals(Arrays.asList("system", "ali"), calls);
    }

    @Test public void primaryFailureFallsBackToSecondaryAndRemembersIt() throws Exception {
        FallbackDns dns = resolver(failure("system"), failure("ali"), answer("tencent", TENCENT));

        assertEquals(TENCENT, dns.lookup(API));
        assertEquals(Arrays.asList("system", "ali", "tencent"), calls);
        calls.clear();
        assertEquals(TENCENT, dns.lookup(API));
        assertEquals(Collections.singletonList("tencent"), calls);
        assertEquals(TENCENT, cache.load(API));
    }

    @Test public void allResolversFailThenReadLastSuccessfulAddressesAfterRestart() throws Exception {
        byte[] v6 = new byte[16];
        v6[0] = 0x20;
        v6[15] = 1;
        List<InetAddress> expected = Arrays.asList(SYSTEM.get(0), InetAddress.getByAddress(v6));
        resolver(answer("system", expected), failure("ali"), failure("tencent")).lookup(API);
        calls.clear();
        FallbackDns restarted = resolver(failure("system"), failure("ali"), failure("tencent"));

        assertEquals(expected, restarted.lookup(API));
        assertEquals(Arrays.asList("system", "ali", "tencent"), calls);
        assertEquals(1, cache.writes);
    }

    @Test public void noCacheReportsUnknownHostAfterEveryResolverFails() {
        FallbackDns dns = resolver(failure("system"), failure("ali"), failure("tencent"));

        assertThrows(UnknownHostException.class, () -> dns.lookup(API));
        assertEquals(Arrays.asList("system", "ali", "tencent"), calls);
    }

    @Test public void systemIsRetriedWhenPreferenceExpiresEvenWithRecentDohSuccess() throws Exception {
        AtomicBoolean systemWorks = new AtomicBoolean();
        FallbackDns dns = resolver(host -> {
            if (!systemWorks.get()) return failure("system").lookup(host);
            return answer("system", SYSTEM).lookup(host);
        }, answer("ali", ALI), failure("tencent"));
        assertEquals(ALI, dns.lookup(API));
        calls.clear();

        systemWorks.set(true);
        clock = FallbackDns.DOH_PREFERENCE_MS - 1;
        assertEquals(ALI, dns.lookup(API));
        assertEquals(Collections.singletonList("ali"), calls);
        calls.clear();

        clock++;
        assertEquals(SYSTEM, dns.lookup(API));
        assertEquals(Collections.singletonList("system"), calls);
        assertEquals(SYSTEM, cache.load(API));
    }

    @Test public void bothDohProvidersFailDuringPreferenceThenSystemRecovers() throws Exception {
        AtomicBoolean systemWorks = new AtomicBoolean();
        FallbackDns dns = resolver(host -> (systemWorks.get() ? answer("system", SYSTEM) : failure("system")).lookup(host),
                host -> (systemWorks.get() ? failure("ali") : answer("ali", ALI)).lookup(host), failure("tencent"));
        assertEquals(ALI, dns.lookup(API));
        calls.clear();

        systemWorks.set(true);
        assertEquals(SYSTEM, dns.lookup(API));
        assertEquals(Arrays.asList("ali", "tencent", "system"), calls);
        calls.clear();
        assertEquals(SYSTEM, dns.lookup(API));
        assertEquals(Collections.singletonList("system"), calls);
    }

    @Test public void unrelatedHostUsesOnlySystemDnsAndDoesNotUseTheCache() {
        cache.save(API, SYSTEM);
        FallbackDns dns = resolver(failure("system"), answer("ali", ALI), answer("tencent", TENCENT));

        assertThrows(UnknownHostException.class, () -> dns.lookup(OTHER));
        assertEquals(Collections.singletonList("system"), calls);
        assertEquals(Collections.emptyList(), cache.load(OTHER));
    }

    @Test public void malformedCacheEntryIsSkippedWithoutResolvingIt() {
        String encoded = TvHttp.AddressCache.encode(SYSTEM);

        assertEquals(SYSTEM, TvHttp.AddressCache.decode("assets.example.com," + encoded + ",YQ=="));
    }

    private FallbackDns resolver(Dns system, Dns primary, Dns secondary) {
        return new FallbackDns(API, system, primary, secondary, cache, () -> clock, FallbackDns.SYSTEM_TIMEOUT_MS);
    }

    private Dns answer(String label, List<InetAddress> addresses) {
        return host -> { calls.add(label); return addresses; };
    }

    private Dns failure(String label) {
        return host -> { calls.add(label); throw new UnknownHostException(host); };
    }

    private static List<InetAddress> ip(int suffix) {
        try { return Collections.singletonList(InetAddress.getByAddress(new byte[]{(byte) 192, 0, 2, (byte) suffix})); }
        catch (UnknownHostException impossible) { throw new AssertionError(impossible); }
    }

    private static final class MemoryCache implements FallbackDns.Cache {
        private final Map<String, String> disk = new HashMap<>();
        int writes;

        @Override public List<InetAddress> load(String host) {
            String saved = disk.get(host);
            return saved == null ? Collections.emptyList() : TvHttp.AddressCache.decode(saved);
        }

        @Override public void save(String host, List<InetAddress> addresses) {
            writes++;
            disk.put(host, TvHttp.AddressCache.encode(addresses));
        }
    }
}
