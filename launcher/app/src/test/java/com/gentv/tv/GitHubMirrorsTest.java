package com.gentv.tv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.net.URL;
import java.util.Arrays;
import java.util.Collections;

import org.junit.Test;

public class GitHubMirrorsTest {
    @Test public void githubDownloadsTryEveryProxyBeforeGitHub() throws Exception {
        String asset = "https://github.com/earthpanda/Tivplay/releases/download/v0.1.3/Tivplay-v0.1.3.apk";
        assertEquals(Arrays.asList("https://ghfast.top/" + asset, "https://ghproxy.com/" + asset,
                "https://ghproxy.net/" + asset, asset), GitHubMirrors.routes(asset));
        String raw = "https://raw.githubusercontent.com/Elaine-Lynn/GenTV/update-manifest/config.json";
        assertEquals(4, GitHubMirrors.routes(raw).size());
    }

    @Test public void theApiAndOtherHostsGoDirect() throws Exception {
        for (String url : new String[]{"https://api.github.com/repos/a/b", "https://api.gentv.app/tv/releases/a.apk",
                "http://github.com/a/b", "https://user@github.com/a/b", "https://github.com:8443/a/b"}) {
            assertEquals(url, Collections.singletonList(url), GitHubMirrors.routes(url));
            assertFalse(url, GitHubMirrors.proxied(new URL(url)));
        }
    }

    @Test public void recognisesAndUnwrapsProxiedAddresses() {
        String asset = "https://github.com/a/b/releases/download/v1/a.apk";
        assertTrue(GitHubMirrors.isMirror("https://ghproxy.net/" + asset));
        assertFalse(GitHubMirrors.isMirror(asset));
        assertEquals(asset, GitHubMirrors.unwrap("https://ghfast.top/" + asset));
        assertEquals(asset, GitHubMirrors.unwrap(asset));
    }
}
