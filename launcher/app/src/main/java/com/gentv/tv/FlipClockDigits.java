package com.gentv.tv;

import android.graphics.Matrix;
import android.graphics.Path;

/** The numerals of the flip clocks: the design's own outlines, each in a 100 x 150 space. A 9 is the 6 turned over. */
final class FlipClockDigits {
    private static final String[] GLYPHS = {
            "M50 -2C82 -2 100 25 100 75S82 152 50 152 0 125 0 75 18 -2 50 -2Z M50 14C29 14 18 35 18 75S29 136 50 136 82 115 82 75 71 14 50 14Z",
            "M14 28L52 0H70V150H52V20L14 48Z",
            "M2 44C3 15 23 -2 51 -2C78 -2 97 15 97 39C97 58 87 69 68 89L24 133H99V150H1V137L56 79C73 61 79 53 79 40C79 25 67 14 50 14C32 14 20 26 20 44Z",
            "M3 40C5 15 23 -2 51 -2C78 -2 96 14 96 37C96 54 86 67 68 72V73C89 76 101 89 101 109C101 134 79 152 50 152C20 152 0 135 -1 109H17C19 126 31 136 51 136C70 136 83 125 83 109C83 91 70 82 48 82H33V66H47C66 66 78 56 78 40C78 24 67 14 50 14C33 14 22 24 21 40Z",
            "M63 0H87V100H106V116H87V150H69V116H-4V99Z M69 20L15 100H69Z",
            "M9 0H93V16H24L20 62C27 53 39 49 53 49C80 49 100 70 100 99C100 130 79 152 49 152C21 152 2 135 0 110H18C21 126 32 136 49 136C68 136 82 121 82 100C82 79 69 65 50 65C36 65 26 71 19 81H2Z",
            "M97 36H79C76 22 66 14 52 14C29 14 17 37 17 76H18C25 61 39 53 56 53C82 53 101 73 101 101C101 131 80 152 51 152C16 152 -1 126 -1 78C-1 26 19 -2 52 -2C77 -2 94 13 97 36Z M51 69C33 69 19 83 19 102S33 136 51 136C70 136 83 121 83 102S70 69 51 69Z",
            "M0 0H100V16L37 150H17L81 17H0Z",
            "M50 -2C77 -2 96 14 96 37C96 53 87 65 71 71V72C90 77 102 91 102 110C102 135 81 152 50 152S-2 135 -2 110C-2 91 10 77 29 72V71C13 65 4 53 4 37C4 14 23 -2 50 -2Z M50 13C33 13 22 23 22 39S33 65 50 65 78 55 78 39 67 13 50 13Z M50 80C30 80 16 91 16 108S30 137 50 137 84 125 84 108 70 80 50 80Z"};
    private static final Path[] PATHS = new Path[GLYPHS.length];

    private FlipClockDigits() { }

    /** Where digit i starts, with the optical correction for a 1. */
    static int offset(String value, int i, int spacing) {
        int x = 10 + i * spacing;
        if (value.length() != 2) return value.charAt(i) == '1' ? x + 5 : x;
        if (value.equals("11")) return x + (i == 0 ? 17 : -6);
        if (value.charAt(0) == '1') return x + (i == 0 ? 1 : -13);
        if (value.charAt(1) == '1') return x + (i == 0 ? 16 : 12);
        return x;
    }

    /** One digit in the coordinates of the whole number's view box. */
    static Path digit(String value, int i, int spacing) {
        int n = value.charAt(i) - '0';
        Matrix matrix = new Matrix();
        if (n == 9) matrix.setRotate(180, 50, 75);
        matrix.postTranslate(offset(value, i, spacing), 10);
        Path path = new Path();
        glyph(n == 9 ? 6 : n).transform(matrix, path);
        path.setFillType(Path.FillType.EVEN_ODD);
        return path;
    }

    private static synchronized Path glyph(int n) {
        if (PATHS[n] == null) PATHS[n] = parse(GLYPHS[n]);
        return PATHS[n];
    }

    /** The absolute M, L, H, V, C, S and Z commands of SVG path data, which is all these outlines use. */
    private static Path parse(String data) {
        Path path = new Path();
        int at = 0;
        char command = 'M';
        float x = 0, y = 0, startX = 0, startY = 0, controlX = 0, controlY = 0;
        float[] v = new float[6];
        while (at < data.length()) {
            char c = data.charAt(at);
            if (c == ' ') { at++; continue; }
            if (c >= 'A' && c <= 'Z') {
                command = c;
                at++;
                if (c == 'Z') { path.close(); x = startX; y = startY; }
                continue;
            }
            int count = command == 'C' ? 6 : command == 'S' ? 4 : command == 'H' || command == 'V' ? 1 : 2;
            for (int i = 0; i < count; i++) {
                while (data.charAt(at) == ' ') at++;
                int from = at++;
                while (at < data.length() && (Character.isDigit(data.charAt(at)) || data.charAt(at) == '.')) at++;
                v[i] = Float.parseFloat(data.substring(from, at));
            }
            switch (command) {
                case 'M': path.moveTo(x = startX = v[0], y = startY = v[1]); command = 'L'; break;
                case 'L': path.lineTo(x = v[0], y = v[1]); break;
                case 'H': path.lineTo(x = v[0], y); break;
                case 'V': path.lineTo(x, y = v[0]); break;
                case 'C':
                    path.cubicTo(v[0], v[1], controlX = v[2], controlY = v[3], x = v[4], y = v[5]);
                    break;
                case 'S':
                    path.cubicTo(2 * x - controlX, 2 * y - controlY, controlX = v[0], controlY = v[1], x = v[2], y = v[3]);
                    break;
                default: throw new IllegalArgumentException(data);
            }
        }
        return path;
    }
}
