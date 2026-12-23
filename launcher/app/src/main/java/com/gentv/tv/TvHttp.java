package com.gentv.tv;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.SystemClock;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.Proxy;
import java.net.URL;
import java.net.UnknownHostException;
import java.security.GeneralSecurityException;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLPeerUnverifiedException;
import javax.net.ssl.SSLSession;
import javax.net.ssl.X509TrustManager;
import okhttp3.CipherSuite;
import okhttp3.ConnectionSpec;
import okhttp3.Dns;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.OkUrlFactory;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okhttp3.dnsoverhttps.DnsOverHttps;
import okhttp3.internal.tls.OkHostnameVerifier;
import okio.ByteString;

/** Supplies DNS for GenTV HTTPS connections while keeping the original URL and TLS hostname. */
final class TvHttp {
    private static final HttpUrl API = HttpUrl.parse(BuildConfig.API_BASE_URL);
    private static volatile Context application;

    private TvHttp() {}

    static void initialize(Context context) { application = context.getApplicationContext(); }

    static HttpURLConnection open(URL url) throws IOException {
        if (API != null && "https".equalsIgnoreCase(url.getProtocol())
                && API.host().equalsIgnoreCase(url.getHost())) {
            return ApiConnections.FACTORY.open(url);
        }
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        if (Build.VERSION.SDK_INT < 20 && LegacyTrust.installedManager() == null
                && connection instanceof HttpsURLConnection) {
            ((HttpsURLConnection) connection).setSSLSocketFactory(
                    new LegacyTls12SocketFactory(HttpsURLConnection.getDefaultSSLSocketFactory()));
        }
        return connection;
    }

    // Keep cloud transport lazy for launchers that do not use online features.
    private static final class ApiConnections {
        private static final OkUrlFactory FACTORY = create();

        private static OkUrlFactory create() {
            OkHttpClient bootstrap = clientBuilder()
                    .proxy(Proxy.NO_PROXY)
                    .followRedirects(false)
                    .connectTimeout(3, TimeUnit.SECONDS)
                    .callTimeout(6, TimeUnit.SECONDS)
                    .addInterceptor(chain -> checkDohResponse(chain.proceed(chain.request())))
                    .build();
            Dns primary = doh(bootstrap, "https://dns.alidns.com/dns-query",
                    ipv4(223, 5, 5, 5), ipv4(223, 6, 6, 6));
            Dns secondary = doh(bootstrap, "https://doh.pub/dns-query",
                    ipv4(1, 12, 12, 12), ipv4(119, 29, 29, 29));
            Dns dns = new FallbackDns(API.host(), Dns.SYSTEM, primary, secondary, new AddressCache(),
                    SystemClock::elapsedRealtime, FallbackDns.SYSTEM_TIMEOUT_MS);
            return new OkUrlFactory(clientBuilder().dns(dns).followSslRedirects(false).build());
        }
    }

    private static Dns doh(OkHttpClient client, String endpoint, InetAddress... bootstrap) {
        return new DnsOverHttps.Builder().client(client).url(HttpUrl.get(endpoint))
                .bootstrapDnsHosts(bootstrap).includeIPv6(true).resolvePrivateAddresses(true).build();
    }

    private static InetAddress ipv4(int a, int b, int c, int d) {
        try {
            return InetAddress.getByAddress(new byte[]{(byte) a, (byte) b, (byte) c, (byte) d});
        } catch (UnknownHostException impossible) {
            throw new AssertionError(impossible);
        }
    }

    private static Response checkDohResponse(Response response) throws IOException {
        try {
            if (response.isSuccessful()) {
                ResponseBody body = response.body();
                MediaType type = body.contentType();
                if (type == null || !"application".equals(type.type()) || !"dns-message".equals(type.subtype())
                        || body.source().request(DnsOverHttps.MAX_RESPONSE_SIZE + 1L)) {
                    throw new IOException("Invalid DNS-over-HTTPS response");
                }
            }
            return response;
        } catch (IOException | RuntimeException failed) {
            try { response.close(); } catch (RuntimeException ignored) { /* Keep the validation failure. */ }
            throw failed;
        }
    }

