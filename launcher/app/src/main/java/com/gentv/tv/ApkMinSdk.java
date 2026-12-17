package com.gentv.tv;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.Charset;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Reads the SDK requirement even when Android's archive parser refuses the APK on this device. */
final class ApkMinSdk {
    private static final int MAX_MANIFEST = 4 * 1024 * 1024;
    private static final String ANDROID_NS = "http://schemas.android.com/apk/res/android";
    private static final Charset UTF8 = Charset.forName("UTF-8"), UTF16 = Charset.forName("UTF-16LE");

    private ApkMinSdk() { }

    /** Returns 0 when the requirement cannot be read. The installer's normal checks still apply. */
    static int read(File file) {
        try (ZipFile zip = new ZipFile(file)) {
            ZipEntry entry = zip.getEntry("AndroidManifest.xml");
            if (entry == null || entry.getSize() > MAX_MANIFEST) return 0;
            try (InputStream input = zip.getInputStream(entry)) {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int count;
                while ((count = input.read(buffer, 0, Math.min(buffer.length, MAX_MANIFEST + 1 - bytes.size()))) > 0) {
                    bytes.write(buffer, 0, count);
                    if (bytes.size() > MAX_MANIFEST) return 0;
                }
                return parse(bytes.toByteArray());
            }
        } catch (IOException | IllegalArgumentException | IndexOutOfBoundsException unreadable) {
            return 0;
        }
    }

    static int parse(byte[] bytes) {
        ByteBuffer data = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        require(bytes.length >= 8 && u16(data, 0) == 3 && u16(data, 2) == 8 && data.getInt(4) == bytes.length);
        StringPool strings = null;
        int depth = 0, minimum = 1;
        boolean manifest = false, declared = false;
        for (int at = 8; at < bytes.length;) {
            require(bytes.length - at >= 8);
            int type = u16(data, at), header = u16(data, at + 2), size = data.getInt(at + 4);
            require(header >= 8 && size >= header && size <= bytes.length - at);
            if (type == 1) {
                require(strings == null && header >= 28);
                strings = new StringPool(data, at, header, size);
            } else if (type == 0x102) {
                require(strings != null && header == 16 && size >= 36);
                if (depth == 0) {
                    require(!manifest && "manifest".equals(strings.get(data.getInt(at + 20))));
                    manifest = true;
                } else if (depth == 1 && "uses-sdk".equals(strings.get(data.getInt(at + 20)))) {
                    int start = u16(data, at + 24), width = u16(data, at + 26), count = u16(data, at + 28);
                    require(start >= 20 && width >= 20 && 16L + start + (long) count * width <= size);
                    for (int i = 0; i < count; i++) {
                        int attr = at + 16 + start + i * width;
                        int namespace = data.getInt(attr);
                        if (namespace < 0 || !"minSdkVersion".equals(strings.get(data.getInt(attr + 4)))
                                || !ANDROID_NS.equals(strings.get(namespace))) continue;
                        require(!declared && u16(data, attr + 12) == 8);
                        declared = true;
                        int kind = data.get(attr + 15) & 255, value = data.getInt(attr + 16);
                        require(kind == 16 || kind == 17 || kind == 3);
                        minimum = kind == 3 ? Integer.parseInt(strings.get(value)) : value;
                        require(minimum > 0 && minimum <= 10000);
                    }
                }
                depth++;
            } else if (type == 0x103) {
                require(header == 16 && size >= 24 && depth > 0);
                depth--;
            }
            at += size;
        }
        require(manifest && depth == 0);
        return minimum;
    }

    private static final class StringPool {
        final ByteBuffer data;
        final int offsets, start, end, count;
        final boolean utf8;

        StringPool(ByteBuffer data, int at, int header, int size) {
            this.data = data;
            count = data.getInt(at + 8);
            int offset = data.getInt(at + 20);
            require(count >= 0 && header + 4L * count <= offset && offset <= size);
            offsets = at + header;
            start = at + offset;
            end = at + size;
            utf8 = (data.getInt(at + 16) & 256) != 0;
        }

        String get(int index) {
            require(index >= 0 && index < count);
            int offset = data.getInt(offsets + 4 * index);
            require(offset >= 0 && offset < end - start);
            int at = start + offset;
            if (utf8) {
                int first = byteAt(at);
                at += first < 128 ? 1 : 2; // UTF-16 length, followed by the byte length.
                int length = byteAt(at++);
                if (length >= 128) length = ((length & 127) << 8) | byteAt(at++);
                require(length < end - at && byteAt(at + length) == 0);
                return new String(data.array(), at, length, UTF8);
            }
            int length = wordAt(at);
            at += 2;
            if (length >= 32768) {
                length = ((length & 32767) << 16) | wordAt(at);
                at += 2;
            }
            require(2L * length + 2 <= end - at && wordAt(at + length * 2) == 0);
            return new String(data.array(), at, length * 2, UTF16);
        }

        private int byteAt(int at) { require(at < end); return data.get(at) & 255; }
        private int wordAt(int at) { require(at <= end - 2); return u16(data, at); }
    }

    private static int u16(ByteBuffer data, int at) { return data.getShort(at) & 65535; }

    private static void require(boolean valid) {
        if (!valid) throw new IllegalArgumentException("Invalid Android manifest");
    }

    static String androidRelease(int sdk) {
        switch (sdk) {
            case 21: return "5.0";
            case 22: return "5.1";
            case 23: return "6.0";
            case 24: return "7.0";
            case 25: return "7.1";
            case 26: return "8.0";
            case 27: return "8.1";
            case 28: return "9";
            case 29: return "10";
            case 30: return "11";
            case 31: return "12";
            case 32: return "12L";
            default: return sdk >= 33 && sdk <= 37 ? Integer.toString(sdk - 20) : "";
        }
    }
}
