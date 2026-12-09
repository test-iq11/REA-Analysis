package iq.mustamsakati.rebuild;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.ColorSpace;
import android.graphics.ImageDecoder;
import android.graphics.Matrix;
import android.graphics.Paint;

import java.io.File;
import java.io.IOException;

import iq.mustamsakati.rebuild.Geometry.Point;
import iq.mustamsakati.rebuild.Geometry.Quad;
import iq.mustamsakati.rebuild.ScanProcessing.ColorMode;
import iq.mustamsakati.rebuild.ScanProcessing.Settings;

final class ImagePipeline {
    static final int PREVIEW_EDGE = 1440;
    private static final int ANALYSIS_EDGE = 440;
    private static final int OUTPUT_EDGE = 3200;
    private static final long MAX_SOURCE_PIXELS = 180_000_000L;

    private ImagePipeline() {}

    static Bitmap decode(File source, int maxEdge) throws IOException {
        return decode(source, maxEdge, Long.MAX_VALUE);
    }

    private static Bitmap decode(File source, int maxEdge, long maxPixels) throws IOException {
        return ImageDecoder.decodeBitmap(ImageDecoder.createSource(source), (decoder, info, unused) -> {
            int width = info.getSize().getWidth();
            int height = info.getSize().getHeight();
            if (width < 1 || height < 1 || (long) width * height > MAX_SOURCE_PIXELS) {
                throw new IllegalArgumentException("Unsupported source dimensions");
            }
            double scale = Math.min(Math.sqrt(maxPixels / (double) ((long) width * height)),
                    Math.min(1.0, (double) maxEdge / Math.max(width, height)));
            decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB));
            decoder.setTargetSize(Math.max(1, (int) Math.round(width * scale)),
                    Math.max(1, (int) Math.round(height * scale)));
        });
    }

    static Bitmap rotate(Bitmap bitmap, int quarterTurns) {
        if (quarterTurns % 4 == 0) return bitmap;
        Matrix rotation = new Matrix();
        rotation.setRotate(90f * (quarterTurns % 4));
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), rotation, true);
    }

    static DocumentDetector.Result detect(Bitmap preview, double aspect, boolean guided) {
        double scale = Math.min(1.0, (double) ANALYSIS_EDGE / Math.max(preview.getWidth(), preview.getHeight()));
        int width = Math.max(1, (int) Math.round(scale * preview.getWidth()));
        int height = Math.max(1, (int) Math.round(scale * preview.getHeight()));
        Bitmap small = Bitmap.createScaledBitmap(preview, width, height, true);
        int[] pixels = new int[width * height];
        small.getPixels(pixels, 0, width, 0, 0, width, height);
        if (small != preview) small.recycle();
        return DocumentDetector.detect(pixels, width, height, aspect, guided);
    }

    record CaptureReview(CaptureLook.Balance balance, boolean softDetails) {
        boolean blueCast() { return balance.needed() && balance.corroborated(); }
    }

    static CaptureReview reviewCapture(Bitmap preview, Quad quad) throws IOException {
        Bitmap crop = rectify(preview, 0, quad, ColorMode.ORIGINAL, 540);
        try {
            int width = crop.getWidth(), height = crop.getHeight();
            int[] pixels = new int[width * height];
            crop.getPixels(pixels, 0, width, 0, 0, width, height);
            CaptureLook.Balance balance = CaptureLook.balance(width, height, rows(crop));
            return new CaptureReview(balance, CaptureLook.softDetails(pixels, width, height));
        } finally { crop.recycle(); }
    }

    static Bitmap balancedPreview(Bitmap original, CaptureLook.Balance cast) {
        if (!cast.needed()) return null;
        Bitmap display = original.copy(Bitmap.Config.ARGB_8888, true);
        if (display == null) return null;
        CaptureLook.neutralize(display.getWidth(), display.getHeight(), rows(display), cast);
        return display;
    }

    static Bitmap render(File file, PageEdit.Recipe recipe) throws IOException {
        Bitmap source = decode(file, 4400, 12_500_000);
        try {
            Bitmap result = rectify(source, recipe.turns(), recipe.crop(), recipe.color(), OUTPUT_EDGE);
            return process(result, recipe.color(), recipe.settings());
        } finally {
            source.recycle();
        }
    }

    static Bitmap previewCrop(Bitmap rotated, Quad quad) throws IOException {
        return rectify(rotated, 0, quad, ColorMode.ORIGINAL, 850);
    }

    static Bitmap previewProcessing(Bitmap plain, ColorMode color, Settings settings) {
        Bitmap result = Bitmap.createBitmap(plain.getWidth(), plain.getHeight(), Bitmap.Config.ARGB_8888);
        new Canvas(result).drawBitmap(plain, 0f, 0f, paint(color));
        return process(result, color, settings);
    }

    private static ScanProcessing.Raster rows(Bitmap bitmap) {
        int width = bitmap.getWidth();
        return new ScanProcessing.Raster() {
            @Override public void read(int row, int[] pixels) { bitmap.getPixels(pixels, 0, width, 0, row, width, 1); }
            @Override public void write(int row, int[] pixels) { bitmap.setPixels(pixels, 0, width, 0, row, width, 1); }
        };
    }

    private static Bitmap process(Bitmap bitmap, ColorMode color, Settings settings) {
        try {
            ScanProcessing.Raster raster = rows(bitmap);
            if (color == ColorMode.BALANCED) CaptureLook.neutralize(bitmap.getWidth(), bitmap.getHeight(), raster);
            ScanProcessing.apply(bitmap.getWidth(), bitmap.getHeight(), raster, settings);
            return bitmap;
        } catch (RuntimeException | OutOfMemoryError failure) {
            bitmap.recycle();
            throw failure;
        }
    }

    private static Bitmap rectify(Bitmap source, int quarterTurns, Quad quad, ColorMode color, int maxEdge) throws IOException {
        int w = source.getWidth();
        int h = source.getHeight();
        Point[] points = quad.points();
        float[] from = new float[8];
        for (int i = 0; i < points.length; i++) {
            Point p = points[i];
            for (int rotation = 0; rotation < (4 - quarterTurns % 4) % 4; rotation++) {
                p = p.clockwise();
            }
            from[i * 2] = (float) (p.x() * w);
            from[i * 2 + 1] = (float) (p.y() * h);
        }
        int outputWidth = (int) Math.ceil(Math.max(distance(from, 0, 1), distance(from, 2, 3)));
        int outputHeight = (int) Math.ceil(Math.max(distance(from, 0, 3), distance(from, 1, 2)));
        double scale = Math.min(1.0, (double) maxEdge / Math.max(outputWidth, outputHeight));
        outputWidth = Math.max(1, (int) Math.round(outputWidth * scale));
        outputHeight = Math.max(1, (int) Math.round(outputHeight * scale));
        Matrix matrix = new Matrix();
        float[] to = {0, 0, outputWidth, 0, outputWidth, outputHeight, 0, outputHeight};
        if (!matrix.setPolyToPoly(from, 0, to, 0, 4)) throw new IOException("Invalid crop geometry");
        Bitmap result = Bitmap.createBitmap(outputWidth, outputHeight, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(result);
        canvas.drawColor(Color.WHITE);
        canvas.drawBitmap(source, matrix, paint(color));
        return result;
    }

    static Paint paint(ColorMode filter) {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        if (filter == ColorMode.GREY) {
            ColorMatrix grey = new ColorMatrix();
            grey.setSaturation(0);
            paint.setColorFilter(new ColorMatrixColorFilter(grey));
        } else if (filter == ColorMode.ENHANCED) {
            paint.setColorFilter(new ColorMatrixColorFilter(new float[]{
                    1.17f, 0, 0, 0, -15, 0, 1.17f, 0, 0, -15,
                    0, 0, 1.17f, 0, -15, 0, 0, 0, 1, 0}));
        }
        return paint;
    }

    private static double distance(float[] coords, int a, int b) {
        return Math.hypot(coords[a * 2] - coords[b * 2], coords[a * 2 + 1] - coords[b * 2 + 1]);
    }
}
