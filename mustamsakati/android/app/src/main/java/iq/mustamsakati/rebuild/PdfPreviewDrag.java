package iq.mustamsakati.rebuild;

import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.ImageView;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;

final class PdfPreviewDrag implements View.OnTouchListener {
    private final ImageView image;
    private final BiConsumer<String, String> moved;
    private final Map<String, RectF> cards = new LinkedHashMap<>();
    private final GradientDrawable outline = new GradientDrawable();
    private final int slop;
    private String origin;
    private float downX, downY;
    private boolean dragging;

    static boolean attach(ImageView image, PdfExport.Sheet sheet, List<ArchiveStore.Document> documents,
                          int accent, BiConsumer<String, String> moved) {
        PdfPreviewDrag drag = new PdfPreviewDrag(image, sheet, documents, accent, moved);
        if (drag.cards.size() < 2) return false;
        image.setOnTouchListener(drag);
        return true;
    }

    private PdfPreviewDrag(ImageView image, PdfExport.Sheet sheet, List<ArchiveStore.Document> documents,
                           int accent, BiConsumer<String, String> moved) {
        this.image = image;
        this.moved = moved;
        slop = ViewConfiguration.get(image.getContext()).getScaledTouchSlop();
        outline.setColor((accent & 0x00ffffff) | 0x2d000000);
        outline.setStroke(Math.max(2, slop / 3), accent);
        outline.setCornerRadius(slop);
        Map<File, String> owners = new java.util.HashMap<>();
        for (ArchiveStore.Document document : documents) {
            for (File file : document.pages()) owners.put(file, document.id());
        }
        for (PdfExport.Placement placement : sheet.placements()) {
            String document = owners.get(placement.image().file());
            if (document == null) continue;
            RectF bounds = new RectF((float) (placement.x() / sheet.width()),
                    (float) (1 - (placement.y() + placement.height()) / sheet.height()),
                    (float) ((placement.x() + placement.width()) / sheet.width()),
                    (float) (1 - placement.y() / sheet.height()));
            cards.merge(document, bounds, (previous, added) -> { previous.union(added); return previous; });
        }
    }

    @Override public boolean onTouch(View view, MotionEvent event) {
        float x = event.getX(), y = event.getY();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                origin = hit(x, y);
                downX = x;
                downY = y;
                return origin != null;
            }
            case MotionEvent.ACTION_MOVE -> {
                if (origin == null) return false;
                if (!dragging && Math.hypot(x - downX, y - downY) >= slop) {
                    dragging = true;
                    image.getOverlay().add(outline);
                }
                if (dragging) {
                    RectF bounds = displayBounds(cards.get(origin));
                    bounds.offset(x - downX, y - downY);
                    outline.setBounds((int) bounds.left, (int) bounds.top, (int) bounds.right, (int) bounds.bottom);
                }
                return true;
            }
            case MotionEvent.ACTION_UP -> {
                String from = origin;
                String to = dragging ? hit(x, y) : null;
                reset();
                if (from != null && to != null && !from.equals(to)) moved.accept(from, to);
                return from != null;
            }
            case MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                reset();
                return true;
            }
            default -> { return origin != null; }
        }
    }

    private void reset() {
        image.getOverlay().remove(outline);
        origin = null;
        dragging = false;
    }

    private String hit(float x, float y) {
        for (Map.Entry<String, RectF> entry : cards.entrySet()) {
            if (displayBounds(entry.getValue()).contains(x, y)) return entry.getKey();
        }
        return null;
    }

    private RectF displayBounds(RectF normalized) {
        float width = image.getDrawable().getIntrinsicWidth();
        float height = image.getDrawable().getIntrinsicHeight();
        RectF bounds = new RectF(normalized.left * width, normalized.top * height,
                normalized.right * width, normalized.bottom * height);
        image.getImageMatrix().mapRect(bounds);
        return bounds;
    }
}
