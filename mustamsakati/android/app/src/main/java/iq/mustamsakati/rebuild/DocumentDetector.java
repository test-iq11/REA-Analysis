package iq.mustamsakati.rebuild;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import iq.mustamsakati.rebuild.Geometry.Point;
import iq.mustamsakati.rebuild.Geometry.Quad;

final class DocumentDetector {
    static final double MIN_CONFIDENCE = .51;
    private static final int MIN_EDGE_STRENGTH = 16;
    private static final double STRONG_CONTOUR = .83;

    record Result(Quad quad, double confidence, int weakEdge) {
        Result(Quad quad, double confidence) { this(quad, confidence, -1); }
        boolean detected() { return confidence >= MIN_CONFIDENCE; }
    }

    private record Candidate(Point[] corners, double score, double rank, int weakEdge, double weakestSupport) {}

    private final int width;
    private final int height;
    private final int[] rgb;
    private final int[] grey;
    private final int[] queue;
    private final boolean[] active;
    private final double aspect;
    private final boolean guided;
    private Candidate best;

    private DocumentDetector(int[] argb, int width, int height, double aspect, boolean guided) {
        this.width = width;
        this.height = height;
        this.aspect = aspect > 0 && Double.isFinite(aspect) ? Math.max(aspect, 1 / aspect) : 0;
        this.guided = guided;
        rgb = argb;
        grey = new int[argb.length];
        queue = new int[argb.length];
        active = new boolean[argb.length];
        for (int i = 0; i < argb.length; i++) {
            int pixel = argb[i];
            grey[i] = (54 * ((pixel >>> 16) & 255) + 183 * ((pixel >>> 8) & 255)
                    + 19 * (pixel & 255)) >>> 8;
        }
    }

    static Result detect(int[] argb, int width, int height) {
        return detect(argb, width, height, 0, false);
    }

    static Result detect(int[] argb, int width, int height, double aspect, boolean guided) {
        if (width < 20 || height < 20 || argb.length != (long) width * height) {
            return new Result(Quad.inset(), 0);
        }
        return new DocumentDetector(argb, width, height, aspect, guided).detect();
    }

    private Result detect() {
        boolean visibleLuma = scanLevels(grey);
        if (visibleLuma && needsMoreEvidence()) scanEdges(grey);
        int[] color = null;
        if (needsMoreEvidence() && !Thread.currentThread().isInterrupted()) {
            color = colorContrast();
            if (color != null && scanLevels(color) && needsMoreEvidence()) scanEdges(color);
        }
        if (Math.max(width, height) >= 225 && needsMoreEvidence() && !Thread.currentThread().isInterrupted()) {
            if (visibleLuma) BorderLines.find(grey, width, height, corners -> consider(order(Arrays.asList(corners)), true));
            if (color != null && needsMoreEvidence()) {
                BorderLines.find(color, width, height, corners -> consider(order(Arrays.asList(corners)), true));
            }
            if (best != null && best.weakestSupport < .57) rescanWeakSide();
        }
        if (best == null || best.score < .44 || Thread.currentThread().isInterrupted()) {
            return new Result(Quad.inset(), best == null || Thread.currentThread().isInterrupted() ? 0 : best.score);
        }
        Quad original = normalizedQuad(best.corners);
        Quad refined = normalizedQuad(refine(best.corners));
        int uncertain = best.score < MIN_CONFIDENCE || best.weakestSupport < .56 ? best.weakEdge : -1;
        if (refined.valid()) return new Result(refined, best.score, uncertain);
        return original.valid() ? new Result(original, best.score, uncertain) : new Result(Quad.inset(), 0);
    }

    private boolean needsMoreEvidence() { return best == null || best.rank < STRONG_CONTOUR || best.weakestSupport < .57; }

