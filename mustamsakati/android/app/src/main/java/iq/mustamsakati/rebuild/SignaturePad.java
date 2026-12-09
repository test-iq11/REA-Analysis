package iq.mustamsakati.rebuild;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.MotionEvent;
import android.view.View;
import java.util.ArrayList;
import java.util.List;
import iq.mustamsakati.rebuild.Geometry.Point;

final class SignaturePad extends View {
    private final List<List<Point>> strokes = new ArrayList<>();
    private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private List<Point> active;

    SignaturePad(Context context) {
        super(context);
        setContentDescription(UiLanguage.text(context, "مساحة رسم التوقيع"));
        ink.setColor(0xFF15212D);
        ink.setStyle(Paint.Style.STROKE);
        ink.setStrokeCap(Paint.Cap.ROUND);
        ink.setStrokeJoin(Paint.Join.ROUND);
        ink.setStrokeWidth(2.2f * getResources().getDisplayMetrics().density);
    }

    void setSignature(List<List<Point>> value) {
        strokes.clear();
        for (List<Point> stroke : value) strokes.add(new ArrayList<>(stroke));
        active = null;
        invalidate();
    }

    List<List<Point>> signature() {
        double l = 1, r = 0, t = 1, b = 0;
        for (List<Point> stroke : strokes) for (Point point : stroke) {
            l = Math.min(l, point.x()); r = Math.max(r, point.x());
            t = Math.min(t, point.y()); b = Math.max(b, point.y());
        }
        if (r - l < .005 || b - t < .005) return List.of();
        // Maintain the drawing's proportions inside the standardized signature box.
        double width = (r - l) * getWidth(), height = (b - t) * getHeight();
        double scale = Math.min(.9 * 48 / width, .85 * 22 / height);
        double left = (1 - width * scale / 48) / 2, top = (1 - height * scale / 22) / 2;
        List<List<Point>> output = new ArrayList<>();
        for (List<Point> stroke : strokes) {
            List<Point> adjusted = new ArrayList<>();
            for (Point p : stroke) adjusted.add(new Point(left + (p.x() - l) * getWidth() * scale / 48,
                    top + (p.y() - t) * getHeight() * scale / 22));
            output.add(adjusted);
        }
        return output;
    }

    @Override protected void onDraw(Canvas canvas) {
        canvas.drawColor(0xFFFAFBFD);
        for (List<Point> stroke : strokes) {
            if (stroke.isEmpty()) continue;
            Point first = stroke.get(0);
            if (stroke.size() == 1) {
                canvas.drawPoint((float) (first.x() * getWidth()), (float) (first.y() * getHeight()), ink);
                continue;
            }
            path.reset();
            path.moveTo((float) (first.x() * getWidth()), (float) (first.y() * getHeight()));
            for (Point point : stroke) path.lineTo((float) (point.x() * getWidth()), (float) (point.y() * getHeight()));
            canvas.drawPath(path, ink);
        }
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (getWidth() < 1 || getHeight() < 1) return false;
        if (action == MotionEvent.ACTION_DOWN) {
            if (strokes.size() >= 120) return true;
            active = new ArrayList<>();
            strokes.add(active);
            getParent().requestDisallowInterceptTouchEvent(true);
        }
        if (active != null && active.size() < 450 && (action == MotionEvent.ACTION_DOWN
                || action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_UP)) {
            Point point = new Point(event.getX() / getWidth(), event.getY() / getHeight()).clamp();
            if (active.isEmpty() || point.distance(active.get(active.size() - 1)) > .002) active.add(point);
            invalidate();
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            active = null;
            getParent().requestDisallowInterceptTouchEvent(false);
            if (action == MotionEvent.ACTION_UP) performClick();
        }
        return true;
    }

    @Override public boolean performClick() { return super.performClick(); }
}
