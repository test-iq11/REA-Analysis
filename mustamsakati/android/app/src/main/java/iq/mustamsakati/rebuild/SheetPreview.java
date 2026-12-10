package iq.mustamsakati.rebuild;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;

import java.io.IOException;
import java.util.List;

final class SheetPreview {
    private static final int LONG_EDGE_PIXELS = 1350;

    private SheetPreview() {}

    static Bitmap render(PdfExport.Sheet sheet, int page, List<PdfExport.Mark> marks) throws IOException {
        double pixelsPerMm = LONG_EDGE_PIXELS / Math.max(sheet.width(), sheet.height());
        int width = (int) Math.round(sheet.width() * pixelsPerMm);
        int height = (int) Math.round(sheet.height() * pixelsPerMm);
        Bitmap result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        try {
            Canvas canvas = new Canvas(result);
            canvas.drawColor(Color.WHITE);
            canvas.scale(width / (float) sheet.width(), height / (float) sheet.height());
            Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            for (PdfExport.Placement placement : sheet.placements()) {
                drawImage(canvas, sheet.height(), placement, pixelsPerMm, bitmapPaint);
            }
            for (PdfExport.Mark mark : marks) {
                if (mark.page() == page && mark.photo() != null) {
                    drawImage(canvas, sheet.height(), PdfExport.photoPlacement(sheet, mark), pixelsPerMm, bitmapPaint);
                }
            }
            for (PdfExport.Mark mark : marks) {
                if (mark.page() == page && mark.photo() == null) drawInk(canvas, sheet, mark);
            }
            return result;
        } catch (IOException | RuntimeException | OutOfMemoryError failure) {
            result.recycle();
            throw failure;
        }
    }

    private static void drawImage(Canvas canvas, double pageHeight, PdfExport.Placement placement,
                                  double pixelsPerMm, Paint paint) throws IOException {
        PdfExport.Image image = placement.image();
        double pixelWidth = (placement.rotated() ? placement.height() : placement.width()) * pixelsPerMm;
        double pixelHeight = (placement.rotated() ? placement.width() : placement.height()) * pixelsPerMm;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = 1;
        while (image.width() / (2.0 * options.inSampleSize) >= Math.max(1, pixelWidth)
                && image.height() / (2.0 * options.inSampleSize) >= Math.max(1, pixelHeight)) {
            options.inSampleSize *= 2;
        }
        Bitmap bitmap = BitmapFactory.decodeFile(image.file().getAbsolutePath(), options);
        if (bitmap == null) throw new IOException("Cannot decode preview image");
        float left = (float) placement.x(), width = (float) placement.width(), height = (float) placement.height();
        float top = (float) (pageHeight - placement.y() - placement.height());
        RectF bounds = new RectF(left, top, left + width, top + height);
        int state = canvas.save();
        try {
            if (placement.cornerRadius() > 0) {
                Path clip = new Path();
                float radius = (float) Math.min(placement.cornerRadius(), Math.min(width, height) / 2);
                clip.addRoundRect(bounds, radius, radius, Path.Direction.CW);
                canvas.clipPath(clip);
            }
            if (placement.rotated()) {
                canvas.translate(bounds.centerX(), bounds.centerY());
                canvas.rotate(90);
                bounds.set(-height / 2, -width / 2, height / 2, width / 2);
            }
            canvas.drawBitmap(bitmap, null, bounds, paint);
        } finally {
            canvas.restoreToCount(state);
            bitmap.recycle();
        }
    }

    private static void drawInk(Canvas canvas, PdfExport.Sheet sheet, PdfExport.Mark mark) {
        PdfExport.MarkArea area = PdfExport.inkArea(sheet, mark);
        Path path = new Path();
        double top = sheet.height() - area.y() - area.height();
        for (List<Geometry.Point> stroke : mark.ink()) {
            for (int i = 0; i < stroke.size(); i++) {
                Geometry.Point point = stroke.get(i);
                float x = (float) (area.x() + area.width() * point.x());
                float y = (float) (top + area.height() * point.y());
                if (i == 0) path.moveTo(x, y);
                else path.lineTo(x, y);
            }
        }
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(0xFF14212E);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth((float) PdfExport.INK_WIDTH_MM);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        canvas.drawPath(path, paint);
    }
}
