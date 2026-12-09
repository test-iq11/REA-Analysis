package iq.mustamsakati.rebuild;

import java.io.File;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

final class BackupArchive {
    private static final String ID = PageEdit.UUID_PATTERN;
    private static final Pattern ALLOWED = Pattern.compile("documents/" + ID + "/(?:document\\.json|" + PageEdit.BACKUP_FILES + ")"
            + "|saved-pdfs/" + ID + "/document\\.(?:json|pdf)|overlays/(?:signature\\.json|photo\\.jpg)|family\\.json");
    private static final long MAX_BYTES = 2L * 1024 * 1024 * 1024;
    private static final int MAX_FILES = 60_000;

    record Restored(int working, int saved, byte[] family) {}
    private record Move(Path from, Path to) {}

    static final class Prepared implements AutoCloseable {
        private final Path root;
        private final Path staging;
        private final Restored preview;
        private boolean closed;

        private Prepared(Path root, Path staging, Restored preview) {
            this.root = root;
            this.staging = staging;
            this.preview = preview;
        }

        Restored preview() { return preview; }

        synchronized Restored apply() throws IOException {
            if (closed) throw new IOException("Restore is no longer pending");
            List<Move> moves = new ArrayList<>();
            int working = plan("documents", staging, root, moves);
            int saved = plan("saved-pdfs", staging, root, moves);
            plan("overlays", staging, root, moves);
            List<Move> applied = new ArrayList<>();
            try {
                for (Move move : moves) {
                    Files.createDirectories(move.to.getParent());
                    Files.move(move.from, move.to);
                    applied.add(move);
                }
            } catch (IOException failure) {
                for (int i = applied.size() - 1; i >= 0; i--) {
                    Move move = applied.get(i);
                    try { Files.move(move.to, move.from); }
                    catch (IOException rollback) { failure.addSuppressed(rollback); }
                }
                throw failure;
            }
            return new Restored(working, saved, preview.family());
        }

        @Override public synchronized void close() {
            if (closed) return;
            closed = true;
            clean(staging);
        }
    }

    private BackupArchive() {}

    static boolean passwordProtected(InputStream input) throws IOException {
        byte[] header = new byte[8];
        new DataInputStream(input).readFully(header);
        if (BackupCipher.hasHeader(header)) return true;
        if (header[0] == 'P' && header[1] == 'K' && header[2] == 3 && header[3] == 4) return false;
        throw new IOException("Unrecognized backup format");
    }

    static void create(File root, OutputStream output, char[] password, byte[] family) throws IOException {
        synchronized (PageEdit.FILES) { writeBackup(root, output, password, family); }
    }

    private static void writeBackup(File root, OutputStream output, char[] password, byte[] family) throws IOException {
        try (ZipOutputStream archive = new ZipOutputStream(password == null ? output : BackupCipher.encrypt(output, password))) {
            byte[] buffer = new byte[64 * 1024];
            long total = family.length;
            int count = 1;
            for (String name : List.of("documents", "saved-pdfs", "overlays")) {
                Path directory = root.toPath().resolve(name);
                if (!Files.isDirectory(directory)) continue;
                try (var files = Files.walk(directory, 2)) {
                    var iterator = files.filter(Files::isRegularFile).iterator();
                    while (iterator.hasNext()) {
                        Path file = iterator.next();
                        String path = root.toPath().relativize(file).toString();
                        if (!ALLOWED.matcher(path).matches()) continue;
                        if (++count > MAX_FILES) throw new IOException("Too many files in backup");
                        total += Files.size(file);
                        if (total > MAX_BYTES) throw new IOException("Backup exceeds supported size");
                        archive.putNextEntry(new ZipEntry(path));
                        try (InputStream source = Files.newInputStream(file)) { copy(source, archive, buffer, MAX_BYTES); }
                        archive.closeEntry();
                    }
                }
            }
            archive.putNextEntry(new ZipEntry("family.json"));
            archive.write(family);
            archive.closeEntry();
        }
    }

    static Restored restore(File root, InputStream input, char[] password) throws IOException {
        try (Prepared prepared = prepare(root, input, password)) { return prepared.apply(); }
    }

