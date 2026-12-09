package iq.mustamsakati.rebuild;

record CardSize(double width, double height) {
    static final CardSize STANDARD = new CardSize(85.60, 53.98);

    CardSize {
        if (!valid(width, height)) throw new IllegalArgumentException("Invalid card dimensions");
    }

    static boolean valid(double width, double height) {
        return width >= 10 && width <= 132 && height >= 10 && height <= 180;
    }
}