    private boolean scanLevels(int[] values) {
        int[] histogram = new int[256];
        long total = 0;
        for (int value : values) {
            histogram[value]++;
            total += value;
        }
        if (span(histogram) < 8) return false;

        Set<Integer> thresholds = new LinkedHashSet<>();
        thresholds.add(otsu(histogram, total));
        thresholds.add(percentile(histogram, values.length, .32));
        thresholds.add(percentile(histogram, values.length, .68));
        for (int threshold : thresholds) {
            if (Thread.currentThread().isInterrupted()) break;
            scan((index) -> values[index] > threshold);
            scan((index) -> values[index] <= threshold);
        }
        return true;
    }

    private int span(int[] histogram) {
        return percentile(histogram, grey.length, .95) - percentile(histogram, grey.length, .05);
    }

    // Relative red and blue channels expose boundaries where the two surfaces have the same luminance.
    private int[] colorContrast() {
        int[] red = new int[256];
        int[] blue = new int[256];
        for (int pixel : rgb) {
            int green = (pixel >>> 8) & 255;
            red[(((pixel >>> 16) & 255) - green + 255) / 2]++;
            blue[((pixel & 255) - green + 255) / 2]++;
        }
        int redSpan = span(red), blueSpan = span(blue);
        if (Math.max(redSpan, blueSpan) < 8) return null;
        int shift = redSpan >= blueSpan ? 16 : 0;
        int[] contrast = new int[rgb.length];
        for (int i = 0; i < rgb.length; i++) {
            int pixel = rgb[i];
            contrast[i] = (((pixel >>> shift) & 255) - ((pixel >>> 8) & 255) + 255) / 2;
        }
        return contrast;
    }

    @FunctionalInterface
    private interface Mask { boolean active(int index); }

    private void scan(Mask mask) {
        for (int i = 0; i < active.length; i++) active[i] = mask.active(i);
        int minCount = Math.max(35, grey.length / 105);
        for (int seed = 0; seed < active.length; seed++) {
            if (!active[seed]) continue;
            int head = 0;
            int tail = 1;
            queue[0] = seed;
            active[seed] = false;
            int minX = width, minY = height, maxX = 0, maxY = 0;
            while (head < tail) {
                int i = queue[head++];
                int x = i % width;
                int y = i / width;
                minX = Math.min(minX, x);
                maxX = Math.max(maxX, x);
                minY = Math.min(minY, y);
                maxY = Math.max(maxY, y);
                if (x > 0) tail = enqueue(active, i - 1, tail);
                if (x < width - 1) tail = enqueue(active, i + 1, tail);
                if (y > 0) tail = enqueue(active, i - width, tail);
                if (y < height - 1) tail = enqueue(active, i + width, tail);
            }
            int bounds = (maxX - minX) * (maxY - minY);
            if (tail < minCount || bounds < grey.length * .10 || tail > grey.length * .9) continue;
            examine(tail, minY, maxY);
        }
    }

    private int enqueue(boolean[] active, int index, int tail) {
        if (active[index]) {
            active[index] = false;
            queue[tail++] = index;
        }
        return tail;
    }

    private void scanEdges(int[] plane) {
        int[] gradient = new int[grey.length];
        int[] distribution = new int[256];
        int nonZero = 0;
        for (int y = 1; y < height - 1; y++) {
            for (int x = 1; x < width - 1; x++) {
                int i = y * width + x;
                int gx = plane[i - width + 1] + 2 * plane[i + 1] + plane[i + width + 1]
                        - plane[i - width - 1] - 2 * plane[i - 1] - plane[i + width - 1];
                int gy = plane[i + width - 1] + 2 * plane[i + width] + plane[i + width + 1]
                        - plane[i - width - 1] - 2 * plane[i - width] - plane[i - width + 1];
                int strength = Math.min(255, (Math.abs(gx) + Math.abs(gy)) / 5);
                gradient[i] = strength;
                if (strength > 0) {
                    nonZero++;
                    distribution[strength]++;
                }
            }
        }
        int threshold = Math.max(MIN_EDGE_STRENGTH, percentile(distribution, nonZero, .62));
        scan((index) -> {
            int x = index % width;
            int y = index / width;
            if (x < 2 || y < 2 || x >= width - 2 || y >= height - 2) return false;
            for (int dy = -1; dy <= 1; dy++) {
                for (int dx = -1; dx <= 1; dx++) {
                    if (gradient[index + dy * width + dx] >= threshold) return true;
                }
            }
            return false;
        });
    }

