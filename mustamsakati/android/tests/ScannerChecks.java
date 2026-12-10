package iq.mustamsakati.rebuild;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import javax.imageio.ImageIO;

import iq.mustamsakati.rebuild.Geometry.Point;
import iq.mustamsakati.rebuild.Geometry.Quad;

public final class ScannerChecks {
    private static final int WIDTH = 440;
    private static final int HEIGHT = 330;

    public static void main(String[] arguments) throws Exception {
        Quad slanted = new Quad(new Point(.18, .19), new Point(.87, .27),
                new Point(.74, .84), new Point(.11, .68));
        Quad left = new Quad(new Point(.035, .19), new Point(.68, .14),
                new Point(.72, .86), new Point(.06, .88));
        int[][] cases = {
            scene(slanted, 223, 58, 5, true),
            scene(slanted, 63, 216, 5, true),
            scene(slanted, 143, 114, 3, true),
            scene(left, 216, 82, 9, true),
            scene(slanted, 225, 63, 12, true),
            scene(slanted, 144, 124, 3, true),
            colorScene(left, 0x917659, 0x5280AA, 4, true),
        };
        String[] names = {"skewed light", "skewed dark", "lower contrast", "left edge", "shadows and noise",
                "very low contrast", "equal-luminance colored card"};
        for (int i = 0; i < cases.length; i++) checkDetection(names[i], cases[i], i == 3 || i == 6 ? left : slanted);
        int[] empty = new int[WIDTH * HEIGHT];
        Arrays.fill(empty, 0xff777777);
        require(!DocumentDetector.detect(empty, WIDTH, HEIGHT).detected(), "uniform background must stay manual");
        Random random = new Random(11);
        for (int i = 0; i < empty.length; i++) empty[i] = grey(110 + random.nextInt(24));
        require(!DocumentDetector.detect(empty, WIDTH, HEIGHT).detected(), "noise must stay manual");
        difficultBorders();
        cameraQuality();
        photoProcessing();
        captureLook();

        Quad moved = left.move(0, new Point(-.8, .22));
        require(moved.topLeft().x() == 0, "manual left corner must clamp to the image");
        require(left.move(0, new Point(.95, .95)).equals(left), "crossed corners must be rejected");
        for (int edge = 0; edge < 4; edge++) {
            int second = (edge + 1) % 4;
            Quad shifted = slanted.moveEdge(edge, .02, .03);
            require(shifted.point(edge).distance(new Point(slanted.point(edge).x() + .02, slanted.point(edge).y() + .03)) < 1e-9,
                    "first endpoint must move with its edge");
            require(shifted.point(second).distance(new Point(slanted.point(second).x() + .02, slanted.point(second).y() + .03)) < 1e-9,
                    "second endpoint must move by the same amount");
            require(shifted.point((edge + 2) % 4).equals(slanted.point((edge + 2) % 4))
                    && shifted.point((edge + 3) % 4).equals(slanted.point((edge + 3) % 4)), "other corners must stay fixed");
        }
        Quad leftLimit = left.moveEdge(3, -.9, 0);
        require(leftLimit.valid() && leftLimit.topLeft().x() < .0001 && leftLimit.topLeft().x() >= 0,
                "edge must stop at the image border");
        require(Math.abs(leftLimit.bottomLeft().x() - leftLimit.topLeft().x() - .025) < 1e-9,
                "clamping must preserve the slope of the moved edge");
        require(slanted.moveEdge(0, 0, .95).valid(), "an edge must stop before crossing the opposite edge");
        Quad restored = left.clockwise().clockwise().clockwise().clockwise();
        for (int i = 0; i < 4; i++) require(restored.point(i).distance(left.point(i)) < 1e-9, "rotation must round trip");
        for (double x : new double[]{0, 5, 180, 355, 360}) for (double y : new double[]{0, 45, 250, 510}) {
            Geometry.Lens lens = Geometry.lens(x, y, 360, 510, 114, 22);
            require(lens.sampleX() == x && lens.sampleY() == y, "lens focal point must never move when the frame clamps");
            require(lens.left() >= 0 && lens.left() + 114 <= 360 && lens.top() >= 0 && lens.top() + 114 <= 510,
                    "lens frame must stay within the editor");
        }
        long[] times = new long[50];
        for (int i = 0; i < times.length; i++) {
            long start = System.nanoTime();
            require(DocumentDetector.detect(cases[i % cases.length], WIDTH, HEIGHT).detected(), "repeat detection");
            times[i] = (System.nanoTime() - start) / 1_000_000;
        }
        Arrays.sort(times);
        System.out.printf("50 detections at 440 × 330 on host JVM: p50=%d ms, p95=%d ms%n", times[24], times[47]);
        if (arguments.length > 0) pdfFixture(Path.of(arguments[0]));
        System.out.println("Scanner checks passed");
    }

