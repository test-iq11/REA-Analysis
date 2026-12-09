package iq.mustamsakati.rebuild;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.CornerPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

import iq.mustamsakati.rebuild.Geometry.Lens;
import iq.mustamsakati.rebuild.Geometry.Point;
import iq.mustamsakati.rebuild.Geometry.Quad;

final class CropView extends View {
    private static final int HANDLE_OUTLINE = 0xFF151515;
    private final int handleColor;
    private final RectF image = new RectF();
    private final RectF lensBox = new RectF();
    private final RectF transformedImage = new RectF();
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final CornerPathEffect roundedBorder;
    private Paint bitmapPaint = ImagePipeline.paint(ScanProcessing.ColorMode.ORIGINAL);
    private final Path path = new Path();
    private final Path clip = new Path();
    private Bitmap preview;
    private Bitmap balanced;
    private boolean showBalance;
    private Quad quad;
    private int handle = -1;
    private int edge = -1;
    private int weakEdge = -1;
    private Quad dragStart;
    private float downX;
    private float downY;
    private double normalX;
    private double normalY;
    private int pointer = -1;
    private float offsetX;
    private float offsetY;
    private boolean editable = true;

    CropView(Context context, Bitmap preview, Quad quad, int handleColor) {
        super(context);
        this.preview = preview;
        this.quad = quad;
        this.handleColor = handleColor;
        roundedBorder = new CornerPathEffect(dp(12));
        setFocusable(true);
        setContentDescription(UiLanguage.text(context, "معاينة القص، اسحب زاوية أو ضلعًا لضبط حدود المستمسك"));
    }

    Quad quad() { return quad; }

    void setWeakEdge(int index) { weakEdge = index; invalidate(); }

    void update(Bitmap bitmap, Quad updated) {
        preview = bitmap;
        quad = updated;
        layoutImage(getWidth(), getHeight());
        invalidate();
    }

    void setEditable(boolean allowed) {
        if (!allowed) stopDrag();
        editable = allowed;
    }

    void changeFilter(ScanProcessing.ColorMode filter) {
        showBalance = filter == ScanProcessing.ColorMode.BALANCED;
        bitmapPaint = ImagePipeline.paint(filter);
        invalidate();
    }

    void setBalancedPreview(Bitmap bitmap) { balanced = bitmap; invalidate(); }