    private void examine(int count, int minY, int maxY) {
        int[] rowMin = new int[height];
        int[] rowMax = new int[height];
        Arrays.fill(rowMin, width);
        Arrays.fill(rowMax, -1);
        for (int i = 0; i < count; i++) {
            int x = queue[i] % width;
            int y = queue[i] / width;
            rowMin[y] = Math.min(rowMin[y], x);
            rowMax[y] = Math.max(rowMax[y], x);
        }
        List<Point> perimeter = new ArrayList<>();
        for (int y = minY; y <= maxY; y++) {
            if (rowMax[y] < 0) continue;
            perimeter.add(new Point(rowMin[y], y));
            if (rowMax[y] > rowMin[y]) perimeter.add(new Point(rowMax[y], y));
        }
        List<Point> hull = hull(perimeter);
        if (hull.size() < 4) return;
        double hullArea = Geometry.area(hull.toArray(new Point[0]));
        reduce(hull);
        Point[] corners = order(hull);
        if (Geometry.area(corners) / hullArea >= .77) consider(corners, false);
    }

    private void consider(Point[] corners, boolean fromLines) {
        double area = Geometry.area(corners);
        double coverage = area / grey.length;
        if (coverage < .10 || coverage > .94) return;
        for (Point p : corners) {
            if (p.x() <= 1 || p.y() <= 1 || p.x() >= width - 2 || p.y() >= height - 2) return;
        }

        double minimum = 1;
        int weakest = 0;
        double total = 0;
        double anglePenalty = 0;
        for (int i = 0; i < 4; i++) {
            Point a = corners[i];
            Point b = corners[(i + 1) % 4];
            Point c = corners[(i + 2) % 4];
            if (Geometry.cross(a, b, c) <= 0) return;
            double length = a.distance(b);
            double nextLength = b.distance(c);
            if (Math.min(length, nextLength) < Math.min(width, height) * .14) return;
            double dot = ((b.x() - a.x()) * (c.x() - b.x()) + (b.y() - a.y()) * (c.y() - b.y()))
                    / (length * nextLength);
            anglePenalty += Math.max(0, Math.abs(dot) - .35);
            double support = edgeSupport(a, b, length);
            if (support < minimum) {
                minimum = support;
                weakest = i;
            }
            total += support;
        }
        double score = .57 * (total / 4) + .34 * minimum + .09 * Math.min(1, coverage / .52)
                - .12 * anglePenalty;
        if (fromLines && (minimum < .30 || score < MIN_CONFIDENCE)) return;
        double rank = score - shapePenalty(corners, coverage);
        if (best == null || rank > best.rank) best = new Candidate(corners, score, rank, weakest, minimum);
    }

    private void rescanWeakSide() {
        Candidate starting = best;
        int first = starting.weakEdge, second = (first + 1) % 4;
        Point a = starting.corners[first], b = starting.corners[second];
        double length = a.distance(b);
        double nx = (a.y() - b.y()) / length, ny = (b.x() - a.x()) / length;
        int distance = (int) (Math.min(width, height) * .22);
        for (int offset = -distance; offset <= distance; offset += 2) {
            if (Math.abs(offset) < 4) continue;
            Point[] moved = starting.corners.clone();
            moved[first] = new Point(a.x() + nx * offset, a.y() + ny * offset);
            moved[second] = new Point(b.x() + nx * offset, b.y() + ny * offset);
            consider(moved, true);
        }
    }