    private static void checkDetection(String name, int[] pixels, Quad expected) {
        DocumentDetector.Result actual = DocumentDetector.detect(pixels, WIDTH, HEIGHT);
        double worst = 0;
        for (int i = 0; i < 4; i++) worst = Math.max(worst, actual.quad().point(i).distance(expected.point(i)));
        System.out.printf("%s: confidence=%.3f, worst normalized corner error=%.3f%n", name, actual.confidence(), worst);
        require(actual.detected() && worst < .045, name + " detection outside tolerance");
    }

    private static int[] scene(Quad card, int paper, int desk, int noise, boolean text) {
        return colorScene(card, paper * 0x010101, desk * 0x010101, noise, text);
    }

    private static int[] colorScene(Quad card, int paper, int desk, int noise, boolean text) {
        int[] pixels = new int[WIDTH * HEIGHT];
        Random random = new Random(24);
        for (int y = 0; y < HEIGHT; y++) for (int x = 0; x < WIDTH; x++) {
            Point p = new Point((double) x / (WIDTH - 1), (double) y / (HEIGHT - 1));
            boolean inside = true;
            for (int edge = 0; edge < 4; edge++) {
                if (Geometry.cross(card.point(edge), card.point((edge + 1) % 4), p) < 0) inside = false;
            }
            int fill = inside ? paper : desk;
            int shade = -y / 35 - Math.max(0, 18 - Math.abs(x - 240) / 8);
            if (text && inside && x > 90 && x < 260 && y > 120 && y < 210 && y % 15 < 3) {
                shade += (paper > desk ? -1 : 1) * 60;
            }
            shade += random.nextInt(2 * noise + 1) - noise;
            pixels[y * WIDTH + x] = 0xff000000 | (channel(fill >>> 16, shade) << 16)
                    | (channel(fill >>> 8, shade) << 8) | channel(fill, shade);
        }
        return pixels;
    }

    private static int channel(int color, int shade) {
        return (int) Geometry.clamp((color & 255) + shade, 0, 255);
    }

    private static int grey(int luma) {
        int v = (int) Geometry.clamp(luma, 0, 255);
        return 0xff000000 | (v * 0x010101);
    }

