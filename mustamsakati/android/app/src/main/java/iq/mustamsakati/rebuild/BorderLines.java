package iq.mustamsakati.rebuild;

import iq.mustamsakati.rebuild.Geometry.Point;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

final class BorderLines {
    private static final int ANGLES = 90;
    private static final double[] COS = new double[ANGLES], SIN = new double[ANGLES];
    private static final double BIN = 1.8;
    private static final int MAX_LINES = 28;

    static {
        for (int a = 0; a < ANGLES; a++) {
            double angle = Math.PI * a / ANGLES;
            COS[a] = Math.cos(angle);
            SIN[a] = Math.sin(angle);
        }
    }

    private record Line(double x, double y, double offset) {
        double alignment(Line other) { return x * other.x + y * other.y; }
    }

    private record Parallel(Line first, Line second) {}

    private BorderLines() {}

    static void find(int[] plane, int width, int height, Consumer<Point[]> accept) {
        double cx = (width - 1) * .5, cy = (height - 1) * .5;
        List<Line> lines = vote(plane, width, height, cx, cy);
        List<Parallel> pairs = new ArrayList<>();
        double shortEdge = Math.min(width, height);
        for (int i = 0; i < lines.size(); i++) for (int j = i + 1; j < lines.size(); j++) {
            Line a = lines.get(i), b = lines.get(j);
            double alignment = a.alignment(b);
            if (Math.abs(alignment) < .84) continue;
            double distance = Math.abs(a.offset - Math.copySign(1, alignment) * b.offset);
            if (distance >= shortEdge * .15) pairs.add(new Parallel(a, b));
        }
        for (int i = 0; i < pairs.size(); i++) for (int j = i + 1; j < pairs.size(); j++) {
            Parallel a = pairs.get(i), b = pairs.get(j);
            if (Math.abs(a.first.alignment(b.first)) > .64 || Math.abs(a.second.alignment(b.second)) > .64) continue;
            Point[] corners = {intersection(a.first, b.first, cx, cy), intersection(a.second, b.first, cx, cy),
                    intersection(a.second, b.second, cx, cy), intersection(a.first, b.second, cx, cy)};
            if (inside(corners, width, height)) accept.accept(corners);
        }
    }

    private static List<Line> vote(int[] plane, int width, int height, double cx, double cy) {
        int half = (int) Math.ceil(Math.hypot(cx, cy) / BIN) + 2;
        int bins = 2 * half + 1;
        int[] votes = new int[ANGLES * bins];
        for (int y = 2; y < height - 2; y += 2) {
            if (Thread.currentThread().isInterrupted()) return List.of();
            for (int x = 2; x < width - 2; x += 2) {
                int i = y * width + x;
                int gx = plane[i - width + 2] + 2 * plane[i + 2] + plane[i + width + 2]
                        - plane[i - width - 2] - 2 * plane[i - 2] - plane[i + width - 2];
                int gy = plane[i + 2 * width - 1] + 2 * plane[i + 2 * width] + plane[i + 2 * width + 1]
                        - plane[i - 2 * width - 1] - 2 * plane[i - 2 * width] - plane[i - 2 * width + 1];
                int strength = Math.abs(gx) + Math.abs(gy);
                if (strength < 48) continue;
                int angle = (int) Math.round(Math.atan2(gy, gx) * ANGLES / Math.PI);
                int weight = 6 + Math.min(10, strength / 28);
                for (int delta = -3; delta <= 3; delta++) {
                    int a = (angle + delta + 2 * ANGLES) % ANGLES;
                    int bin = half + (int) Math.round((COS[a] * (x - cx) + SIN[a] * (y - cy)) / BIN);
                    votes[a * bins + bin] += weight;
                }
            }
        }

        List<Line> peaks = new ArrayList<>();
        int minimum = Math.max(60, (int) (Math.min(width, height) * .35));
        for (int k = 0; k < MAX_LINES; k++) {
            int peak = -1, best = minimum;
            for (int a = 0; a < ANGLES; a++) for (int bin = 1; bin < bins - 1; bin++) {
                int i = a * bins + bin;
                int score = votes[i - 1] + votes[i] * 2 + votes[i + 1];
                if (score > best) { best = score; peak = i; }
            }
            if (peak < 0) break;
            int a = peak / bins, rho = peak % bins - half;
            if (Math.abs(rho * BIN) < Math.hypot(cx, cy)) peaks.add(new Line(COS[a], SIN[a], rho * BIN));
            // Remove duplicate peaks for the same physical line, including those across the angle origin.
            for (int kAngle = -3; kAngle <= 3; kAngle++) {
                int raw = a + kAngle;
                int angle = (raw + ANGLES) % ANGLES;
                int center = half + (raw == angle ? rho : -rho);
                java.util.Arrays.fill(votes, angle * bins + Math.max(0, center - 3),
                        angle * bins + Math.min(bins, center + 4), 0);
            }
        }
        return peaks;
    }

    private static Point intersection(Line a, Line b, double cx, double cy) {
        double determinant = a.x * b.y - b.x * a.y;
        if (Math.abs(determinant) < .45) return null;
        return new Point(cx + (a.offset * b.y - b.offset * a.y) / determinant,
                cy + (a.x * b.offset - b.x * a.offset) / determinant);
    }

    private static boolean inside(Point[] corners, int width, int height) {
        for (Point point : corners) {
            if (point == null || point.x() < 1 || point.x() > width - 2 || point.y() < 1 || point.y() > height - 2) return false;
        }
        if (Geometry.cross(corners[0], corners[1], corners[2]) < 0) {
            Point exchange = corners[1];
            corners[1] = corners[3];
            corners[3] = exchange;
        }
        for (int i = 0; i < 4; i++) {
            if (Geometry.cross(corners[i], corners[(i + 1) % 4], corners[(i + 2) % 4]) <= 0) return false;
        }
        return true;
    }
}