    private double shapePenalty(Point[] corners, double coverage) {
        double penalty = 0;
        if (aspect > 0) {
            double a = corners[0].distance(corners[1]) + corners[2].distance(corners[3]);
            double b = corners[1].distance(corners[2]) + corners[3].distance(corners[0]);
            double skew = Math.abs(Math.log(Math.max(a, b) / Math.min(a, b) / aspect));
            penalty += Math.min(.32, Math.max(0, skew - .13) * .49);
        }
        if (guided) {
            double x = 0, y = 0;
            for (Point p : corners) { x += p.x(); y += p.y(); }
            double distance = Math.hypot(x / (4 * width) - .5, y / (4 * height) - .5);
            penalty += Math.max(0, distance - .12) * .45 + Math.max(0, coverage - .80) * .8;
        }
        return penalty;
    }

    private double edgeSupport(Point a, Point b, double length) {
        double nx = (a.y() - b.y()) / length;
        double ny = (b.x() - a.x()) / length;
        double support = 0;
        int count = Math.max(11, (int) length / 7);
        for (int i = 1; i <= count; i++) {
            double t = .07 + .86 * i / (count + 1.0);
            double x = a.x() + (b.x() - a.x()) * t;
            double y = a.y() + (b.y() - a.y()) * t;
            double narrow = crossEdge(x, y, nx, ny, 2);
            double wide = crossEdge(x, y, nx, ny, 4);
            // Evidence at both distances favors a surface boundary over a thin printed line.
            support += Math.min(1, (.4 * narrow + .6 * wide) / 26.0);
        }
        return support / count;
    }

    private double crossEdge(double x, double y, double nx, double ny, double radius) {
        int outside = sampleIndex(x + nx * radius, y + ny * radius);
        int inside = sampleIndex(x - nx * radius, y - ny * radius);
        int a = rgb[outside], b = rgb[inside];
        int green = ((a >>> 8) & 255) - ((b >>> 8) & 255);
        int red = ((a >>> 16) & 255) - ((b >>> 16) & 255);
        int blue = (a & 255) - (b & 255);
        return Math.max(Math.abs(grey[outside] - grey[inside]),
                .58 * Math.max(Math.abs(red - green), Math.abs(blue - green)));
    }

    private int sampleIndex(double x, double y) {
        int px = (int) Math.round(Geometry.clamp(x, 0, width - 1));
        int py = (int) Math.round(Geometry.clamp(y, 0, height - 1));
        return py * width + px;
    }

    private record Side(Point start, Point end) {}

    private Point[] refine(Point[] corners) {
        Side[] sides = new Side[4];
        for (int i = 0; i < 4; i++) {
            Point a = corners[i], b = corners[(i + 1) % 4];
            double length = a.distance(b);
            double nx = (a.y() - b.y()) / length, ny = (b.x() - a.x()) / length;
            double first = medianShift(a, b, nx, ny, .12);
            double last = medianShift(a, b, nx, ny, .54);
            double slope = (last - first) / .42;
            double start = first - .29 * slope, end = last + .29 * slope;
            sides[i] = new Side(new Point(a.x() + nx * start, a.y() + ny * start),
                    new Point(b.x() + nx * end, b.y() + ny * end));
        }
        Point[] adjusted = new Point[4];
        for (int i = 0; i < 4; i++) {
            Point p = intersection(sides[(i + 3) % 4], sides[i]);
            if (p == null || p.distance(corners[i]) > 8 || p.x() < 0 || p.x() >= width
                    || p.y() < 0 || p.y() >= height) return corners;
            adjusted[i] = p;
        }
        return adjusted;
    }

    private double medianShift(Point a, Point b, double nx, double ny, double start) {
        double[] offsets = new double[9];
        for (int i = 0; i < offsets.length; i++) {
            double t = start + .34 * i / (offsets.length - 1);
            double x = a.x() + (b.x() - a.x()) * t;
            double y = a.y() + (b.y() - a.y()) * t;
            double peak = 8;
            for (int step = -7; step <= 7; step++) {
                double offset = step * .5;
                double evidence = crossEdge(x + nx * offset, y + ny * offset, nx, ny, 1)
                        - 2 * Math.abs(offset);
                if (evidence > peak) {
                    peak = evidence;
                    offsets[i] = offset;
                }
            }
        }
        Arrays.sort(offsets);
        return offsets[offsets.length / 2];
    }