    private static void difficultBorders() {
        Quad joined = new Quad(new Point(.16,.23), new Point(.83,.26), new Point(.81,.81), new Point(.14,.78));
        Quad board = new Quad(new Point(.25,.31), new Point(.75,.31), new Point(.75,.73), new Point(.25,.73));
        Quad tilted = new Quad(new Point(.21,.19), new Point(.85,.27), new Point(.77,.83), new Point(.13,.74));
        Quad[] expected = {joined, board, tilted, tilted};
        String[] names = {"adjoining bright object", "card on clipboard", "uneven light", "occluded corner"};
        for (int caseIndex = 0; caseIndex < expected.length; caseIndex++) {
            Random random = new Random(33);
            int[] pixels = new int[WIDTH * HEIGHT];
            Quad outline = expected[caseIndex];
            for (int y = 0; y < HEIGHT; y++) for (int x = 0; x < WIDTH; x++) {
                double u = x / (double) (WIDTH - 1), v = y / (double) (HEIGHT - 1);
                boolean inside = true;
                Point point = new Point(u, v);
                for (int edge = 0; edge < 4; edge++) {
                    if (Geometry.cross(outline.point(edge), outline.point((edge + 1) % 4), point) < 0) inside = false;
                }
                int value = inside ? 205 : 73;
                if (caseIndex == 0 && !inside && (u > .79 && u < .96 && v > .42 && v < .66
                        || u > .32 && u < .56 && v > .11 && v < .24 || u > .04 && u < .17 && v > .54 && v < .66)) value = 205;
                if (caseIndex == 1) value = inside ? 205 : u > .20 && u < .82 && v > .055 && v < .90 ? 144 : 32;
                if (caseIndex == 2) value = (inside ? 196 : 105) + (u > .48 ? 42 : -35) - (int) (38 * v);
                if (caseIndex == 3 && Math.hypot((u - .813) * 1.45, v - .25) < .116) value = 73;
                if (inside && x > 149 && x < 275 && y > 145 && y < 194 && y % 9 < 2) value -= 55;
                pixels[y * WIDTH + x] = grey(value + random.nextInt(7) - 3);
            }
            DocumentDetector.Result result = DocumentDetector.detect(pixels, WIDTH, HEIGHT,
                    caseIndex == 1 ? 85.6 / 53.98 : 0, caseIndex == 1);
            double error = 0;
            for (int i = 0; i < 4; i++) error = Math.max(error, result.quad().point(i).distance(outline.point(i)));
            System.out.printf("%s: worst normalized corner error=%.3f%n", names[caseIndex], error);
            require(result.detected() && error < .022, names[caseIndex] + " should identify the visible perimeter");
            if (caseIndex == 0) require(result.weakEdge() >= 0, "the obscured perimeter should remain highlighted");
        }
    }

    private static void captureLook() {
        int w = 144, h = 96;
        int[] pixels = new int[w * h];
        Arrays.fill(pixels, 0xffb8c6dd);
        for (int y = 30; y < 62; y++) {
            Arrays.fill(pixels, y * w + 18, y * w + 98, 0xff737e91);
            Arrays.fill(pixels, y * w + 108, y * w + 128, 0xff316fba);
        }
        require(CaptureLook.balance(w, h, raster(pixels, w)).corroborated(), "blue cast across two tones should be recognized");
        CaptureLook.neutralize(w, h, raster(pixels, w));
        require((pixels[0] & 255) < 0xdd && ((pixels[0] >>> 16) & 255) >= 0xb8, "neutral corrections should reduce blue bias");
        require(pixels[35 * w + 116] == 0xff316fba, "color correction must leave saturated print unchanged");
        Arrays.fill(pixels, 0xffe4e7ed);
        for (int y = 30; y < 62; y++) Arrays.fill(pixels, y * w + 18, y * w + 98, 0xff838383);
        require(!CaptureLook.balance(w, h, raster(pixels, w)).corroborated(), "a pale blue background with neutral print is not an automatic cast");
        int[] sharp = new int[w * h];
        int[] soft = new int[w * h];
        for (int y=0; y<h; y++) for (int x=0; x<w; x++) {
            sharp[y*w+x] = grey(x % 30 < 15 ? 78 : 220);
            soft[y*w+x] = grey(85 + Math.min(x % 30, 29 - x % 30) * 9);
        }
        require(!CaptureLook.softDetails(sharp,w,h), "sharp strokes should not trigger a retake hint");
        require(CaptureLook.softDetails(soft,w,h), "broad soft strokes should trigger a retake hint");
    }