    static Prepared prepare(File root, InputStream input, char[] password) throws IOException {
        Path staging = Files.createDirectory(root.toPath().resolve(".restore-" + UUID.randomUUID()));
        try {
            extract(input, password, staging);
            Path familyFile = staging.resolve("family.json");
            if (!Files.isRegularFile(familyFile)) throw new IOException("Backup is missing its family manifest");
            byte[] family = Files.readAllBytes(familyFile);
            List<Move> moves = new ArrayList<>();
            int working = plan("documents", staging, root.toPath(), moves);
            int saved = plan("saved-pdfs", staging, root.toPath(), moves);
            plan("overlays", staging, root.toPath(), moves);
            return new Prepared(root.toPath(), staging, new Restored(working, saved, family));
        } catch (IOException | RuntimeException | OutOfMemoryError failure) {
            clean(staging);
            throw failure;
        }
    }

    private static void extract(InputStream input, char[] password, Path staging) throws IOException {
        Set<String> paths = new HashSet<>();
        byte[] buffer = new byte[64 * 1024];
        long remaining = MAX_BYTES;
        try (InputStream decrypted = password == null ? input : BackupCipher.decrypt(input, password);
             ZipInputStream archive = new ZipInputStream(decrypted)) {
            for (ZipEntry item; (item = archive.getNextEntry()) != null; ) {
                String name = item.getName();
                if (!ALLOWED.matcher(name).matches() || !paths.add(name) || paths.size() > MAX_FILES) {
                    throw new IOException("Invalid backup content");
                }
                Path file = staging.resolve(name);
                Files.createDirectories(file.getParent());
                long limit = remaining;
                if (name.endsWith(".json")) {
                    int metadataLimit = name.equals("overlays/signature.json") ? 1024 * 1024 : 256 * 1024;
                    limit = Math.min(remaining, metadataLimit);
                } else if (name.endsWith(".dat")) {
                    limit = Math.min(remaining, 512);
                }
                try (OutputStream target = Files.newOutputStream(file)) {
                    remaining -= copy(archive, target, buffer, limit);
                }
                archive.closeEntry();
            }
            // ZIP readers can stop at the central directory before the GCM end marker.
            if (password != null) while (decrypted.read(buffer) != -1) {}
        }
    }

    private static int plan(String name, Path staging, Path root, List<Move> moves) throws IOException {
        Path from = staging.resolve(name), to = root.resolve(name);
        if (!Files.isDirectory(from)) return 0;
        boolean archive = name.equals("saved-pdfs");
        boolean draft = name.equals("documents");
        int count = 0;
        try (var children = Files.list(from)) {
            for (Path entry : children.toArray(Path[]::new)) {
                if (archive || draft) {
                    if (!Files.isRegularFile(entry.resolve("document.json"))
                            || archive && !Files.isRegularFile(entry.resolve("document.pdf"))
                            || draft && !validDocumentPages(entry)) {
                        throw new IOException("Incomplete backup record");
                    }
                }
                Path destination = to.resolve(entry.getFileName());
                if (!Files.exists(destination)) {
                    moves.add(new Move(entry, destination));
                    count++;
                }
            }
        }
        return count;
    }

    private static boolean validDocumentPages(Path folder) throws IOException {
        boolean first = Files.isRegularFile(folder.resolve("page-001.jpg"));
        try (var files = Files.list(folder)) {
            for (Path edit : files.filter(path -> path.getFileName().toString().matches("edit-[0-9]{3}\\.dat")).toArray(Path[]::new)) {
                PageEdit.Revision revision = PageEdit.read(edit.toFile());
                if (!revision.image(folder.toFile()).isFile() || !revision.original(folder.toFile()).isFile()) return false;
                if (revision.slot() == 1) first = true;
            }
        }
        return first;
    }

    private static long copy(InputStream source, OutputStream target, byte[] buffer, long limit) throws IOException {
        long total = 0;
        for (int n; (n = source.read(buffer)) != -1; ) {
            total += n;
            if (total > limit) throw new IOException("Backup exceeds supported size");
            target.write(buffer, 0, n);
        }
        return total;
    }

    private static void clean(Path staging) {
        try (var files = Files.walk(staging)) {
            for (Path file : files.sorted(Comparator.reverseOrder()).toArray(Path[]::new)) Files.deleteIfExists(file);
        } catch (IOException ignored) {}
    }

    static void prune(File root, long cutoff) {
        File[] staged = root.listFiles(file -> file.getName().matches("[.]restore-" + ID));
        if (staged == null) return;
        for (File file : staged) if (file.lastModified() < cutoff) clean(file.toPath());
    }
}
