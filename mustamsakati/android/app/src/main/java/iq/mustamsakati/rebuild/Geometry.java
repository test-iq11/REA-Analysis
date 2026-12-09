package iq.mustamsakati.rebuild;

final class Geometry {
    private Geometry() {}

    record Point(double x, double y) {
        Point clamp() { return new Point(Geometry.clamp(x, 0, 1), Geometry.clamp(y, 0, 1)); }
        Point clockwise() { return new Point(1 - y, x); }
        double distance(Point other) { return Math.hypot(x - other.x, y - other.y); }
    }

    record Quad(Point topLeft, Point topRight, Point bottomRight, Point bottomLeft) {
        static Quad full() {
            return new Quad(new Point(0, 0), new Point(1, 0), new Point(1, 1), new Point(0, 1));
        }

        static Quad inset() {
            return new Quad(new Point(.06, .06), new Point(.94, .06),
                    new Point(.94, .94), new Point(.06, .94));
        }

        Point point(int index) {
            return switch (index) {
                case 0 -> topLeft;
                case 1 -> topRight;
                case 2 -> bottomRight;
                case 3 -> bottomLeft;
                default -> throw new IndexOutOfBoundsException(Integer.toString(index));
            };
        }

        Quad move(int index, Point updated) {
            Point[] p = points();
            p[index] = updated.clamp();
            Quad result = new Quad(p[0], p[1], p[2], p[3]);
            return result.valid() ? result : this;
        }

        Point edgeCenter(int edge) {
            Point a = point(edge), b = point((edge + 1) % 4);
            return new Point((a.x + b.x) / 2, (a.y + b.y) / 2);
        }

        Quad moveEdge(int edge, double dx, double dy) {
            Point[] p = points();
            int next = (edge + 1) % 4;
            Point a = p[edge], b = p[next];
            Quad result = translateEdge(p, edge, next, a, b, dx, dy, 1);
            if (edgeInside(result, edge, next)) return result;

            // Stop both endpoints together when a border or the opposite edge is reached.
            double low = 0, high = 1;
            Quad nearest = this;
            for (int step = 0; step < 16; step++) {
                double fraction = (low + high) / 2;
                result = translateEdge(p, edge, next, a, b, dx, dy, fraction);
                if (edgeInside(result, edge, next)) {
                    low = fraction;
                    nearest = result;
                } else high = fraction;
            }
            return nearest;
        }

        private static Quad translateEdge(Point[] p, int edge, int next, Point a, Point b,
                                          double dx, double dy, double fraction) {
            p[edge] = new Point(a.x + dx * fraction, a.y + dy * fraction);
            p[next] = new Point(b.x + dx * fraction, b.y + dy * fraction);
            return new Quad(p[0], p[1], p[2], p[3]);
        }

        private static boolean edgeInside(Quad quad, int edge, int next) {
            Point a = quad.point(edge), b = quad.point(next);
            return a.equals(a.clamp()) && b.equals(b.clamp()) && quad.valid();
        }

        Point[] points() { return new Point[]{topLeft, topRight, bottomRight, bottomLeft}; }

        Quad clockwise() {
            return new Quad(bottomLeft.clockwise(), topLeft.clockwise(),
                    topRight.clockwise(), bottomRight.clockwise());
        }

        boolean valid() {
            Point[] p = points();
            if (area(p) < .015) return false;
            for (int i = 0; i < p.length; i++) {
                if (cross(p[i], p[(i + 1) % 4], p[(i + 2) % 4]) < .0005) return false;
            }
            return true;
        }
    }

    record Lens(double left, double top, double sampleX, double sampleY) {}

    static Lens lens(double x, double y, double width, double height, double size, double gap) {
        double leftCandidate = x < width / 2 ? x + gap : x - gap - size;
        double topCandidate = y - size - gap;
        if (topCandidate < gap) topCandidate = y + gap;
        return new Lens(clamp(leftCandidate, 0, Math.max(0, width - size)),
                clamp(topCandidate, 0, Math.max(0, height - size)), x, y);
    }

    static double area(Point[] points) {
        double sum = 0;
        for (int i = 0; i < points.length; i++) {
            Point a = points[i];
            Point b = points[(i + 1) % points.length];
            sum += a.x * b.y - b.x * a.y;
        }
        return sum * .5;
    }

    static double cross(Point a, Point b, Point c) {
        return (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x);
    }

    static double clamp(double value, double low, double high) {
        return Math.max(low, Math.min(high, value));
    }
}