    private static void cameraQuality() {
        final int size = 120;
        byte[] backdrop = new byte[size * size];
        Arrays.fill(backdrop, (byte) 100);
        CameraQuality.Frame steady = CameraQuality.sample(backdrop, size, size, 90);
        require(CameraQuality.inspect(steady, null, 1.6f) == CameraQuality.Advice.READY, "even light is not glare");
        byte[] glare = backdrop.clone();
        for (int y = 50; y < 67; y++) for (int x = 49; x < 75; x++) glare[y * size + x] = (byte) 235;
        require(CameraQuality.inspect(CameraQuality.sample(glare, size, size, 270), null, 1.6f)
                == CameraQuality.Advice.GLARE, "local video-range glare should be detected");
        byte[] shifted = backdrop.clone();
        Arrays.fill(shifted, (byte) 145);
        require(CameraQuality.inspect(CameraQuality.sample(shifted, size, size, 90), steady, 1.6f)
                == CameraQuality.Advice.STEADY, "unstable frames should suggest holding still");
        byte[] clipped = backdrop.clone();
        for (int y = 17; y < 81; y++) for (int x = 14; x < 103; x++) clipped[y * size + x] = (byte) 198;
        require(CameraQuality.inspect(CameraQuality.sample(clipped, size, size, 0), null, 1.6f)
                == CameraQuality.Advice.FRAME, "detected corners above the guide should invite reframing");
    }

