package com.gentv.tv;

import static org.junit.Assert.assertArrayEquals;

import java.nio.charset.StandardCharsets;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

import org.junit.Test;

public class ChildPinHashTest {
    private static byte[] hex(String value) {
        byte[] out = new byte[value.length() / 2];
        for (int i = 0; i < out.length; i++) out[i] = (byte) Integer.parseInt(value.substring(i * 2, i * 2 + 2), 16);
        return out;
    }

    @Test public void matchesPublishedVector() throws Exception {
        // PBKDF2-HMAC-SHA256, P="password", S="salt", c=2, dkLen=32.
        assertArrayEquals(hex("ae4d0c95af6b46d32d0adff928f06dd02a303f8ef3c251dfd6e2d85a95474c43"),
                ChildPin.pbkdf2HmacSha256("password".getBytes(StandardCharsets.UTF_8),
                        "salt".getBytes(StandardCharsets.UTF_8), 2, 32));
    }

    @Test public void matchesThePlatformAlgorithmForAPin() throws Exception {
        byte[] salt = hex("00112233445566778899aabbccddeeff");
        PBEKeySpec key = new PBEKeySpec("1234".toCharArray(), salt, 60000, 256);
        byte[] platform = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(key).getEncoded();
        assertArrayEquals(platform, ChildPin.pbkdf2HmacSha256("1234".getBytes(StandardCharsets.UTF_8), salt, 60000, 32));
    }
}
