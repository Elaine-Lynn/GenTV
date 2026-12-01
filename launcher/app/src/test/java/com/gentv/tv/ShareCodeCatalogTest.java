package com.gentv.tv;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.net.URL;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

public class ShareCodeCatalogTest {
    @Test
    public void waitsForThePrimaryLimitToReset() {
        long serverTime = 1_796_004_000_000L;
        assertEquals(251_000, ShareCodeApkRepository.catalogRetryDelay(403, "0", "1796004250", null, serverTime));
        assertEquals(301_000, ShareCodeApkRepository.catalogRetryDelay(403, "0", "1796004250", "300", serverTime));
    }

    @Test
    public void honorsRetryAfterAndKeepsUnrelatedForbiddenResponsesSeparate() {
        assertEquals(91_000, ShareCodeApkRepository.catalogRetryDelay(403, "42", null, "90", 0));
        assertEquals(60_000, ShareCodeApkRepository.catalogRetryDelay(429, null, null, null, 0));
        assertEquals(0, ShareCodeApkRepository.catalogRetryDelay(403, "42", null, null, 0));
    }

    @Test
    public void cachedCatalogRetainsPinnedDownloadsAndTheirVerificationKeys() throws Exception {
        String blob = "f2ba8f84ab5c1bce84a7b441cb1959cfc7093b7f";
        String digest = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
        ShareCodeApkRepository.Apk raw = new ShareCodeApkRepository.Apk("TV/应用.apk", 3, blob,
                new URL("https://raw.githubusercontent.com/owner/repo/" + blob + "/TV/%E5%BA%94%E7%94%A8.apk"));
        JSONArray assets = new JSONArray().put(asset("main.apk", 1, "sha256:" + digest))
                .put(asset("legacy.apk", 2, ""));
        JSONArray releases = new JSONArray().put(new JSONObject().put("assets", assets));
        List<ShareCodeApkRepository.Apk> releaseApks = ShareCodeApkRepository.releaseApks(releases);
        List<ShareCodeApkRepository.Apk> expected = Arrays.asList(raw, releaseApks.get(0), releaseApks.get(1));

        String json = ShareCodeApkRepository.encodeCatalog(expected).toString();
        List<ShareCodeApkRepository.Apk> cached = ShareCodeApkRepository.decodeCatalog(new JSONArray(json));

        assertEquals(expected.size(), cached.size());
        for (int index = 0; index < cached.size(); index++) {
            assertEquals(expected.get(index).path, cached.get(index).path);
            assertEquals(expected.get(index).size, cached.get(index).size);
            assertEquals(expected.get(index).cacheKey, cached.get(index).cacheKey);
            assertEquals(expected.get(index).downloadUrl.toString(), cached.get(index).downloadUrl.toString());
        }
    }

    @Test
    public void selectsAnUnsplitOrDeviceCompatiblePlayTvBuild() {
        ShareCodeApkRepository.Apk arm32 = new ShareCodeApkRepository.Apk("PlayTV-armeabi-v7a.apk", 3, "");
        ShareCodeApkRepository.Apk arm64 = new ShareCodeApkRepository.Apk("PlayTV-arm64-v8a.apk", 3, "");
        ShareCodeApkRepository.Apk universal = new ShareCodeApkRepository.Apk("PlayTV-universal.apk", 3, "");
        List<ShareCodeApkRepository.Apk> splits = Arrays.asList(arm32, arm64);

        assertSame(arm64, ShareCodeApkRepository.selectPlayerApk(splits, new String[]{"arm64-v8a", "armeabi-v7a"}));
        assertSame(arm32, ShareCodeApkRepository.selectPlayerApk(splits, new String[]{"armeabi-v7a"}));
        assertNull(ShareCodeApkRepository.selectPlayerApk(splits, new String[]{"x86_64"}));
        assertSame(universal, ShareCodeApkRepository.selectPlayerApk(
                Arrays.asList(arm64, universal), new String[]{"arm64-v8a"}));
    }

    private static JSONObject asset(String name, int id, String digest) throws Exception {
        return new JSONObject().put("name", name).put("id", id).put("size", 3)
                .put("state", "uploaded").put("digest", digest)
                .put("browser_download_url", "https://github.com/owner/repo/releases/download/v1/" + name);
    }
}