    private static void photoProcessing() {
        int width = 160, height = 120;
        int[] scene = new int[width * height];
        for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) {
            scene[y * width + x] = grey(x < width / 2 ? 151 : 216);
        }
        int ink = 33 * width + 35, colored = 35 * width + 38, speck = 35 * width + 119;
        scene[ink] = grey(35);
        scene[colored] = 0xffbc4839;
        scene[speck] = grey(200);
        require(Arrays.equals(scene, processed(scene, width, height, ScanProcessing.OFF)), "off must leave every pixel unchanged");
        int[] shade = processed(scene, width, height, new ScanProcessing.Settings(0, 100, 0, 0));
        require((shade[32 * width + 22] & 255) > 151 && shade[32 * width + 129] == grey(216),
                "shadow reduction should lift only the darker paper region");
        require(shade[ink] == scene[ink], "shadow correction must protect dark print");
        int[] dust = processed(scene, width, height, new ScanProcessing.Settings(0, 0, 0, 100));
        require((dust[speck] & 255) > 200 && (dust[speck] & 255) < 216 && dust[ink] == scene[ink],
                "spot setting should soften pale isolated spots and retain dark dots");
        int[] automatic = processed(scene, width, height, ScanProcessing.AUTO);
        int color = automatic[colored];
        require(((color >>> 16) & 255) - ((color >>> 8) & 255) == 0xbc - 0x48
                && ((color >>> 8) & 255) - (color & 255) == 0x48 - 0x39, "auto must retain color differences");
        require(Math.abs((automatic[ink] & 255) - 35) <= 4, "automatic treatment should not wipe dark print");
        int[] haze = processed(scene, width, height, new ScanProcessing.Settings(0, 0, 100, 0));
        require(haze[30 * width + 30] != scene[30 * width + 30], "haze is an independent setting");
    }

    private static int[] processed(int[] source, int width, int height, ScanProcessing.Settings settings) {
        int[] pixels = source.clone();
        ScanProcessing.apply(width, height, raster(pixels, width), settings);
        return pixels;
    }

    private static ScanProcessing.Raster raster(int[] pixels, int width) {
        return new ScanProcessing.Raster() {
            @Override public void read(int y, int[] row) { System.arraycopy(pixels, y * width, row, 0, width); }
            @Override public void write(int y, int[] row) { System.arraycopy(row, 0, pixels, y * width, width); }
        };
    }

    private static void pdfFixture(Path output) throws Exception {
        Files.createDirectories(output);
        File jpeg = output.resolve("fixture.jpg").toFile();
        BufferedImage bitmap = new BufferedImage(856, 540, BufferedImage.TYPE_INT_RGB);
        var canvas = bitmap.createGraphics();
        canvas.setColor(new Color(43, 93, 77));
        canvas.fillRect(0, 0, 856, 540);
        canvas.setColor(new Color(214, 234, 205));
        canvas.fillRect(47, 72, 760, 405);
        canvas.dispose();
        require(ImageIO.write(bitmap, "jpg", jpeg), "fixture JPEG encoder unavailable");
        PdfExport.Image image = new PdfExport.Image(jpeg, 856, 540);
        PdfExport.Image second = new PdfExport.Image(output.resolve("second.jpg").toFile(), 856, 540);
        DocumentType national = DocumentType.forLabel("البطاقة الوطنية");
        DocumentType document = DocumentType.forLabel("عقد أو مستند رسمي");
        List<PdfExport.Sheet> ordered = PdfExport.layoutDocuments(List.of(
                new PdfExport.DocumentImages(national, CardSize.STANDARD, List.of(image, second)),
                new PdfExport.DocumentImages(document, CardSize.STANDARD, List.of(second)),
                new PdfExport.DocumentImages(national, CardSize.STANDARD, List.of(image))), PdfExport.Layout.MIXED);
        require(ordered.size() == 3 && ordered.get(0).placements().get(0).image() == image
                && ordered.get(0).placements().get(1).image() == second
                && ordered.get(1).placements().get(0).cornerRadius() == 0
                && ordered.get(2).placements().get(0).cornerRadius() > 0,
                "mixed print must preserve the order across card runs and full pages");
        PdfExport.Image a4Portrait = new PdfExport.Image(jpeg, 420, 594);
        PdfExport.Image a4Landscape = new PdfExport.Image(jpeg, 594, 420);
        DocumentType family = DocumentType.forLabel("بطاقة فرد من العائلة");
        require(family.twoSides() && family.card() && !DocumentType.OPTIONS.contains(family)
                && java.util.Arrays.asList(DocumentType.labels(family.label())).contains(family.label()),
                "archived family cards must retain their format after removal from new capture");
        for (PdfExport.Layout layout : PdfExport.Layout.values()) {
            List<PdfExport.Sheet> official = PdfExport.layoutDocuments(List.of(
                    new PdfExport.DocumentImages(document, CardSize.STANDARD, List.of(a4Portrait, a4Landscape, image))),
                    layout);
            require(official.size() == 3, "each official image must get its own A4 page");
            PdfExport.Sheet tall = official.get(0), wideOfficial = official.get(1);
            PdfExport.Placement tallImage = tall.placements().get(0);
            require(near(tall.width(), 210) && near(tall.height(), 297) && near(tallImage.x(), 0)
                    && near(tallImage.y(), 0) && near(tallImage.width(), 210) && near(tallImage.height(), 297),
                    "portrait A4 official image must fill the sheet exactly");
            PdfExport.Placement wideImage = wideOfficial.placements().get(0);
            require(near(wideOfficial.width(), 297) && near(wideOfficial.height(), 210)
                    && near(wideImage.width(), 297) && near(wideImage.height(), 210)
                    && near(wideImage.x(), 0) && near(wideImage.y(), 0), "landscape A4 official image must fill the sheet");
            PdfExport.Placement fitted = official.get(2).placements().get(0);
            require(near(fitted.width(), 297) && near(fitted.width() / fitted.height(), 856.0 / 540)
                    && near(fitted.y(), (210 - fitted.height()) / 2), "different proportions must fit and stay centered");
        }
        PdfExport.Card paired = new PdfExport.Card(List.of(image, image), CardSize.STANDARD);
        PdfExport.Card single = new PdfExport.Card(List.of(image), CardSize.STANDARD);
        List<PdfExport.Sheet> cards = PdfExport.packCards(List.of(paired, paired, paired, paired, paired));
        require(cards.size() == 2, "five two-sided standard cards must span two sheets");
        List<PdfExport.Placement> first = cards.get(0).placements();
        require(first.size() == 8 && cards.get(1).placements().size() == 2, "no card pair may split between sheets");
        for (int i = 0; i < first.size(); i += 2) {
            PdfExport.Placement front = first.get(i), back = first.get(i + 1);
            require(front.x() > back.x() + back.width() && near(front.y(), back.y()), "card sides must be adjacent right to left");
            require(near(front.width(), 85.60) && near(front.height(), 53.98), "natural front dimensions");
            require(near(back.width(), 85.60) && near(back.height(), 53.98), "natural back dimensions");
        }
        List<PdfExport.Placement> singles = PdfExport.packCards(List.of(single, single)).get(0).placements();
        require(near(singles.get(0).y(), singles.get(1).y()), "two single-sided cards must share a row");
        PdfExport.Image portrait = new PdfExport.Image(jpeg, 540, 856);
        PdfExport.Sheet wide = PdfExport.packCards(List.of(new PdfExport.Card(List.of(portrait, image),
                new CardSize(132, 68)))).get(0);
        require(near(wide.width(), 297) && wide.placements().get(0).rotated(), "wide pair and portrait alignment");
        for (PdfExport.Placement tile : wide.placements()) {
            require(tile.x() >= 12 && tile.x() + tile.width() <= 285, "large card must respect print margins");
        }
        require(!CardSize.valid(135, 54), "width limit must fit a side-by-side pair");
        PdfExport.Sheet a4 = PdfExport.documentPage(image);
        try (FileOutputStream stream = new FileOutputStream(output.resolve("A4.pdf").toFile())) {
            PdfExport.writeSheets(List.of(a4, a4, a4), stream);
        }
        try (FileOutputStream stream = new FileOutputStream(output.resolve("CARD.pdf").toFile())) {
            PdfExport.writeSheets(cards, stream);
        }
        try (FileOutputStream stream = new FileOutputStream(output.resolve("MIXED.pdf").toFile())) {
            PdfExport.writeSheets(List.of(PdfExport.packCards(List.of(paired, paired)).get(0), a4), stream);
        }
        PdfExport.Mark ink = new PdfExport.Mark(0, .8, .8,
                List.of(List.of(new Point(.1, .2), new Point(.4, .8), new Point(.9, .3))), null);
        PdfExport.Mark photo = new PdfExport.Mark(0, .2, .8, List.of(), image);
        try (FileOutputStream stream = new FileOutputStream(output.resolve("ANNOTATED.pdf").toFile())) {
            PdfExport.writeSheets(List.of(a4), List.of(ink, photo), stream);
        }
        try (FileOutputStream stream = new FileOutputStream(output.resolve("PROTECTED.pdf").toFile())) {
            PdfExport.writeSheets(List.of(a4), List.of(ink, photo), stream, "fixture-secret-91".toCharArray());
        }
        String annotated = Files.readString(output.resolve("ANNOTATED.pdf"), java.nio.charset.StandardCharsets.ISO_8859_1);
        require(annotated.contains("0.08 0.13 0.18 RG") && annotated.contains("/Im1"), "signature and photo on the requested page");
        String encrypted = Files.readString(output.resolve("PROTECTED.pdf"), java.nio.charset.StandardCharsets.ISO_8859_1);
        require(encrypted.contains("/R 6") && !encrypted.contains("0.08 0.13 0.18 RG"), "PDF content streams encrypted");
        String data = Files.readString(output.resolve("CARD.pdf"), java.nio.charset.StandardCharsets.ISO_8859_1);
        require(data.contains("/PrintScaling /None") && data.contains("242.6457 0 0 153.0142"),
                "PDF stream must preserve exact physical sizes and request no print scaling");
        require(data.lines().filter(line -> line.equals("h W n")).count() == 10,
                "each card face must be clipped before drawing");
        require(data.lines().filter(line -> line.endsWith(" c")).count() == 40,
                "each card face must have four curved corners");
        require(!annotated.contains("h W n"), "full A4 documents and attached portrait photos must keep their corners");
    }

    private static boolean near(double actual, double expected) { return Math.abs(actual - expected) < .0001; }

    private static void require(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
}
