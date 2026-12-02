package com.gentv.tv;

import java.net.MalformedURLException;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Public GitHub download proxies. Every download from github.com or raw.githubusercontent.com tries them in this
 * order and then GitHub itself, moving on when a route cannot connect or does not answer with the file. What
 * arrives is still checked against a pinned SHA-256 or signing certificate, so a proxy can make a download fail
 * but cannot change what gets installed. The GitHub API is not proxied: none of these routes serve it.
 */
final class GitHubMirrors {
    static final String[] PREFIXES = {"https://ghfast.top/", "https://ghproxy.com/", "https://ghproxy.net/"};

    private GitHubMirrors() { }

    /** A public GitHub download address these proxies can carry. */
    static boolean proxied(URL url) {
        if (url == null || !"https".equals(url.getProtocol()) || url.getUserInfo() != null || url.getRef() != null
                || (url.getPort() != -1 && url.getPort() != 443)) return false;
        String host = url.getHost().toLowerCase(Locale.ROOT);
        return "github.com".equals(host) || "raw.githubusercontent.com".equals(host);
    }

    /** The proxies in order, then the address itself; just the address for anything else. */
    static List<URL> routes(URL url) throws MalformedURLException {
        if (!proxied(url)) return Collections.singletonList(url);
        List<URL> routes = new ArrayList<>(PREFIXES.length + 1);
        for (String prefix : PREFIXES) routes.add(new URL(prefix + url));
        routes.add(url);
        return routes;
    }

    static List<String> routes(String url) throws MalformedURLException {
        List<String> routes = new ArrayList<>();
        for (URL route : routes(new URL(url))) routes.add(route.toString());
        return routes;
    }

    /** Whether this address goes through one of the proxies. */
    static boolean isMirror(String url) {
        for (String prefix : PREFIXES) {
            if (url.startsWith(prefix)) return true;
        }
        return false;
    }

    /** The GitHub address a proxied one carries, or the address unchanged. */
    static String unwrap(String url) {
        for (String prefix : PREFIXES) {
            if (url.startsWith(prefix)) return url.substring(prefix.length());
        }
        return url;
    }
}
