package com.gentv.tv;

import android.content.Context;
import android.os.Build;
import android.util.Log;
import java.io.InputStream;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.Enumeration;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

/**
 * The GenTV API can chain to ISRG Root X1 (Let's Encrypt), which Android added only in 7.1.1. On older systems every
 * HTTPS call (updates, wallpaper, icons) failed with "Trust anchor not found". Below API 25 the process-wide
 * HTTPS default trusts the system's own CAs plus the bundled ISRG Root X1; hostname and chain checks are unchanged.
 * Android 4.2-4.4 also get TLS 1.2 switched on here.
 */
final class LegacyTrust {
    private static volatile X509TrustManager installedManager;

    private LegacyTrust() {}

    static void install(Context context) {
        if (Build.VERSION.SDK_INT >= 25) return;
        try {
            KeyStore store = KeyStore.getInstance(KeyStore.getDefaultType());
            store.load(null, null);
            KeyStore system = KeyStore.getInstance("AndroidCAStore");
            system.load(null, null);
            for (Enumeration<String> aliases = system.aliases(); aliases.hasMoreElements(); ) {
                String alias = aliases.nextElement();
                store.setCertificateEntry(alias, system.getCertificate(alias));
            }
            try (InputStream in = context.getResources().openRawResource(R.raw.isrg_root_x1)) {
                X509Certificate root = (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(in);
                store.setCertificateEntry("gentv:isrg_root_x1", root);
            }
            X509TrustManager manager = trustManager(store);
            HttpsURLConnection.setDefaultSSLSocketFactory(socketFactory(manager));
            installedManager = manager;
        } catch (Throwable error) {
            Log.w("GenTV.Tls", "Legacy trust not installed", error);
        }
    }

    static X509TrustManager installedManager() { return installedManager; }

    static X509TrustManager trustManager(KeyStore store) throws GeneralSecurityException {
        TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        factory.init(store);
        for (TrustManager manager : factory.getTrustManagers()) {
            if (manager instanceof X509TrustManager) return (X509TrustManager) manager;
        }
        throw new GeneralSecurityException("No X.509 trust manager");
    }

    static SSLSocketFactory socketFactory(X509TrustManager manager) throws GeneralSecurityException {
        SSLContext tls = SSLContext.getInstance("TLS");
        tls.init(null, new TrustManager[]{manager}, null);
        SSLSocketFactory factory = tls.getSocketFactory();
        return Build.VERSION.SDK_INT < 20 ? new LegacyTls12SocketFactory(factory) : factory;
    }
}
