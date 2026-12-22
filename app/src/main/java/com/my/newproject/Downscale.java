package com.my.newproject;

import android.graphics.Bitmap;

public final class Downscale {

    private Downscale() {
    }

    public static Bitmap boxRegion(Bitmap src, int srcX0, int srcX1, int srcY0, int srcY1, int size) {
        int sw = src.getWidth();
        int sh = src.getHeight();
        int xLeft = Math.max(0, Math.min(sw - 1, srcX0));
        int xRight = Math.max(xLeft + 1, Math.min(sw, srcX1));
        int yTop = Math.max(0, Math.min(sh - 1, srcY0));
        int yBottom = Math.max(yTop + 1, Math.min(sh, srcY1));
        int spanX = xRight - xLeft;
        int spanY = yBottom - yTop;
        int[] out = new int[size * size];

        for (int oy = 0; oy < size; oy++) {
            int y0 = yTop + (int) ((long) spanY * oy / size);
            int y1 = yTop + (int) ((long) spanY * (oy + 1) / size);
            if (y1 <= y0) y1 = y0 + 1;
            if (y1 > yBottom) y1 = yBottom;

            int rows = y1 - y0;
            int[] strip = new int[sw * rows];
            src.getPixels(strip, 0, sw, 0, y0, sw, rows);

            for (int ox = 0; ox < size; ox++) {
                int x0 = xLeft + (int) ((long) spanX * ox / size);
                int x1 = xLeft + (int) ((long) spanX * (ox + 1) / size);
                if (x1 <= x0) x1 = x0 + 1;
                if (x1 > xRight) x1 = xRight;

                long r = 0L, g = 0L, b = 0L;
                for (int y = 0; y < rows; y++) {
                    int base = y * sw;
                    for (int x = x0; x < x1; x++) {
                        int p = strip[base + x];
                        r += (p >> 16) & 0xFF;
                        g += (p >> 8) & 0xFF;
                        b += p & 0xFF;
                    }
                }
                int n = rows * (x1 - x0);
                if (n < 1) n = 1;
                out[oy * size + ox] = 0xFF000000
                        | ((int) (r / n) << 16)
                        | ((int) (g / n) << 8)
                        | (int) (b / n);
            }
        }
        return Bitmap.createBitmap(out, size, size, Bitmap.Config.ARGB_8888);
    }

    public static Bitmap box(Bitmap src, int srcY0, int srcY1, int size) {
        return boxRegion(src, 0, src.getWidth(), srcY0, srcY1, size);
    }
}
