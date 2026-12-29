package com.gentv.tv;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

final class TestSupport {
    private TestSupport() { }

    static byte[] readFully(InputStream input) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        for (int read; (read = input.read(buffer)) != -1; ) output.write(buffer, 0, read);
        return output.toByteArray();
    }

    static String repeat(String value, int count) {
        StringBuilder repeated = new StringBuilder(value.length() * count);
        for (int i = 0; i < count; i++) repeated.append(value);
        return repeated.toString();
    }
}
