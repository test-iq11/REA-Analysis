package iq.mustamsakati.rebuild;

import iq.mustamsakati.rebuild.Geometry.Point;
import iq.mustamsakati.rebuild.Geometry.Quad;
import iq.mustamsakati.rebuild.ScanProcessing.ColorMode;
import iq.mustamsakati.rebuild.ScanProcessing.Settings;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.util.Locale;
import java.util.regex.Pattern;

final class PageEdit {
    static final String UUID_PATTERN = "[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}";
    static final String BACKUP_FILES = "page-[0-9]{3}\\.jpg|edit-[0-9]{3}\\.dat|scan-[0-9]{3}-"
            + UUID_PATTERN + "\\.jpg|original-[0-9]{3}-" + UUID_PATTERN + "\\.img";
    static final Object FILES = new Object();
    private static final Pattern ID = Pattern.compile(UUID_PATTERN);
    private static final int MAGIC = 0x4d534501;

    record Recipe(Quad crop, int turns, ColorMode color, Settings settings) {
        Recipe {
            if (crop == null || !crop.valid() || turns < 0 || turns > 3 || color == null || settings == null) {
                throw new IllegalArgumentException("Invalid image edits");
            }
            for (Point point : crop.points()) {
                if (!point.equals(point.clamp()) || !Double.isFinite(point.x()) || !Double.isFinite(point.y())) {
                    throw new IllegalArgumentException("Invalid crop coordinates");
                }
            }
        }
    }

    record Revision(int slot, String imageId, String sourceId, Recipe recipe) {
        Revision {
            if (slot < 1 || slot > 999 || !ID.matcher(imageId).matches() || !ID.matcher(sourceId).matches()) {
                throw new IllegalArgumentException("Invalid image revision");
            }
        }

        File image(File folder) { return new File(folder, "scan-" + number(slot) + "-" + imageId + ".jpg"); }
        File original(File folder) { return new File(folder, "original-" + number(slot) + "-" + sourceId + ".img"); }
    }

    private PageEdit() {}

    static File manifest(File folder, int slot) { return new File(folder, "edit-" + number(slot) + ".dat"); }
    static File legacy(File folder, int slot) { return new File(folder, "page-" + number(slot) + ".jpg"); }
    private static String number(int slot) { return String.format(Locale.ROOT, "%03d", slot); }

    static int slot(File file) {
        String name = file.getName();
        return Integer.parseInt(name.substring(5, 8));
    }

    static Revision read(File manifest) throws IOException {
        try (InputStream input = Files.newInputStream(manifest.toPath())) { return read(slot(manifest), input); }
    }

    static Revision read(int slot, InputStream input) throws IOException {
        try {
            DataInputStream data = new DataInputStream(input);
            if (data.readInt() != MAGIC) throw new IOException("Unknown image-edit format");
            String image = data.readUTF(), source = data.readUTF();
            int turns = data.readUnsignedByte(), color = data.readUnsignedByte();
            if (color >= ColorMode.values().length) throw new IOException("Unknown color mode");
            Point[] corners = new Point[4];
            for (int i = 0; i < corners.length; i++) corners[i] = new Point(data.readDouble(), data.readDouble());
            Recipe recipe = new Recipe(new Quad(corners[0], corners[1], corners[2], corners[3]), turns,
                    ColorMode.values()[color],
                    new Settings(data.readUnsignedByte(), data.readUnsignedByte(), data.readUnsignedByte(), data.readUnsignedByte()));
            return new Revision(slot, image, source, recipe);
        } catch (IllegalArgumentException invalid) {
            throw new IOException("Invalid image-edit manifest", invalid);
        }
    }

    static void write(Revision revision, OutputStream output) throws IOException {
        DataOutputStream data = new DataOutputStream(output);
        data.writeInt(MAGIC);
        data.writeUTF(revision.imageId());
        data.writeUTF(revision.sourceId());
        Recipe recipe = revision.recipe();
        data.writeByte(recipe.turns());
        data.writeByte(recipe.color().ordinal());
        for (Point point : recipe.crop().points()) {
            data.writeDouble(point.x());
            data.writeDouble(point.y());
        }
        data.writeByte(recipe.settings().scanner());
        data.writeByte(recipe.settings().shadows());
        data.writeByte(recipe.settings().haze());
        data.writeByte(recipe.settings().spots());
        data.flush();
    }
}