    private static Point intersection(Side first, Side second) {
        Point a = first.start, b = second.start;
        double dx = first.end.x() - a.x(), dy = first.end.y() - a.y();
        double ex = second.end.x() - b.x(), ey = second.end.y() - b.y();
        double cross = dx * ey - dy * ex;
        if (Math.abs(cross) < 1e-6) return null;
        double t = ((b.x() - a.x()) * ey - (b.y() - a.y()) * ex) / cross;
        return new Point(a.x() + dx * t, a.y() + dy * t);
    }

    private Quad normalizedQuad(Point[] points) {
        return new Quad(normalize(points[0]), normalize(points[1]), normalize(points[2]), normalize(points[3]));
    }

    private Point normalize(Point p) { return new Point(p.x() / (width - 1), p.y() / (height - 1)); }

    private static List<Point> hull(List<Point> points) {
        points.sort(Comparator.comparingDouble(Point::x).thenComparingDouble(Point::y));
        List<Point> lower = new ArrayList<>();
        List<Point> upper = new ArrayList<>();
        for (int i = 0; i < points.size(); i++) {
            appendHull(lower, points.get(i));
            appendHull(upper, points.get(points.size() - i - 1));
        }
        if (lower.isEmpty()) return lower;
        lower.remove(lower.size() - 1);
        upper.remove(upper.size() - 1);
        lower.addAll(upper);
        return lower;
    }

    private static void appendHull(List<Point> chain, Point current) {
        while (chain.size() >= 2 && Geometry.cross(chain.get(chain.size() - 2),
                chain.get(chain.size() - 1), current) <= 0) chain.remove(chain.size() - 1);
        chain.add(current);
    }

    private static void reduce(List<Point> hull) {
        while (hull.size() > 4) {
            int remove = 0;
            double smallest = Double.POSITIVE_INFINITY;
            int size = hull.size();
            for (int i = 0; i < size; i++) {
                double triangle = Geometry.cross(hull.get((i + size - 1) % size), hull.get(i),
                        hull.get((i + 1) % size));
                if (triangle < smallest) {
                    smallest = triangle;
                    remove = i;
                }
            }
            hull.remove(remove);
        }
    }

    private static Point[] order(List<Point> hull) {
        int first = 0;
        for (int i = 1; i < 4; i++) {
            Point a = hull.get(i);
            Point b = hull.get(first);
            if (a.x() + a.y() < b.x() + b.y()) first = i;
        }
        return new Point[]{hull.get(first), hull.get((first + 1) % 4), hull.get((first + 2) % 4),
                hull.get((first + 3) % 4)};
    }

    private int otsu(int[] histogram, long totalLuma) {
        long lowerSum = 0;
        int lowerCount = 0;
        double best = -1;
        int threshold = 127;
        for (int i = 0; i < histogram.length; i++) {
            lowerCount += histogram[i];
            lowerSum += (long) i * histogram[i];
            int upperCount = grey.length - lowerCount;
            if (lowerCount == 0 || upperCount == 0) continue;
            double distance = (double) lowerSum / lowerCount - (double) (totalLuma - lowerSum) / upperCount;
            double between = (double) lowerCount * upperCount * distance * distance;
            if (between > best) {
                best = between;
                threshold = i;
            }
        }
        return threshold;
    }

    private static int percentile(int[] histogram, int count, double fraction) {
        int target = Math.max(1, (int) Math.ceil(count * fraction));
        int current = 0;
        for (int i = 0; i < histogram.length; i++) {
            current += histogram[i];
            if (current >= target) return i;
        }
        return 0;
    }
}
