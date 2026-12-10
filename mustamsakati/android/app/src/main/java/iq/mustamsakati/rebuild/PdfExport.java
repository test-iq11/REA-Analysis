package iq.mustamsakati.rebuild;

import android.graphics.BitmapFactory;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class PdfExport {
    enum Layout { A4, CARD, MIXED }

    record Image(File file, int width, int height) {}
    static final double A4_WIDTH_MM = 210;
    static final double A4_HEIGHT_MM = 297;
    private static final double MARGIN_MM = 12;
    private static final double GAP_MM = 8;
    private static final double CARD_CORNER_MM = 3.18;
    private static final double CIRCLE_BEZIER = 0.5522847498;
    private static final double POINTS_PER_MM = 72 / 25.4;
    static final double INK_WIDTH_MM = 1.15 / POINTS_PER_MM;

    record Card(List<Image> faces, CardSize size) {
        Card {
            if (faces.isEmpty() || faces.size() > 2) throw new IllegalArgumentException("Card must have one or two faces");
        }
        double width() { return size.width() * faces.size() + GAP_MM * (faces.size() - 1); }
    }
    record Placement(Image image, double x, double y, double width, double height, boolean rotated,
                     double cornerRadius) {}
    record Sheet(double width, double height, List<Placement> placements) {}
    record Mark(int page, double x, double y, List<List<Geometry.Point>> ink, Image photo) {}
    record MarkArea(double x, double y, double width, double height) {}
    record DocumentImages(DocumentType type, CardSize size, List<Image> images) {}
    record PageInfo(int count, boolean landscape) {}

    private PdfExport() {}

    static void create(List<ArchiveStore.Document> documents, Layout layout, File destination) throws IOException {
        create(documents, layout, destination, List.of());
    }

    static void create(List<ArchiveStore.Document> documents, Layout layout, File destination, List<Mark> marks) throws IOException {
        create(documents, layout, destination, marks, null);
    }

    static PageInfo create(List<ArchiveStore.Document> documents, Layout layout, File destination,
                           List<Mark> marks, char[] password) throws IOException {
        List<Sheet> sheets = plan(documents, layout);
        try (OutputStream stream = new BufferedOutputStream(new FileOutputStream(destination))) {
            writeSheets(sheets, marks, stream, password);
        }
        Sheet first = sheets.get(0);
        return new PageInfo(sheets.size(), first.width > first.height);
    }

    static List<Sheet> plan(List<ArchiveStore.Document> documents, Layout layout) throws IOException {
        List<DocumentImages> items = new ArrayList<>();
        for (ArchiveStore.Document document : documents) {
            List<Image> images = new ArrayList<>();
            for (File page : document.pages()) images.add(readImage(page));
            items.add(new DocumentImages(DocumentType.forLabel(document.category()), document.cardSize(), images));
        }
        return layoutDocuments(items, layout);
    }

    static List<Sheet> layoutDocuments(List<DocumentImages> documents, Layout layout) {
        List<Card> cards = new ArrayList<>();
        List<Sheet> pages = new ArrayList<>();
        for (DocumentImages document : documents) {
            DocumentType type = document.type();
            boolean asCard = !type.fullPage() && (layout == Layout.CARD || layout == Layout.MIXED && type.card());
            List<Image> images = document.images();
            if (asCard) {
                int faces = type.twoSides() || layout == Layout.CARD ? 2 : 1;
                for (int offset = 0; offset < images.size(); offset += faces) {
                    cards.add(new Card(images.subList(offset, Math.min(offset + faces, images.size())), document.size()));
                }
            } else {
                pages.addAll(packCards(cards));
                cards.clear();
                for (Image image : images) pages.add(documentPage(image, type.fullPage()));
            }
        }
        pages.addAll(packCards(cards));
        return pages;
    }

    static Image readImage(File page) throws IOException {
        BitmapFactory.Options info = new BitmapFactory.Options();
        info.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(page.getAbsolutePath(), info);
        if (info.outWidth < 1 || info.outHeight < 1 || !"image/jpeg".equals(info.outMimeType)) {
            throw new IOException("Invalid archived image");
        }
        return new Image(page, info.outWidth, info.outHeight);
    }

    static Sheet documentPage(Image image) {
        return documentPage(image, false);
    }

    private static Sheet documentPage(Image image, boolean fullPage) {
        boolean landscape = fullPage && image.width > image.height;
        double pageWidth = landscape ? A4_HEIGHT_MM : A4_WIDTH_MM;
        double pageHeight = landscape ? A4_WIDTH_MM : A4_HEIGHT_MM;
        double margin = fullPage ? 0 : MARGIN_MM;
        double scale = Math.min((pageWidth - 2 * margin) / image.width, (pageHeight - 2 * margin) / image.height);
        double width = image.width * scale;
        double height = image.height * scale;
        return new Sheet(pageWidth, pageHeight, List.of(new Placement(image,
                (pageWidth - width) / 2, (pageHeight - height) / 2, width, height, false, 0)));
    }

    static List<Sheet> packCards(List<Card> cards) {
        boolean landscape = cards.stream().anyMatch(card -> card.width() > A4_WIDTH_MM - 2 * MARGIN_MM);
        Packer layout = new Packer(landscape);
        for (Card card : cards) layout.add(card);
        layout.finishRow();
        layout.finishSheet();
        return layout.sheets;
    }

    private static final class Packer {
        final List<Sheet> sheets = new ArrayList<>();
        final List<Card> row = new ArrayList<>();
        List<Placement> placements = new ArrayList<>();
        final double sheetWidth;
        final double sheetHeight;
        double top = MARGIN_MM;
        double rowWidth;
        double rowHeight;

        Packer(boolean landscape) {
            sheetWidth = landscape ? A4_HEIGHT_MM : A4_WIDTH_MM;
            sheetHeight = landscape ? A4_WIDTH_MM : A4_HEIGHT_MM;
        }

        void add(Card card) {
            double nextWidth = rowWidth + (row.isEmpty() ? 0 : GAP_MM) + card.width();
            if (nextWidth > sheetWidth - 2 * MARGIN_MM + 0.0001) {
                finishRow();
                nextWidth = card.width();
            }
            row.add(card);
            rowWidth = nextWidth;
            rowHeight = Math.max(rowHeight, card.size.height());
        }

        void finishRow() {
            if (row.isEmpty()) return;
            if (top + rowHeight > sheetHeight - MARGIN_MM) finishSheet();
            double right = (sheetWidth + rowWidth) / 2;
            for (Card card : row) {
                double width = card.size.width(), height = card.size.height();
                double y = sheetHeight - top - (rowHeight + height) / 2;
                for (Image image : card.faces) {
                    right -= width;
                    boolean rotate = image.height > image.width && width > height
                            || image.width > image.height && height > width;
                    placements.add(new Placement(image, right, y, width, height, rotate, CARD_CORNER_MM));
                    right -= GAP_MM;
                }
            }
            top += rowHeight + GAP_MM;
            row.clear();
            rowWidth = 0;
            rowHeight = 0;
        }

        void finishSheet() {
            if (!placements.isEmpty()) sheets.add(new Sheet(sheetWidth, sheetHeight, placements));
            placements = new ArrayList<>();
            top = MARGIN_MM;
        }
    }

    static void writeSheets(List<Sheet> sheetList, OutputStream stream) throws IOException {
        writeSheets(sheetList, List.of(), stream);
    }

    static void writeSheets(List<Sheet> original, List<Mark> marks, OutputStream stream) throws IOException {
        writeSheets(original, marks, stream, null);
    }

    static void writeSheets(List<Sheet> original, List<Mark> marks, OutputStream stream, char[] password) throws IOException {
        PdfPassword protection = password == null ? null : new PdfPassword(password);
        List<Sheet> sheetList = new ArrayList<>();
        for (int page = 0; page < original.size(); page++) {
            Sheet source = original.get(page);
            List<Placement> positions = new ArrayList<>(source.placements);
            for (Mark mark : marks) if (mark.page == page && mark.photo != null) positions.add(photoPlacement(source, mark));
            sheetList.add(new Sheet(source.width, source.height, positions));
        }
        List<Image> images = new ArrayList<>();
        for (Sheet sheet : sheetList) for (Placement p : sheet.placements) images.add(p.image);
        if (images.isEmpty()) throw new IOException("No pages");
        int sheets = sheetList.size();
        int firstImage = 3 + sheets * 2;
        int cryptoObject = firstImage + images.size();
        Writer writer = new Writer(stream, cryptoObject + (protection == null ? 0 : 1));
        writer.text((protection == null ? "%PDF-1.7" : "%PDF-2.0") + "\n%\u00E2\u00E3\u00CF\u00D3\n");
        writer.object(1, "<< /Type /Catalog /Pages 2 0 R /ViewerPreferences << /PrintScaling /None >> >>");
        StringBuilder kids = new StringBuilder();
        for (int i = 0; i < sheets; i++) kids.append(3 + 2 * i).append(" 0 R ");
        writer.object(2, "<< /Type /Pages /Count " + sheets + " /Kids [ " + kids + "] >>");
        int index = 0;
        for (int sheet = 0; sheet < sheets; sheet++) {
            Sheet content = sheetList.get(sheet);
            StringBuilder resources = new StringBuilder();
            StringBuilder canvas = new StringBuilder();
            for (int slot = 0; slot < content.placements.size(); slot++) {
                Placement placement = content.placements.get(slot);
                resources.append("/Im").append(slot).append(' ').append(firstImage + index++).append(" 0 R ");
                drawImage(canvas, placement, slot);
            }
            for (Mark mark : marks) if (mark.page == sheet && mark.photo == null) drawInk(canvas, content, mark);
            int page = 3 + sheet * 2;
            writer.object(page, "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 " + points(content.width) + " " + points(content.height)
                    + "] /Resources << /XObject << " + resources + ">> >> /Contents " + (page + 1) + " 0 R >>");
            byte[] commands = canvas.toString().getBytes(StandardCharsets.US_ASCII);
            try (InputStream input = new java.io.ByteArrayInputStream(commands)) {
                writeStream(writer, page + 1, "", input, commands.length, protection);
            }
        }
        for (index = 0; index < images.size(); index++) {
            Image image = images.get(index);
            long length = image.file.length();
            String dictionary = "/Type /XObject /Subtype /Image /ColorSpace /DeviceRGB"
                    + " /BitsPerComponent 8 /Filter /DCTDecode /Width " + image.width + " /Height " + image.height;
            try (InputStream input = new FileInputStream(image.file)) {
                writeStream(writer, firstImage + index, dictionary, input, length, protection);
            }
        }
        if (protection != null) writer.object(cryptoObject, protection.dictionary());
        writer.close(protection == null ? "" : protection.trailer(cryptoObject));
    }

    private static void writeStream(Writer writer, int index, String attributes, InputStream input, long length,
                                    PdfPassword password) throws IOException {
        writer.beginStream(index, attributes, password == null ? length : password.encryptedLength(length));
        javax.crypto.Cipher cipher = null;
        if (password != null) {
            byte[] iv = password.newIv();
            writer.bytes(iv);
            cipher = password.stream(iv);
        }
        byte[] buffer = new byte[64 * 1024];
        long copied = 0;
        for (int count; (count = input.read(buffer)) != -1; ) {
            copied += count;
            if (cipher == null) writer.bytes(buffer, count);
            else {
                byte[] encrypted = cipher.update(buffer, 0, count);
                if (encrypted != null) writer.bytes(encrypted);
            }
        }
        if (copied != length) throw new IOException("PDF stream changed while exporting");
        if (cipher != null) {
            try { writer.bytes(cipher.doFinal()); }
            catch (java.security.GeneralSecurityException failure) { throw new IOException("Cannot finish PDF stream encryption", failure); }
        }
        writer.endStream();
    }

    private static void drawInk(StringBuilder canvas, Sheet page, Mark mark) {
        MarkArea area = inkArea(page, mark);
        canvas.append("q 0.08 0.13 0.18 RG 1.15 w 1 J 1 j\n");
        for (List<Geometry.Point> stroke : mark.ink) {
            for (int i = 0; i < stroke.size(); i++) {
                Geometry.Point p = stroke.get(i);
                canvas.append(points(area.x + area.width * p.x())).append(' ')
                        .append(points(area.y + area.height * (1 - p.y())))
                        .append(i == 0 ? " m\n" : " l\n");
            }
            if (!stroke.isEmpty()) canvas.append("S\n");
        }
        canvas.append("Q\n");
    }

    static MarkArea inkArea(Sheet sheet, Mark mark) {
        return markArea(sheet, mark, 48, 22);
    }

    static Placement photoPlacement(Sheet sheet, Mark mark) {
        Image image = mark.photo;
        double scale = Math.min(35.0 / image.width, 45.0 / image.height);
        MarkArea area = markArea(sheet, mark, image.width * scale, image.height * scale);
        return new Placement(image, area.x, area.y, area.width, area.height, false, 0);
    }

    private static MarkArea markArea(Sheet sheet, Mark mark, double width, double height) {
        return new MarkArea(onPage(mark.x * sheet.width, width, sheet.width),
                onPage((1 - mark.y) * sheet.height, height, sheet.height), width, height);
    }

    private static double onPage(double center, double extent, double page) {
        return Math.max(3, Math.min(center - extent / 2, page - extent - 3));
    }

    private static void drawImage(StringBuilder canvas, Placement image, int slot) {
        double x = image.x, y = image.y, width = image.width, height = image.height;
        canvas.append("q\n");
        if (image.cornerRadius > 0) clipCard(canvas, image);
        if (image.rotated) {
            canvas.append("0 ").append(points(-height)).append(' ').append(points(width)).append(" 0 ")
                    .append(points(x)).append(' ').append(points(y + height));
        } else {
            canvas.append(points(width)).append(" 0 0 ").append(points(height)).append(' ')
                    .append(points(x)).append(' ').append(points(y));
        }
        canvas.append(" cm /Im").append(slot).append(" Do\nQ\n");
    }

    private static void clipCard(StringBuilder canvas, Placement card) {
        double left = card.x, right = left + card.width;
        double bottom = card.y, top = bottom + card.height;
        double r = Math.min(card.cornerRadius, Math.min(card.width, card.height) / 2);
        double k = r * CIRCLE_BEZIER;

        // Clip in sheet coordinates so the corner radius is physical and survives image rotation.
        pathPoint(canvas, left + r, bottom).append(" m\n");
        pathPoint(canvas, right - r, bottom).append(" l\n");
        curve(canvas, right - r + k, bottom, right, bottom + r - k, right, bottom + r);
        pathPoint(canvas, right, top - r).append(" l\n");
        curve(canvas, right, top - r + k, right - r + k, top, right - r, top);
        pathPoint(canvas, left + r, top).append(" l\n");
        curve(canvas, left + r - k, top, left, top - r + k, left, top - r);
        pathPoint(canvas, left, bottom + r).append(" l\n");
        curve(canvas, left, bottom + r - k, left + r - k, bottom, left + r, bottom);
        canvas.append("h W n\n");
    }

    private static StringBuilder pathPoint(StringBuilder canvas, double x, double y) {
        return canvas.append(' ').append(points(x)).append(' ').append(points(y));
    }

    private static void curve(StringBuilder canvas, double x1, double y1, double x2, double y2, double x, double y) {
        pathPoint(canvas, x1, y1);
        pathPoint(canvas, x2, y2);
        pathPoint(canvas, x, y).append(" c\n");
    }

    private static String points(double mm) { return String.format(Locale.US, "%.4f", mm * POINTS_PER_MM); }

    private static final class Writer {
        final OutputStream stream;
        final long[] offsets;
        long position;

        Writer(OutputStream stream, int count) {
            this.stream = stream;
            offsets = new long[count];
        }

        void object(int index, String body) throws IOException {
            start(index);
            text(body + "\nendobj\n");
        }

        void beginStream(int index, String attrs, long length) throws IOException {
            start(index);
            text("<< " + attrs + " /Length " + length + " >>\nstream\n");
        }

        void endStream() throws IOException { text("\nendstream\nendobj\n"); }

        void start(int i) throws IOException {
            offsets[i] = position;
            text(i + " 0 obj\n");
        }

        void text(String text) throws IOException { bytes(text.getBytes(StandardCharsets.ISO_8859_1)); }
        void bytes(byte[] bytes) throws IOException { bytes(bytes, bytes.length); }
        void bytes(byte[] bytes, int count) throws IOException { stream.write(bytes, 0, count); position += count; }

        void close(String security) throws IOException {
            long table = position;
            text("xref\n0 " + offsets.length + "\n0000000000 65535 f \n");
            for (int i = 1; i < offsets.length; i++) {
                text(String.format(Locale.US, "%010d 00000 n \n", offsets[i]));
            }
            text("trailer\n<< /Size " + offsets.length + " /Root 1 0 R" + security + " >>\nstartxref\n" + table + "\n%%EOF\n");
        }
    }
}