    private Bitmap displayed() { return showBalance && balanced != null ? balanced : preview; }

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) { layoutImage(w, h); }

    private void layoutImage(int w, int h) {
        float padding = dp(19);
        float availableW = Math.max(1, w - 2 * padding);
        float availableH = Math.max(1, h - 2 * padding);
        float scale = Math.min(availableW / preview.getWidth(), availableH / preview.getHeight());
        float width = preview.getWidth() * scale;
        float height = preview.getHeight() * scale;
        image.set((w - width) / 2, (h - height) / 2, (w + width) / 2, (h + height) / 2);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.drawColor(Color.BLACK);
        canvas.drawBitmap(displayed(), null, image, bitmapPaint);
        path.reset();
        path.setFillType(Path.FillType.EVEN_ODD);
        path.addRect(image, Path.Direction.CW);
        outline(path);
        line.setColor(0xA4000000);
        line.setStyle(Paint.Style.FILL);
        canvas.drawPath(path, line);
        path.reset();
        outline(path);
        line.setColor(handleColor);
        line.setStrokeWidth(dp(1.5f));
        line.setStyle(Paint.Style.STROKE);
        line.setPathEffect(roundedBorder);
        canvas.drawPath(path, line);
        line.setPathEffect(null);
        if (weakEdge >= 0) {
            Point a = quad.point(weakEdge), b = quad.point((weakEdge + 1) % 4);
            line.setColor(0xFFFFC788);
            line.setStrokeWidth(dp(3));
            canvas.drawLine(x(a) + (x(b) - x(a)) * .08f, y(a) + (y(b) - y(a)) * .08f,
                    x(a) + (x(b) - x(a)) * .92f, y(a) + (y(b) - y(a)) * .92f, line);
        }
        line.setStyle(Paint.Style.FILL);
        for (int i = 0; i < 4; i++) drawEdgeHandle(canvas, i);
        for (int i = 0; i < 4; i++) {
            Point point = quad.point(i);
            float radius = dp(i == handle ? 11 : 8);
            float x = x(point), y = y(point);
            line.setColor(HANDLE_OUTLINE);
            canvas.drawCircle(x, y, radius + dp(2), line);
            line.setColor(handleColor);
            canvas.drawCircle(x, y, radius, line);
        }
        if (handle >= 0) drawLens(canvas, quad.point(handle));
        else if (edge >= 0) drawLens(canvas, quad.edgeCenter(edge));
    }

    private void drawEdgeHandle(Canvas canvas, int index) {
        Point a = quad.point(index), b = quad.point((index + 1) % 4), middle = quad.edgeCenter(index);
        float angle = (float) Math.toDegrees(Math.atan2(y(b) - y(a), x(b) - x(a)));
        float half = dp(edge == index ? 12 : 9);
        canvas.save();
        canvas.translate(x(middle), y(middle));
        canvas.rotate(angle);
        line.setColor(HANDLE_OUTLINE);
        canvas.drawRoundRect(-half - dp(2), -dp(5), half + dp(2), dp(5), dp(5), dp(5), line);
        line.setColor(index == weakEdge ? 0xFFFFC788 : handleColor);
        canvas.drawRoundRect(-half, -dp(3), half, dp(3), dp(3), dp(3), line);
        canvas.restore();
    }

    private void outline(Path target) {
        target.moveTo(x(quad.point(0)), y(quad.point(0)));
        for (int i = 1; i < 4; i++) target.lineTo(x(quad.point(i)), y(quad.point(i)));
        target.close();
    }

    private void drawLens(Canvas canvas, Point point) {
        float size = Math.min(dp(114), Math.min(getWidth(), getHeight()));
        if (size <= 0) return;
        Lens lens = Geometry.lens(x(point), y(point), getWidth(), getHeight(), size, dp(22));
        float left = (float) lens.left();
        float top = (float) lens.top();
        lensBox.set(left, top, left + size, top + size);
        float centerX = lensBox.centerX();
        float centerY = lensBox.centerY();
        float zoom = 3.1f;
        float bitmapLeft = centerX - ((float) lens.sampleX() - image.left) * zoom;
        float bitmapTop = centerY - ((float) lens.sampleY() - image.top) * zoom;
        transformedImage.set(bitmapLeft, bitmapTop, bitmapLeft + image.width() * zoom,
                bitmapTop + image.height() * zoom);

        int saved = canvas.save();
        clip.reset();
        clip.addRoundRect(lensBox, dp(16), dp(16), Path.Direction.CW);
        canvas.clipPath(clip);
        canvas.drawColor(Color.BLACK);
        canvas.drawBitmap(displayed(), null, transformedImage, bitmapPaint);
        line.setColor(HANDLE_OUTLINE);
        line.setStrokeWidth(dp(3));
        drawCrosshair(canvas, centerX, centerY);
        line.setColor(handleColor);
        line.setStrokeWidth(dp(1));
        drawCrosshair(canvas, centerX, centerY);
        canvas.restoreToCount(saved);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(dp(2));
        canvas.drawRoundRect(lensBox, dp(16), dp(16), line);
        line.setStyle(Paint.Style.FILL);
    }

    private void drawCrosshair(Canvas canvas, float x, float y) {
        float mark = dp(12);
        canvas.drawLine(x - mark, y, x + mark, y, line);
        canvas.drawLine(x, y - mark, x, y + mark, line);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (!editable) return false;
        return switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> startDrag(event);
            case MotionEvent.ACTION_MOVE -> drag(event);
            case MotionEvent.ACTION_POINTER_UP -> {
                if (event.getPointerId(event.getActionIndex()) == pointer) stopDrag();
                yield true;
            }
            case MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_UP -> {
                if (event.getActionMasked() == MotionEvent.ACTION_UP) drag(event);
                stopDrag();
                yield true;
            }
            default -> handle >= 0 || edge >= 0;
        };
    }

    private boolean startDrag(MotionEvent event) {
        float closest = dp(27);
        for (int i = 0; i < 4; i++) {
            Point p = quad.point(i);
            float distance = (float) Math.hypot(event.getX() - x(p), event.getY() - y(p));
            if (distance < closest) {
                closest = distance;
                handle = i;
            }
        }
        if (handle >= 0) {
            Point p = quad.point(handle);
            offsetX = x(p) - event.getX();
            offsetY = y(p) - event.getY();
        } else if (!startEdge(event.getX(), event.getY())) return false;
        pointer = event.getPointerId(0);
        invalidate();
        return true;
    }

    private boolean startEdge(float touchX, float touchY) {
        double closest = dp(23);
        for (int i = 0; i < 4; i++) {
            Point a = quad.point(i), b = quad.point((i + 1) % 4);
            float vx = x(b) - x(a), vy = y(b) - y(a);
            double length = Math.hypot(vx, vy);
            if (length < 1) continue;
            double t = Geometry.clamp(((touchX - x(a)) * vx + (touchY - y(a)) * vy) / (length * length), 0, 1);
            double distance = Math.hypot(touchX - x(a) - t * vx, touchY - y(a) - t * vy);
            if (distance >= closest) continue;
            closest = distance;
            edge = i;
            normalX = -vy / length;
            normalY = vx / length;
        }
        if (edge < 0) return false;
        dragStart = quad;
        downX = touchX;
        downY = touchY;
        return true;
    }

    private boolean drag(MotionEvent event) {
        int index = event.findPointerIndex(pointer);
        if (index < 0 || image.isEmpty()) return false;
        if (handle >= 0) {
            double u = (event.getX(index) + offsetX - image.left) / image.width();
            double v = (event.getY(index) + offsetY - image.top) / image.height();
            quad = quad.move(handle, new Point(u, v));
        } else if (edge >= 0) {
            double distance = (event.getX(index) - downX) * normalX + (event.getY(index) - downY) * normalY;
            quad = dragStart.moveEdge(edge, distance * normalX / image.width(), distance * normalY / image.height());
        } else return false;
        invalidate();
        return true;
    }

    private void stopDrag() {
        handle = -1;
        edge = -1;
        dragStart = null;
        pointer = -1;
        invalidate();
    }

    private float x(Point point) { return image.left + image.width() * (float) point.x(); }
    private float y(Point point) { return image.top + image.height() * (float) point.y(); }
    private float dp(float value) { return value * getResources().getDisplayMetrics().density; }
}
