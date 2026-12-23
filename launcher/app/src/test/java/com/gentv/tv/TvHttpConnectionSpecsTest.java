package com.gentv.tv;

import java.util.List;
import okhttp3.CipherSuite;
import okhttp3.ConnectionSpec;
import org.junit.Test;

import static org.junit.Assert.*;

public class TvHttpConnectionSpecsTest {
    @Test public void androidFourOffersAnEcdsaSuiteItsPlatformSupports() {
        for (int sdk : new int[]{17, 19, 20}) {
            List<ConnectionSpec> specs = TvHttp.connectionSpecs(sdk);
            List<CipherSuite> suites = specs.get(0).cipherSuites();
            assertTrue(suites.contains(CipherSuite.TLS_ECDHE_ECDSA_WITH_AES_128_CBC_SHA));
            assertTrue(suites.contains(CipherSuite.TLS_ECDHE_ECDSA_WITH_AES_256_CBC_SHA));
            assertTrue(suites.containsAll(ConnectionSpec.MODERN_TLS.cipherSuites()));
            assertEquals(ConnectionSpec.MODERN_TLS.tlsVersions(), specs.get(0).tlsVersions());
            assertEquals(ConnectionSpec.CLEARTEXT, specs.get(1));
        }
    }

    @Test public void newerAndroidKeepsTheOkHttpDefaults() {
        assertEquals(ConnectionSpec.MODERN_TLS, TvHttp.connectionSpecs(21).get(0));
        assertEquals(ConnectionSpec.MODERN_TLS, TvHttp.connectionSpecs(34).get(0));
    }
}
