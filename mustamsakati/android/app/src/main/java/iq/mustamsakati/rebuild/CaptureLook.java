package iq.mustamsakati.rebuild;

final class CaptureLook {
    record Balance(int redLift, int blueCut, boolean corroborated) {
        boolean needed() { return blueCut > 0; }
    }

    private CaptureLook() {}

    static Balance balance(int width, int height, ScanProcessing.Raster raster) {
        int[] pixels = new int[width], paper = new int[48], midtones = new int[48], paperRed = new int[48];
        int paperCount = 0, middleCount = 0, paperBlue = 0, middleBlue = 0;
        int step = Math.max(1, Math.max(width, height) / 180);
        int marginX = width / 14, marginY = height / 14;
        for (int y = marginY; y < height - marginY; y += step) {
            raster.read(y, pixels);
            for (int x = marginX; x < width - marginX; x += step) {
                int color = pixels[x];
                int r = (color >>> 16) & 255, g = (color >>> 8) & 255, b = color & 255;
                int maximum = Math.max(r, Math.max(g, b)), minimum = Math.min(r, Math.min(g, b));
                if (maximum - minimum > 45 || g < 62 || Math.abs(g - r) > 25 || maximum >= 253) continue;
                int blue = b - g;
                if (g >= 159) {
                    paperCount++;
                    if (blue >= 5 && b > r + 4) {
                        paperBlue++;
                        paper[Math.min(47, blue)]++;
                        paperRed[Math.max(0, g - r)]++;
                    }
                } else {
                    middleCount++;
                    if (blue >= 4 && b > r + 3) {
                        middleBlue++;
                        midtones[Math.min(47, blue)]++;
                    }
                }
            }
        }
        if (paperCount < 35 || paperBlue < .72 * paperCount) return new Balance(0, 0, false);
        int paperBias = median(paper, paperBlue);
        if (paperBias < 7) return new Balance(0, 0, false);
        int midBias = median(midtones, middleBlue);
        boolean corroborated = middleCount >= 24 && middleBlue >= .66 * middleCount
                && midBias >= Math.max(4, paperBias * .24) && midBias <= paperBias * 1.55;
        return new Balance(Math.min(9, Math.round(median(paperRed, paperBlue) * .55f)),
                Math.min(17, Math.round(paperBias * .61f)), corroborated);
    }

    static void neutralize(int width, int height, ScanProcessing.Raster raster) {
        neutralize(width, height, raster, balance(width, height, raster));
    }

    static void neutralize(int width, int height, ScanProcessing.Raster raster, Balance cast) {
        if (!cast.needed()) return;
        int[] pixels = new int[width];
        for (int y = 0; y < height; y++) {
            raster.read(y, pixels);
            for (int x = 0; x < width; x++) {
                int value = pixels[x];
                int r = (value >>> 16) & 255, g = (value >>> 8) & 255, b = value & 255;
                int range = Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b));
                if (range >= 64 || b <= g + 2 || b <= r + 1) continue;
                float strength = Math.min(1f, (64 - range) / 36f) * Math.min(1f, g / 100f);
                int red = r + Math.min(b - r, Math.round(cast.redLift * strength));
                int blue = b - Math.min(b - g, Math.round(cast.blueCut * strength));
                pixels[x] = (value & 0xff000000) | red << 16 | g << 8 | blue;
            }
            raster.write(y, pixels);
        }
    }

    static boolean softDetails(int[] pixels, int width, int height) {
        if (width < 24 || height < 24) return false;
        int[] luma = new int[pixels.length];
        for (int i = 0; i < pixels.length; i++) {
            int p = pixels[i];
            luma[i] = (54 * ((p >>> 16) & 255) + 183 * ((p >>> 8) & 255) + 19 * (p & 255)) >>> 8;
        }
        long broad = 0, fine = 0;
        int details = 0;
        for (int y = 6; y < height - 6; y += 2) for (int x = 6; x < width - 6; x += 2) {
            int i = y * width + x;
            int horizontal = Math.abs(luma[i + 3] - luma[i - 3]);
            int vertical = Math.abs(luma[i + 3 * width] - luma[i - 3 * width]);
            int contrast = Math.max(horizontal, vertical);
            if (contrast < 23) continue;
            int step = horizontal >= vertical ? 1 : width;
            int peak = Math.max(Math.abs(luma[i + step] - luma[i]), Math.abs(luma[i] - luma[i - step]));
            broad += contrast;
            fine += Math.min(contrast, peak);
            details++;
        }
        return details > Math.max(42, width * height / 220) && fine < .225 * broad;
    }

    private static int median(int[] counts, int total) {
        if (total == 0) return 0;
        int partial = 0;
        for (int i = 0; i < counts.length; i++) {
            partial += counts[i];
            if (partial * 2 >= total) return i;
        }
        return 0;
    }
}
