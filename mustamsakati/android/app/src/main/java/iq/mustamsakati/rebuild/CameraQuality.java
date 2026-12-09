package iq.mustamsakati.rebuild;

final class CameraQuality {
    enum Advice {
        READY(null),
        STEADY("ثبّت الهاتف للحظة لتجنب اهتزاز الصورة."),
        GLARE("يظهر انعكاس على البطاقة. غيّر زاوية الإضاءة."),
        FRAME("حرّك المستمسك حتى تدخل حوافه الأربع داخل الإطار."),
        FOCUS("الصورة غير واضحة. قرّب الهاتف قليلًا أو انتظر التركيز.");

        final String label;
        Advice(String label) { this.label = label; }
    }

    record Frame(int[] light, int width, int height) {}

    private CameraQuality() {}

    static Frame sample(byte[] luma, int width, int height, int rotation) {
        int step = Math.max(1, (Math.max(width, height) + 159) / 160);
        boolean upright = rotation == 90 || rotation == 270;
        int baseWidth = width / step, baseHeight = height / step;
        int outWidth = upright ? baseHeight : baseWidth;
        int outHeight = upright ? baseWidth : baseHeight;
        int[] light = new int[outWidth * outHeight];
        for (int y = 0; y < baseHeight; y++) {
            for (int x = 0; x < baseWidth; x++) {
                int index = switch (rotation) {
                    case 90 -> x * outWidth + (outWidth - 1 - y);
                    case 180 -> (outHeight - 1 - y) * outWidth + (outWidth - 1 - x);
                    case 270 -> (outHeight - 1 - x) * outWidth + y;
                    default -> y * outWidth + x;
                };
                light[index] = Byte.toUnsignedInt(luma[y * step * width + x * step]);
            }
        }
        return new Frame(light, outWidth, outHeight);
    }

    static Advice inspect(Frame frame, Frame past, float aspect) {
        int[] pixels = frame.light();
        int width = frame.width(), height = frame.height();
        if (width < 20 || height < 20) return Advice.READY;
        double guideWidth = Math.min(.87 * width, .76 * height * aspect);
        double guideHeight = guideWidth / aspect;
        int left = (int) Math.ceil((width - guideWidth) / 2), top = (int) Math.ceil((height - guideHeight) / 2);
        int right = width - left, bottom = height - top;

        int bright = 0, videoWhite = 0, count = 0, edges = 0, strong = 0;
        int dark = 255, light = 0;
        long total = 0, movement = 0;
        boolean compare = past != null && past.width() == width && past.height() == height;
        for (int y = top + 1; y < bottom - 1; y++) for (int x = left + 1; x < right - 1; x++) {
            int i = y * width + x, value = pixels[i];
            count++;
            total += value;
            if (value >= 249) bright++;
            if (value >= 233) videoWhite++;
            dark = Math.min(dark, value);
            light = Math.max(light, value);
            int gradient = Math.abs(pixels[i + 1] - pixels[i - 1]) + Math.abs(pixels[i + width] - pixels[i - width]);
            if (gradient >= 10) edges++;
            if (gradient >= 29) strong++;
            if (compare) movement += Math.abs(value - past.light()[i]);
        }
        if (count < 1) return Advice.READY;
        if (compare && movement / (double) count >= 18) return Advice.STEADY;
        int highlights = light > 242 ? bright : videoWhite;
        if (highlights > .035 * count && highlights < .42 * count && total / (double) count < 219) return Advice.GLARE;

        int[] argb = new int[pixels.length];
        for (int i = 0; i < pixels.length; i++) argb[i] = 0xff000000 | pixels[i] * 0x010101;
        DocumentDetector.Result detected = DocumentDetector.detect(argb, width, height);
        if (detected.detected()) {
            for (Geometry.Point corner : detected.quad().points()) {
                double x = corner.x() * (width - 1), y = corner.y() * (height - 1);
                if (x < left - 3 || x > right + 3 || y < top - 3 || y > bottom + 3) return Advice.FRAME;
            }
        }
        if (light - dark > 38 && edges > .12 * count && strong < .035 * count) return Advice.FOCUS;
        return Advice.READY;
    }
}