    /**
     * The GenTV API has only an ECDSA certificate. Before Android 5.0 the platform offers no AES-GCM suites, and
     * OkHttp leaves out the ECDSA suites with CBC, so the two had nothing in common and every handshake failed.
     */
    static List<ConnectionSpec> connectionSpecs(int sdk) {
        ConnectionSpec modern = ConnectionSpec.MODERN_TLS;
        if (sdk < 21) {
            List<CipherSuite> suites = new ArrayList<>(modern.cipherSuites());
            suites.add(CipherSuite.TLS_ECDHE_ECDSA_WITH_AES_128_CBC_SHA);
            suites.add(CipherSuite.TLS_ECDHE_ECDSA_WITH_AES_256_CBC_SHA);
            modern = new ConnectionSpec.Builder(modern).cipherSuites(suites.toArray(new CipherSuite[0])).build();
        }
        return Arrays.asList(modern, ConnectionSpec.CLEARTEXT);
    }

    private static OkHttpClient.Builder clientBuilder() {
        OkHttpClient.Builder builder = new OkHttpClient.Builder().hostnameVerifier(TvHttp::verifyHostname)
                .connectionSpecs(connectionSpecs(Build.VERSION.SDK_INT));
        X509TrustManager manager = LegacyTrust.installedManager();
        try {
            if (manager == null && Build.VERSION.SDK_INT < 20) manager = LegacyTrust.trustManager(null);
            if (manager != null) builder.sslSocketFactory(LegacyTrust.socketFactory(manager), manager);
            return builder;
        } catch (GeneralSecurityException failed) {
            throw new IllegalStateException("Cannot configure HTTPS", failed);
        }
    }

    private static boolean verifyHostname(String host, SSLSession session) {
        try {
            Certificate[] chain = session.getPeerCertificates();
            if (chain.length == 0 || !(chain[0] instanceof X509Certificate) || !printableAscii(host)) return false;
            X509Certificate leaf = (X509Certificate) chain[0];
            // OkHttp 3.12 needs this check before the verifier folds certificate DNS names to lower case.
            for (String name : OkHostnameVerifier.allSubjectAltNames(leaf)) {
                if (!printableAscii(name)) return false;
            }
            return OkHostnameVerifier.INSTANCE.verify(host, leaf);
        } catch (SSLPeerUnverifiedException failed) {
            return false;
        }
    }

    private static boolean printableAscii(String name) {
        for (int i = 0; i < name.length(); i++) {
            char character = name.charAt(i);
            if (character < 0x20 || character > 0x7e) return false;
        }
        return true;
    }

    static final class AddressCache implements FallbackDns.Cache {
        private static final int MAX_ADDRESSES = 16;

        @Override public List<InetAddress> load(String host) {
            SharedPreferences prefs = preferences();
            return prefs == null ? Collections.emptyList() : decode(prefs.getString(host, ""));
        }

        @Override public void save(String host, List<InetAddress> addresses) {
            SharedPreferences prefs = preferences();
            if (prefs != null) prefs.edit().putString(host, encode(addresses)).apply();
        }

        private SharedPreferences preferences() {
            Context context = application;
            if (context == null) return null;
            try {
                return context.getSharedPreferences("gentv-dns", Context.MODE_PRIVATE);
            } catch (IllegalStateException locked) {
                // Credential-encrypted preferences are unavailable during Direct Boot.
                return null;
            }
        }

        static String encode(List<InetAddress> addresses) {
            StringBuilder saved = new StringBuilder();
            for (int i = 0; i < Math.min(addresses.size(), MAX_ADDRESSES); i++) {
                if (i > 0) saved.append(',');
                saved.append(ByteString.of(addresses.get(i).getAddress()).base64());
            }
            return saved.toString();
        }

        static List<InetAddress> decode(String saved) {
            List<InetAddress> addresses = new ArrayList<>();
            for (String entry : saved.split(",", MAX_ADDRESSES)) {
                ByteString ip = ByteString.decodeBase64(entry);
                if (ip == null || (ip.size() != 4 && ip.size() != 16)) continue;
                try { addresses.add(InetAddress.getByAddress(ip.toByteArray())); }
                catch (UnknownHostException impossible) { throw new AssertionError(impossible); }
            }
            return Collections.unmodifiableList(addresses);
        }
    }
}
