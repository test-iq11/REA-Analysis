package iq.mustamsakati.rebuild;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

final class UiMark extends View {
    static final int ARCHIVE = 10, MENU = 11, BACK = 12, CAMERA = 13, GALLERY = 14, STACK = 15, PDF = 16,
            ADD = 17, PRINT = 18, VIEW = 19, DELETE = 20, MORE = 21, LOCK = 22, CLOSE = 23, SEARCH = 24,
            FOLDER = 25, SHIELD = 26, LANGUAGE = 27, AUTO = 28, SHARE = 29, SUN = 30, MOON = 31,
            CHECK = 32, CHECK_CIRCLE = 33, UPLOAD = 34, RESTORE = 35, NONE = 36,
            EDIT = 37, RULER = 38, UP = 39, DOWN = 40, TYPE = 41, REORDER = 42,
            SCAN = 43, TUNE = 44, FLASH = 45, FLASH_OFF = 46;
    private final int mark;
    private final int color;
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();

    UiMark(Context context, int mark, int color) {
        super(context);
        this.mark = mark;
        this.color = color;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float scale = Math.min(getWidth(), getHeight()) / 36f;
        canvas.save();
        canvas.translate((getWidth() - 36 * scale) / 2, (getHeight() - 36 * scale) / 2);
        canvas.scale(scale, scale);
        line.setStrokeWidth(2.1f);
        line.setStrokeJoin(Paint.Join.ROUND);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setColor(color);
        line.setStyle(Paint.Style.STROKE);
        switch (mark) {
            case MENU -> {
                canvas.drawLine(8, 11, 28, 11, line);
                canvas.drawLine(8, 18, 28, 18, line);
                canvas.drawLine(8, 25, 23, 25, line);
            }
            case BACK -> {
                if (getLayoutDirection() == View.LAYOUT_DIRECTION_LTR) { canvas.translate(36, 0); canvas.scale(-1, 1); }
                canvas.drawLine(8, 18, 28, 18, line);
                polyline(canvas, 21, 11, 29, 18, 21, 25);
            }
            case ARCHIVE -> {
                canvas.drawRoundRect(7, 9, 29, 15, 2, 2, line);
                canvas.drawRoundRect(9, 15, 27, 28, 2, 2, line);
                canvas.drawLine(15, 20, 21, 20, line);
            }
            case ADD -> {
                canvas.drawLine(8, 18, 28, 18, line);
                canvas.drawLine(18, 8, 18, 28, line);
            }
            case EDIT -> {
                polyline(canvas, 7, 29, 9, 22, 24, 7, 29, 12, 14, 27, 7, 29);
                canvas.drawLine(21, 10, 26, 15, line);
            }
            case RULER -> {
                canvas.drawRoundRect(5, 11, 31, 25, 2, 2, line);
                for (int x = 10; x <= 26; x += 4) canvas.drawLine(x, 12, x, x % 8 == 2 ? 19 : 16, line);
            }
            case UP -> polyline(canvas, 9, 22, 18, 13, 27, 22);
            case DOWN -> polyline(canvas, 9, 14, 18, 23, 27, 14);
            case TYPE -> {
                polyline(canvas, 5, 24, 12, 8, 19, 24);
                canvas.drawLine(8, 19, 16, 19, line);
                canvas.drawRoundRect(21, 16, 29, 24, 4, 4, line);
                canvas.drawLine(29, 16, 29, 24, line);
            }
            case REORDER -> {
                polyline(canvas, 8, 12, 13, 7, 18, 12);
                canvas.drawLine(13, 7, 13, 28, line);
                polyline(canvas, 18, 24, 23, 29, 28, 24);
                canvas.drawLine(23, 8, 23, 29, line);
            }
            case SCAN -> {
                polyline(canvas, 6, 12, 6, 6, 12, 6);
                polyline(canvas, 24, 6, 30, 6, 30, 12);
                polyline(canvas, 30, 24, 30, 30, 24, 30);
                polyline(canvas, 12, 30, 6, 30, 6, 24);
                canvas.drawLine(10, 18, 26, 18, line);
            }
            case TUNE -> {
                canvas.drawLine(6, 10, 30, 10, line);
                canvas.drawLine(6, 18, 30, 18, line);
                canvas.drawLine(6, 26, 30, 26, line);
                canvas.drawLine(14, 6, 14, 14, line);
                canvas.drawLine(23, 14, 23, 22, line);
                canvas.drawLine(17, 22, 17, 30, line);
            }
            case FLASH, FLASH_OFF -> {
                polyline(canvas, 20, 5, 8, 20, 17, 20, 15, 31, 28, 16, 19, 16, 20, 5);
                if (mark == FLASH_OFF) canvas.drawLine(6, 6, 30, 30, line);
            }
            case PRINT -> {
                path.reset();
                path.moveTo(11, 25);
                path.lineTo(8, 25);
                path.quadTo(5, 25, 5, 22);
                path.lineTo(5, 14);
                path.quadTo(5, 11, 8, 11);
                path.lineTo(28, 11);
                path.quadTo(31, 11, 31, 14);
                path.lineTo(31, 22);
                path.quadTo(31, 25, 28, 25);
                path.lineTo(25, 25);
                canvas.drawPath(path, line);
                polyline(canvas, 11, 11, 11, 5, 25, 5, 25, 11);
                canvas.drawRect(11, 21, 25, 31, line);
                canvas.drawLine(24, 16, 26, 16, line);
            }
            case VIEW -> {
                path.reset();
                path.moveTo(4, 18);
                path.cubicTo(12, 6, 24, 6, 32, 18);
                path.cubicTo(24, 30, 12, 30, 4, 18);
                canvas.drawPath(path, line);
                canvas.drawCircle(18, 18, 4, line);
            }
            case DELETE -> {
                canvas.drawRoundRect(10, 12, 26, 30, 2, 2, line);
                canvas.drawLine(8, 10, 28, 10, line);
                canvas.drawLine(14, 6, 22, 6, line);
                canvas.drawLine(15, 17, 15, 25, line);
                canvas.drawLine(21, 17, 21, 25, line);
            }
            case MORE -> {
                line.setStyle(Paint.Style.FILL);
                for (int x = 10; x <= 26; x += 8) canvas.drawCircle(x, 18, 1.8f, line);
            }
            case LOCK -> {
                canvas.drawRoundRect(8, 16, 28, 29, 2, 2, line);
                canvas.drawArc(12, 7, 24, 20, 180, 180, false, line);
                canvas.drawLine(18, 21, 18, 25, line);
            }
            case CLOSE -> {
                canvas.drawLine(10, 10, 26, 26, line);
                canvas.drawLine(26, 10, 10, 26, line);
            }
            case SEARCH -> {
                canvas.drawCircle(15, 15, 7, line);
                canvas.drawLine(20, 20, 28, 28, line);
            }
            case NONE -> {}
            case CHECK, CHECK_CIRCLE -> {
                if (mark == CHECK_CIRCLE) {
                    line.setStyle(Paint.Style.FILL);
                    canvas.drawCircle(18, 18, 13, line);
                    line.setStyle(Paint.Style.STROKE);
                    line.setColor(0xFF17251E);
                }
                polyline(canvas, 11, 18, 16, 23, 25, 13);
            }
            case FOLDER -> {
                polyline(canvas, 10, 11, 17, 11, 20, 14, 29, 14, 29, 26, 10, 26, 10, 11);
                polyline(canvas, 6, 15, 6, 29, 26, 29);
            }
            case SHIELD -> {
                path.reset();
                path.moveTo(18, 6); path.lineTo(27, 10); path.lineTo(26, 21);
                path.quadTo(25, 26, 18, 29); path.quadTo(11, 26, 10, 21);
                path.lineTo(9, 10); path.close(); canvas.drawPath(path, line);
            }
            case LANGUAGE -> {
                canvas.drawCircle(18, 18, 11, line);
                canvas.drawOval(13, 7, 23, 29, line);
                canvas.drawLine(7, 18, 29, 18, line);
            }
            case AUTO -> {
                canvas.drawRoundRect(7, 7, 29, 29, 7, 7, line);
                polyline(canvas, 13, 23, 18, 12, 23, 23);
                canvas.drawLine(15, 19, 21, 19, line);
            }
            case SHARE -> {
                canvas.drawLine(12, 17, 23, 10, line); canvas.drawLine(12, 19, 23, 26, line);
                canvas.drawCircle(9, 18, 3, line); canvas.drawCircle(26, 8, 3, line); canvas.drawCircle(26, 28, 3, line);
            }
            case SUN -> {
                canvas.drawCircle(18, 18, 5, line);
                for (int i = 0; i < 8; i++) {
                    canvas.drawLine(18, 5, 18, 9, line);
                    canvas.rotate(45, 18, 18);
                }
            }
            case MOON -> {
                path.reset(); path.moveTo(16, 7); path.cubicTo(5, 9, 4, 26, 16, 29);
                path.cubicTo(23, 31, 29, 27, 30, 20); path.cubicTo(20, 24, 13, 16, 16, 7);
                line.setStyle(Paint.Style.FILL); canvas.drawPath(path, line);
            }
            case UPLOAD -> {
                polyline(canvas, 9, 7, 22, 7, 28, 13, 28, 30, 9, 30, 9, 7);
                canvas.drawLine(18, 26, 18, 15, line);
                polyline(canvas, 14, 19, 18, 15, 22, 19);
            }
            case RESTORE -> {
                canvas.drawArc(8, 8, 28, 28, 205, 305, false, line);
                polyline(canvas, 6, 9, 7, 17, 14, 15);
                canvas.drawLine(18, 13, 18, 18, line); canvas.drawLine(18, 18, 22, 20, line);
            }
            case CAMERA -> {
                canvas.drawRoundRect(5, 11, 31, 27, 3, 3, line);
                polyline(canvas, 12, 10, 14, 7, 22, 7, 24, 10);
                canvas.drawCircle(18, 19, 4, line);
            }
            case GALLERY -> {
                canvas.drawRoundRect(8, 7, 29, 26, 3, 3, line);
                polyline(canvas, 10, 23, 16, 17, 20, 21, 23, 18, 28, 23);
                canvas.drawCircle(23, 12, 1.5f, line);
                polyline(canvas, 5, 12, 5, 30, 25, 30);
            }
            case STACK -> {
                canvas.save();
                canvas.rotate(-10, 17, 14);
                canvas.drawRoundRect(6, 7, 28, 23, 3, 3, line);
                canvas.restore();
                line.setStyle(Paint.Style.FILL);
                line.setColor(0xFF1C2330);
                canvas.drawRoundRect(8, 13, 31, 29, 3, 3, line);
                line.setStyle(Paint.Style.STROKE);
                line.setColor(color);
                canvas.drawRoundRect(8, 13, 31, 29, 3, 3, line);
                canvas.drawLine(14, 19, 25, 19, line);
                canvas.drawLine(14, 24, 22, 24, line);
            }
            case PDF, 8 -> {
                polyline(canvas, 9, 6, 22, 6, 28, 12, 28, 30, 9, 30, 9, 6);
                polyline(canvas, 22, 6, 22, 13, 28, 13);
                for (int i = 17; i <= 25; i += 4) canvas.drawLine(14, i, 24, i, line);
            }
            case 2 -> {
                canvas.drawRoundRect(9, 5, 27, 31, 3, 3, line);
                canvas.drawCircle(18, 16, 4, line);
                canvas.drawLine(14, 24, 22, 24, line);
            }
            case 3 -> {
                canvas.drawRoundRect(6, 7, 30, 29, 3, 3, line);
                for (int x = 14; x <= 22; x += 8) canvas.drawLine(x, 8, x, 28, line);
                for (int y = 15; y <= 22; y += 7) canvas.drawLine(7, y, 29, y, line);
            }
            default -> {
                canvas.drawRoundRect(5, 9, 31, 27, 3, 3, line);
                if (mark == 5) {
                    canvas.drawLine(6, 15, 30, 15, line);
                    canvas.drawLine(10, 22, 16, 22, line);
                } else {
                    canvas.drawCircle(12, 16, 2.6f, line);
                    canvas.drawArc(8, 18, 16, 24, 185, 170, false, line);
                    canvas.drawLine(20, 16, 27, 16, line);
                    canvas.drawLine(20, 21, 25, 21, line);
                }
            }
        }
        canvas.restore();
    }

    private void polyline(Canvas canvas, float... xy) {
        path.reset();
        path.moveTo(xy[0], xy[1]);
        for (int i = 2; i < xy.length; i += 2) path.lineTo(xy[i], xy[i + 1]);
        canvas.drawPath(path, line);
    }
}
