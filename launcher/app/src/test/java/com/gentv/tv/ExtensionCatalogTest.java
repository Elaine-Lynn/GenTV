package com.gentv.tv;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.*;

public class ExtensionCatalogTest {
    @Test public void malformedIdsAreNotAnAuthoritativeEmptyCatalog() throws Exception {
        assertTrue(ExtensionCatalog.ids(new org.json.JSONArray()).isEmpty());
        try {
            ExtensionCatalog.ids(new org.json.JSONArray("[null,{}, {\"id\":42}, {\"id\":\"\"}]"));
            fail("Broken entries became an empty extension baseline");
        } catch (java.io.IOException expected) { }
    }

    private static final String BASE = "https://api.example.com/tv/";
    private static final String SHOT = BASE + "extensions/gen-weather-home.jpg?v=0123456789abcdef";

    private static String catalog(String extra) {
        return "{\"extensions\":[{\"id\":\"gen-weather\",\"package\":\"com.gentv.weather\",\"source\":\"official\","
                + "\"name\":\"Gen 天气\",\"nameEn\":\"Gen Weather\",\"summary\":\"摘要\",\"summaryEn\":\"Summary\","
                + "\"description\":\"介绍\",\"descriptionEn\":\"About\",\"author\":\"GenTV 出品\",\"authorEn\":\"By GenTV\","
                + "\"tags\":[\"免费\"],\"tagsEn\":[\"Free\"],\"versionName\":\"1.0.0\","
                + "\"screenshots\":[{\"url\":\"" + SHOT + "\",\"caption\":\"桌面\",\"captionEn\":\"Home\"}]}" + extra + "]}";
    }

    @Test public void parsesLocalizedEntries() throws Exception {
        ExtensionCatalog.Entry zh = ExtensionCatalog.parse(catalog(""), BASE, true).get(0);
        assertEquals("Gen 天气", zh.name);
        assertEquals("免费", zh.tags.get(0));
        assertEquals("桌面", zh.screenshots.get(0).caption);
        assertTrue(zh.official);
        ExtensionCatalog.Entry en = ExtensionCatalog.parse(catalog(""), BASE, false).get(0);
        assertEquals("Gen Weather", en.name);
        assertEquals("By GenTV", en.author);
        assertEquals("Free", en.tags.get(0));
        assertEquals("1.0.0", en.versionName);
        assertEquals(SHOT, en.screenshots.get(0).url);
    }

    @Test public void presentationComesFromTheCatalogueAndIsOptional() throws Exception {
        String json = catalog("").replace("\"tags\":", "\"category\":\"tools\",\"headline\":\"出门前\","
                + "\"headlineEn\":\"Before you go\",\"intro\":\"第一行\\n第二行\",\"introEn\":\"Intro\","
                + "\"requirement\":\"需登录\",\"requirementEn\":\"Sign in\",\"notice\":\"提示\",\"noticeEn\":\"Note\",\"tags\":");
        ExtensionCatalog.Presentation zh = ExtensionCatalog.parse(json, BASE, true).get(0).presentation;
        assertEquals("tools", zh.category);
        assertEquals("出门前", zh.headline);
        assertEquals("第一行\n第二行", zh.intro);
        assertEquals("需登录", zh.requirement);
        assertEquals("提示", zh.notice);
        ExtensionCatalog.Presentation en = ExtensionCatalog.parse(json, BASE, false).get(0).presentation;
        assertEquals("Before you go", en.headline);
        assertEquals("Intro", en.intro);
        assertEquals("Sign in", en.requirement);
        assertEquals("Note", en.notice);
        ExtensionCatalog.Presentation none = ExtensionCatalog.parse(catalog(""), BASE, true).get(0).presentation;
        assertEquals("", none.category + none.headline + none.intro + none.requirement + none.notice);
    }

