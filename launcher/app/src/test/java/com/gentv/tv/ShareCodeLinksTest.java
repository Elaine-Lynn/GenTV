package com.gentv.tv;

import org.junit.Test;

import java.util.HashSet;
import java.util.Locale;
import java.util.Random;
import java.util.Set;

import static org.junit.Assert.*;

public class ShareCodeLinksTest {
    @Test public void freshCodesAreFourDigits() {
        Random random = new Random(7);
        Set<String> used = new HashSet<>();
        for (int index = 0; index < 200; index++) {
            String code = ShareCodeLinks.nextCode(used, random);
            assertTrue(code, code.matches("[0-9]{4}"));
            assertTrue(used.add(code));
        }
    }

    @Test public void oneLetterAppearsOnlyAfterEveryDigitCodeIsTaken() {
        Set<String> used = new HashSet<>();
        for (int value = 0; value < 10_000; value++) used.add(String.format(Locale.ROOT, "%04d", value));
        Random random = new Random(11);
        for (int index = 0; index < 50; index++) {
            String code = ShareCodeLinks.nextCode(used, random);
            assertEquals(code, 1, ShareCodeLinks.letterCount(code));
            assertTrue(ShareCodeLinks.validCode(code));
            assertTrue(used.add(code));
        }
    }

    @Test public void lastFreeDigitCodeIsFoundBeforeLetters() {
        Set<String> used = new HashSet<>();
        for (int value = 0; value < 10_000; value++) used.add(String.format(Locale.ROOT, "%04d", value));
        used.remove("4821");
        assertEquals("4821", ShareCodeLinks.nextCode(used, new Random(3)));
    }

    @Test public void validCodesAreFourKeypadCharactersWithoutIOrO() {
        assertTrue(ShareCodeLinks.validCode("0427"));
        assertTrue(ShareCodeLinks.validCode("12A9"));
        assertFalse(ShareCodeLinks.validCode("ABC123"));
        assertFalse(ShareCodeLinks.validCode("12I4"));
        assertFalse(ShareCodeLinks.validCode("O123"));
        assertFalse(ShareCodeLinks.validCode("12a4"));
    }

    @Test public void tivplayAcceptsHttpsWithQueriesAndEncodedHash() {
        assertTrue(ShareCodeLinks.validPlaybackUrl("HTTPS://example.test/live%23hd.m3u8?quality=1"));
    }

    @Test public void normalizesPastedGitHubShareLinks() {
        String repo = "https://github.com/owner/apps";
        assertEquals(repo, ShareCodeLinks.shareUrl(" github.com/owner/apps” "));
        assertEquals(repo, ShareCodeLinks.shareUrl("<htps://www.GitHub.com/owner/apps>"));
        assertEquals(repo, ShareCodeLinks.shareUrl("\"https:/github.com/owner/apps\""));
        assertEquals(repo + "/tree/main/TV#readme",
                ShareCodeLinks.shareUrl("www.github.com/owner/apps/tree/main/TV#readme"));
        assertEquals("http://github.com:80/owner/apps", ShareCodeLinks.shareUrl("http://www.github.com:80/owner/apps"));
    }

    @Test public void preservesOtherHostsAndPlaybackUrls() {
        String media = "https://example.test/live.m3u8?token=a%2Fb";
        assertEquals(media, ShareCodeLinks.shareUrl(media));
        String impostor = "https://github.com.example.test/owner/apps";
        assertEquals(impostor, ShareCodeLinks.shareUrl(impostor));
        assertNull(ShareCodeLinks.shareUrl("github.com.example.test/owner/apps"));
        assertNull(ShareCodeLinks.shareUrl("https://github.com:443@example.test/owner/apps"));
        assertNull(ShareCodeLinks.shareUrl("https://example.test/live.m3u8\""));
    }

    @Test public void tivplayRejectsHttpAndFragmentsEvenThoughShareCodesAcceptThem() {
        String http = "http://example.test/live.m3u";
        String fragment = "https://example.test/#/list";
        assertNotNull(ShareCodeLinks.webUrl(http));
        assertNotNull(ShareCodeLinks.webUrl(fragment));
        assertFalse(ShareCodeLinks.validPlaybackUrl(http));
        assertFalse(ShareCodeLinks.validPlaybackUrl(fragment));
    }
}
