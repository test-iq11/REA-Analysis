package iq.mustamsakati.rebuild;

import java.util.Arrays;

final class ScanProcessing {
    enum ColorMode {
        ORIGINAL("طبيعي"), ENHANCED("محسّن"), GREY("رمادي"), BALANCED("توازن اللون");
        final String label;
        ColorMode(String label) { this.label = label; }
    }

    record Settings(int scanner, int shadows, int haze, int spots) {
        Settings {
            if (!valid(scanner) || !valid(shadows) || !valid(haze) || !valid(spots)) {
                throw new IllegalArgumentException("Processing strength out of range");
            }
        }

        private static boolean valid(int amount) { return amount >= 0 && amount <= 100; }
        boolean enabled() { return scanner != 0 || shadows != 0 || haze != 0 || spots != 0; }
    }

    static final Settings OFF = new Settings(0, 0, 0, 0);
    static final Settings AUTO = new Settings(22, 32, 14, 18);

    interface Raster {
        void read(int row, int[] pixels);
        void write(int row, int[] pixels);
    }

    private ScanProcessing() {}

    static void apply(int width, int height, Raster raster, Settings settings) {
        if (!settings.enabled() || width < 1 || height < 1) return;
        LightMap lights = settings.shadows() > 0 ? lightMap(width, height, raster) : null;
        int[] above = new int[width], current = new int[width], below = new int[width], output = new int[width];
        raster.read(0, current);
        System.arraycopy(current, 0, above, 0, width);
        raster.read(Math.min(1, height - 1), below);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int pixel = current[x], value = luma(pixel);
                int color = chroma(pixel);
                // Stay within channel headroom to keep hues and paper markings intact.
                float delta = settings.scanner() * Math.max(-9, Math.min(9, (value - 138) * .074f)) / 100f;
                if (lights != null) {
                    float inkProtection = Math.max(0f, Math.min(1f, (value - 67) / 79f));
                    float colorProtection = Math.max(.12f, 1f - color / 83f);
                    delta += lights.lift(x, y) * inkProtection * colorProtection * settings.shadows() / 100f;
                }
                if (settings.haze() != 0 || settings.spots() != 0) {
                    int left = Math.max(0, x - 1), right = Math.min(width - 1, x + 1);
                    int a = luma(above[x]), b = luma(below[x]), c = luma(current[left]), d = luma(current[right]);
                    float middle = (a + b + c + d) * .25f;
                    if (settings.haze() != 0) {
                        float midtone = Math.max(0f, 1f - Math.abs(value - 140) / 100f);
                        float detail = Math.max(-14f, Math.min(14f, value - middle));
                        delta += (detail * .18f - 5 * midtone) * settings.haze() / 100f;
                    }
                    if (settings.spots() != 0 && x > 0 && x + 1 < width && y > 0 && y + 1 < height && color <= 18) {
                        float distance = middle - value;
                        int darkest = Math.min(Math.min(a, b), Math.min(c, d));
                        int lightest = Math.max(Math.max(a, b), Math.max(c, d));
                        if (middle > 148 && Math.abs(distance) >= 7 && Math.abs(distance) <= 24 && lightest - darkest <= 7
                                && quietDiagonals(above, below, x, middle)) {
                            delta += Math.max(-10f, Math.min(10f, distance * .65f)) * settings.spots() / 100f;
                        }
                    }
                }
                output[x] = shift(pixel, Math.round(delta));
            }
            raster.write(y, output);
            int[] reuse = above;
            above = current;
            current = below;
            below = reuse;
            if (y + 2 < height) raster.read(y + 2, below);
            else System.arraycopy(current, 0, below, 0, width);
        }
    }

    private static boolean quietDiagonals(int[] above, int[] below, int x, float middle) {
        return Math.abs(luma(above[x - 1]) - middle) <= 7 && Math.abs(luma(above[x + 1]) - middle) <= 7
                && Math.abs(luma(below[x - 1]) - middle) <= 7 && Math.abs(luma(below[x + 1]) - middle) <= 7;
    }

    private static int shift(int pixel, int requested) {
        int r = (pixel >>> 16) & 255, g = (pixel >>> 8) & 255, b = pixel & 255;
        int delta = Math.max(-Math.min(r, Math.min(g, b)), Math.min(requested, 255 - Math.max(r, Math.max(g, b))));
        return (pixel & 0xff000000) | ((r + delta) << 16) | ((g + delta) << 8) | (b + delta);
    }

    private static int luma(int pixel) {
        return (54 * ((pixel >>> 16) & 255) + 183 * ((pixel >>> 8) & 255) + 19 * (pixel & 255)) >>> 8;
    }

    private static int chroma(int pixel) {
        int r = (pixel >>> 16) & 255, g = (pixel >>> 8) & 255, b = pixel & 255;
        return Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b));
    }

    private record LightMap(float[] amounts, int columns, int rows, int width, int height) {
        float lift(int x, int y) {
            float gx = Math.max(0, Math.min(columns - 1, (x + .5f) * columns / width - .5f));
            float gy = Math.max(0, Math.min(rows - 1, (y + .5f) * rows / height - .5f));
            int left = (int) gx, right = Math.min(left + 1, columns - 1);
            int top = (int) gy, bottom = Math.min(top + 1, rows - 1);
            float u = gx - left, v = gy - top;
            return (amounts[top * columns + left] * (1 - u) + amounts[top * columns + right] * u) * (1 - v)
                    + (amounts[bottom * columns + left] * (1 - u) + amounts[bottom * columns + right] * u) * v;
        }
    }

    private static LightMap lightMap(int width, int height, Raster raster) {
        int columns = Math.max(2, Math.min(12, width / 45));
        int rows = Math.max(2, Math.min(12, height / 45));
        int blocks = rows * columns;
        int[][] histogram = new int[blocks][32];
        int[] coverage = new int[blocks], samples = new int[blocks], pixels = new int[width];
        int step = Math.max(1, Math.max(width, height) / 460);
        for (int y = step / 2; y < height; y += step) {
            raster.read(y, pixels);
            int row = y * rows / height * columns;
            for (int x = step / 2; x < width; x += step) {
                int block = row + x * columns / width;
                int value = luma(pixels[x]);
                coverage[block]++;
                if (value >= 70 && chroma(pixels[x]) < 47) {
                    histogram[block][value / 8]++;
                    samples[block]++;
                }
            }
        }
        int[] tone = new int[blocks], ranked = new int[blocks];
        int count = 0;
        for (int tile = 0; tile < blocks; tile++) {
            if (samples[tile] < 4 || samples[tile] * 5 < coverage[tile] * 2) continue;
            int seen = 0;
            int threshold = (samples[tile] * 4 + 4) / 5;
            for (int bin = 0; bin < 32; bin++) {
                seen += histogram[tile][bin];
                if (seen >= threshold) {
                    tone[tile] = bin * 8 + 4;
                    ranked[count++] = tone[tile];
                    break;
                }
            }
        }
        float[] amounts = new float[blocks];
        if (count * 3 >= blocks) {
            Arrays.sort(ranked, 0, count);
            int reference = Math.min(238, ranked[count * 4 / 5]);
            if (reference >= 148) for (int tile = 0; tile < blocks; tile++) {
                if (tone[tile] != 0) amounts[tile] = Math.max(0, Math.min(28, (reference - tone[tile] - 6) * .52f));
            }
        }
        return new LightMap(amounts, columns, rows, width, height);
    }
}