    @Test public void apkSdkRequirementIsOptionalAndAllowsTheExactApiLevel() throws Exception {
        org.json.JSONObject raw = new org.json.JSONObject()
                .put("url", BASE + "releases/demo.apk").put("size", 4096)
                .put("sha256", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")
                .put("signingCertificateSha256", "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb");
        assertTrue(ExtensionCatalog.apk(raw, BASE, null).supportsSdk(28));
        raw.put("minSdk", 29);
        ExtensionCatalog.Apk apk = ExtensionCatalog.apk(raw, BASE, null);
        assertEquals(29, apk.minSdk);
        assertFalse(apk.supportsSdk(28));
        assertTrue(apk.supportsSdk(29));
        assertTrue(apk.supportsSdk(30));
        raw.put("minSdk", "29");
        assertTrue(ExtensionCatalog.apk(raw, BASE, null).supportsSdk(28));
    }

    @Test public void weatherOnApi25ReportsSdkFromPublishedOrCachedCatalogueBeforeSignerLookup() throws Exception {
        String download = apk(BASE + "releases/gen-weather-v1.0.0-code1.apk");
        ExtensionCatalog.Apk cached = ExtensionCatalog.parse(withDownload(null, download), BASE, true).get(0).apk;
        ExtensionCatalog.Apk listed = ExtensionCatalog.parse(withDownload(null,
                download.replace("\"size\"", "\"minSdk\":26,\"size\"")), BASE, true).get(0).apk;
        assertFalse(listed.supportsSdk(25));
        assertTrue(listed.supportsSdk(26));
        java.util.function.BooleanSupplier unreadable = () -> {
            throw new AssertionError("GET_SIGNATURES must not run on an incompatible APK");
        };
        assertEquals(ExtensionCatalog.Apk.Check.UNSUPPORTED_ANDROID, listed.check(25, 0, unreadable));
        assertEquals(ExtensionCatalog.Apk.Check.UNSUPPORTED_ANDROID, cached.check(25, 26, unreadable));
        assertEquals(ExtensionCatalog.Apk.Check.VERIFIED, listed.check(26, 26, () -> true));
        assertEquals("8.0", ApkMinSdk.androidRelease(26));
    }

    @Test public void absentSdkOrNullArchiveDoesNotExcuseDamageOrASignerMismatch() throws Exception {
        ExtensionCatalog.Apk listed = ExtensionCatalog.parse(withDownload(null, apk(BASE + "releases/app.apk")),
                BASE, true).get(0).apk;
        assertEquals(ExtensionCatalog.Apk.Check.INVALID, listed.check(25, 0, () -> false));
        assertEquals(ExtensionCatalog.Apk.Check.INVALID, listed.check(25, 25, () -> false));
        assertEquals(ExtensionCatalog.Apk.Check.VERIFIED, listed.check(25, 25, () -> true));
    }

    @Test public void versionGateAlsoAppliesToSavedCatalogues() throws Exception {
        String gated = catalog("").replace("\"versionName\":\"1.0.0\",",
                "\"minHostVersion\":\"3.7.30\",\"versionName\":\"1.0.0\",");
        for (String version : new String[]{"3.7.9", "3.7.29", "3.7.30-rc1", "3.7", "", null}) {
            assertTrue(String.valueOf(version), ExtensionCatalog.parse(gated, BASE, true, version).isEmpty());
            assertEquals(1, ExtensionCatalog.parse(catalog(""), BASE, true, version).size());
        }
        for (String version : new String[]{"3.7.30", "3.7.100", "3.8.0", "4.0.0"}) {
            assertEquals(version, 1, ExtensionCatalog.parse(gated, BASE, true, version).size());
        }
    }

    @Test public void malformedVersionRequirementsAreHidden() throws Exception {
        for (String value : new String[]{"null", "true", "30730", "\"\"", "\"3.7\"", "\"3.7.030\"",
                "\"3.7.30-debug\"", "\"3.7.1000000\"", "[]"}) {
            String gated = catalog("").replace("\"versionName\":\"1.0.0\",",
                    "\"minHostVersion\":" + value + ",\"versionName\":\"1.0.0\",");
            assertTrue(value, ExtensionCatalog.parse(gated, BASE, true, "4.0.0").isEmpty());
        }
    }

    @Test public void readsWhatEachEntryShowsOnHome() throws Exception {
        String json = catalog("").replace("\"versionName\"",
                "\"homeShows\":[\"实时气温\",\" 空气质量 \",\"\",\"风速\",\"第四项\"],"
                        + "\"homeShowsEn\":[\"Live temperature\",\"Air quality\"],\"versionName\"");
        assertEquals(java.util.Arrays.asList("实时气温", "空气质量", "风速"),
                ExtensionCatalog.parse(json, BASE, true).get(0).homeShows);
        assertEquals(java.util.Arrays.asList("Live temperature", "Air quality"),
                ExtensionCatalog.parse(json, BASE, false).get(0).homeShows);
        assertTrue(ExtensionCatalog.parse(catalog(""), BASE, false).get(0).homeShows.isEmpty());
    }

    @Test public void skipsEntriesWithoutUsableScreenshotsOrSource() throws Exception {
        String foreign = ",{\"id\":\"x\",\"package\":\"com.example.x\",\"source\":\"community\",\"name\":\"X\","
                + "\"screenshots\":[{\"url\":\"https://elsewhere.example/x.jpg\"}]}";
        String unknownSource = ",{\"id\":\"y\",\"package\":\"com.example.y\",\"source\":\"verified\",\"name\":\"Y\","
                + "\"screenshots\":[{\"url\":\"" + SHOT + "\"}]}";
        String duplicate = ",{\"id\":\"z\",\"package\":\"com.gentv.weather\",\"source\":\"community\",\"name\":\"Z\","
                + "\"screenshots\":[{\"url\":\"" + SHOT + "\"}]}";
        List<ExtensionCatalog.Entry> entries = ExtensionCatalog.parse(catalog(foreign + unknownSource + duplicate), BASE, true);
        assertEquals(1, entries.size());
        assertEquals("gen-weather", entries.get(0).id);
    }

    @Test public void screenshotsMustBeFilesUnderTheExtensionsPath() {
        assertTrue(ExtensionCatalog.allowedImage(SHOT, BASE));
        assertTrue(ExtensionCatalog.allowedImage(BASE + "extensions/tivplay-home.png", BASE));
        for (String value : new String[]{"http://api.example.com/tv/extensions/a.jpg",
                "https://other.example/tv/extensions/a.jpg", BASE + "wallpapers/a.jpg",
                BASE + "extensions/../update", BASE + "extensions/%2e%2e%2fupdate", BASE + "extensions/a.jpg#x",
                BASE + "extensions/a.jpg?redirect=x", BASE + "extensions/catalog.json",
                "https://user@api.example.com/tv/extensions/a.jpg", BASE + "extensions/"}) {
            assertFalse(value, ExtensionCatalog.allowedImage(value, BASE));
        }
        assertFalse(ExtensionCatalog.allowedImage(SHOT, ""));
    }

    private static final String SHA = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String CERT = "fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210";

    private static String withDownload(String repository, String apk) {
        return catalog("").replace("\"versionName\":\"1.0.0\",",
                "\"versionName\":\"1.0.0\"," + (repository == null ? "" : "\"repository\":" + repository + ",")
                        + (apk == null ? "" : "\"apk\":" + apk + ","));
    }

    private static String apk(String url) {
        return "{\"url\":\"" + url + "\",\"fileName\":\"a.apk\",\"size\":9,\"sha256\":\"" + SHA
                + "\",\"versionName\":\"v0.2\",\"signingCertificateSha256\":\"" + CERT + "\"}";
    }

    private static final String REPO = "{\"url\":\"https://github.com/Owner/Demo\",\"fullName\":\"Owner/Demo\","
            + "\"description\":\"A demo\",\"stars\":5,\"forks\":1,\"license\":\"MIT\",\"pushedAt\":\"2026-12-01T01:00:00Z\"}";

    @Test public void readsHostedDownloads() throws Exception {
        ExtensionCatalog.Entry entry = ExtensionCatalog.parse(
                withDownload(null, apk(BASE + "releases/gen-weather-v1.0.0-code1.apk")), BASE, true).get(0);
        assertNull(entry.repository);
        assertEquals(BASE + "releases/gen-weather-v1.0.0-code1.apk", entry.apk.url);
        assertEquals(9, entry.apk.size);
        assertEquals(SHA, entry.apk.sha256);
        assertEquals(CERT, entry.apk.certificate);
        // A catalogue saved before updates existed has no version code, and then offers none.
        assertEquals(0, entry.apk.versionCode);
        String coded = apk(BASE + "releases/gen-weather-v1.0.0-code1.apk").replace("\"size\"", "\"versionCode\":7,\"size\"");
        assertEquals(7, ExtensionCatalog.parse(withDownload(null, coded), BASE, true).get(0).apk.versionCode);
        assertEquals("v0.2", entry.versionName);
    }

    @Test public void acceptsMirroredApksUpToTheServerLimit() throws Exception {
        String json = apk(BASE + "releases/gentv-ext-" + SHA + ".apk");
        long limit = 256L * 1024 * 1024;
        ExtensionCatalog.Entry atLimit = ExtensionCatalog.parse(withDownload(REPO,
                json.replace("\"size\":9,", "\"size\":" + limit + ",")), BASE, true).get(0);
        assertEquals(limit, atLimit.apk.size);
        ExtensionCatalog.Entry tooLarge = ExtensionCatalog.parse(withDownload(REPO,
                json.replace("\"size\":9,", "\"size\":" + (limit + 1) + ",")), BASE, true).get(0);
        assertNull(tooLarge.apk);
    }

    @Test public void readsCommunityRepositoriesAndTheirReleases() throws Exception {
        String url = "https://github.com/Owner/Demo/releases/download/v0.2/Demo-v0.2.apk";
        ExtensionCatalog.Entry entry = ExtensionCatalog.parse(withDownload(REPO, apk(url)), BASE, true).get(0);
        assertEquals("https://github.com/Owner/Demo", entry.repository.url);
        assertEquals("Owner/Demo", entry.repository.fullName);
        assertEquals(5, entry.repository.stars);
        assertEquals("MIT", entry.repository.license);
        assertTrue(entry.repository.detailed);
        assertEquals(url, entry.apk.url);
        ExtensionCatalog.Entry bare = ExtensionCatalog.parse(withDownload(
                "{\"url\":\"https://github.com/Owner/Demo\",\"fullName\":\"Owner/Demo\"}", null), BASE, true).get(0);
        assertFalse(bare.repository.detailed);
        assertNull(bare.apk);
    }

    @Test public void refusesDownloadsFromAnywhereElse() throws Exception {
        String[] urls = {"https://evil.example/tv/releases/a.apk", BASE + "releases/../a.apk", BASE + "extensions/a.apk",
                "http://api.example.com/tv/releases/a.apk", "https://github.com/Other/Demo/releases/download/v1/a.apk",
                "https://github.com/Owner/Demo/archive/a.apk", BASE + "releases/a.apk?x=1"};
        for (String url : urls) {
            assertNull(url, ExtensionCatalog.parse(withDownload(REPO, apk(url)), BASE, true).get(0).apk);
        }
        // A GitHub asset is only trusted for the entry's own repository.
        assertNull(ExtensionCatalog.parse(withDownload(null,
                apk("https://github.com/Owner/Demo/releases/download/v1/a.apk")), BASE, true).get(0).apk);
        // Hash and signer are both required.
        assertNull(ExtensionCatalog.parse(withDownload(null,
                apk(BASE + "releases/a.apk").replace(CERT, "")), BASE, true).get(0).apk);
        assertNull(ExtensionCatalog.parse(withDownload("{\"url\":\"https://github.com/x/y\",\"fullName\":\"Owner/Demo\"}",
                null), BASE, true).get(0).repository);
    }
}
