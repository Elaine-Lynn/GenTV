package com.gentv.tv;

/** Geometry and the two separable triangular passes of StackBlur. No Android dependencies. */
final class DialogBlur {
    static final int SAMPLE = 11;
    static final int RADIUS = 4;
    static final int GLASS = 0, SNAPSHOT = 1, NATIVE = 2;

    private DialogBlur() {}

    static int mode(int sdk, boolean reduced, boolean windowSurface, boolean crossWindowBlur,
                    boolean nested) {
        if (sdk < 21 || reduced || nested) return GLASS;
        return sdk >= 31 && windowSurface && crossWindowBlur ? NATIVE : SNAPSHOT;
    }

    /** Owns one native listener for the lifetime of an attached surface. */
    static final class Attachment {
        interface Register { Runnable start(); }

        private Runnable unregister;
        private boolean released;

        void attach(Register register) {
            if (released || unregister != null) return;
            Runnable cleanup = register.start();
            if (released) cleanup.run();
            else unregister = cleanup;
        }

        void release() {
            released = true;
            Runnable cleanup = unregister;
            unregister = null;
            if (cleanup != null) cleanup.run();
        }
    }

    static int sampleSize(int pixels) {
        return Math.max(1, (pixels + SAMPLE - 1) / SAMPLE);
    }

    /** Intersect a screen-space source with drawable bounds, returning drawable-local coordinates. */
    static boolean clip(int sourceX, int sourceY, int sourceWidth, int sourceHeight,
                        int panelX, int panelY, int left, int top, int right, int bottom, int[] out) {
        int x = sourceX - panelX, y = sourceY - panelY;
        out[0] = Math.max(left, x);
        out[1] = Math.max(top, y);
        out[2] = Math.min(right, x + sourceWidth);
        out[3] = Math.min(bottom, y + sourceHeight);
        return out[0] < out[2] && out[1] < out[3];
    }

    static void blur(int[] pixels, int width, int height) {
        // Use premultiplied channels so transparent pixels in a translucent host cannot darken the sample.
        long[] input = new long[pixels.length];
        long[] scratch = new long[pixels.length];
        for (int i = 0; i < pixels.length; i++) {
            int pixel = pixels[i];
            int a = pixel >>> 24;
            long r = ((pixel >>> 16) & 255) * a / 255;
            long g = ((pixel >>> 8) & 255) * a / 255;
            long b = (pixel & 255) * a / 255;
            input[i] = ((long) a << 48) | (r << 32) | (g << 16) | b;
        }
        pass(input, scratch, width, height, 1, width);
        pass(scratch, input, height, width, width, 1);
        for (int i = 0; i < pixels.length; i++) {
            long pixel = input[i];
            int a = (int) (pixel >>> 48);
            if (a == 0) {
                pixels[i] = 0;
            } else {
                int r = (int) ((pixel >>> 32) & 255) * 255 / a;
                int g = (int) ((pixel >>> 16) & 255) * 255 / a;
                int b = (int) (pixel & 255) * 255 / a;
                pixels[i] = (a << 24) | (r << 16) | (g << 8) | b;
            }
        }
    }

    private static void pass(long[] input, long[] output, int length, int lines, int step, int lineStep) {
        int divisor = (RADIUS + 1) * (RADIUS + 1);
        for (int line = 0; line < lines; line++) {
            int start = line * lineStep;
            long weighted = 0, incoming = 0, outgoing = 0;
            for (int j = -RADIUS; j <= RADIUS + 1; j++) {
                long sample = sample(input, start, step, length, j);
                if (j <= RADIUS) weighted += sample * (RADIUS + 1 - Math.abs(j));
                if (j <= 0) outgoing += sample;
                else incoming += sample;
            }
            for (int x = 0; x < length; x++) {
                // Each channel fits in its own 16-bit lane, including both rolling sums.
                output[start + x * step] = (weighted >>> 48) / divisor << 48
                        | ((weighted >>> 32) & 65535) / divisor << 32
                        | ((weighted >>> 16) & 65535) / divisor << 16
                        | (weighted & 65535) / divisor;
                weighted += incoming - outgoing;
                long middle = sample(input, start, step, length, x + 1);
                incoming += sample(input, start, step, length, x + RADIUS + 2) - middle;
                outgoing += middle - sample(input, start, step, length, x - RADIUS);
            }
        }
    }

    private static long sample(long[] input, int start, int step, int length, int position) {
        return input[start + Math.max(0, Math.min(length - 1, position)) * step];
    }
}
