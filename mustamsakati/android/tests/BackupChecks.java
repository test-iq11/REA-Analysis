package iq.mustamsakati.rebuild;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Random;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public final class BackupChecks {
    private static final char[] PASS = "fixture password".toCharArray();
    private static final String ID = "5b09468d-3212-4e90-82a1-811b6e0814e9";

    public static void main(String[] args) throws Exception {
        Path work = Files.createTempDirectory("mustamsakati-backup-test");
        try {
            Path source = Files.createDirectory(work.resolve("source"));
            Path target = Files.createDirectory(work.resolve("target"));
            Path document = Files.createDirectories(source.resolve("documents").resolve(ID));
            Path saved = Files.createDirectories(source.resolve("saved-pdfs").resolve(ID));
            Files.writeString(document.resolve("document.json"), "{\"title\":\"test card\"}");
            byte[] image = new byte[250_650];
            new Random(7).nextBytes(image);
            Files.write(document.resolve("page-001.jpg"), image);
            Files.writeString(saved.resolve("document.json"), "{}");
            Files.writeString(saved.resolve("document.pdf"), "%PDF-1.7\nfixture");
            byte[] family = "[\"فرد تجريبي\"]".getBytes(StandardCharsets.UTF_8);
            ByteArrayOutputStream encrypted = new ByteArrayOutputStream();
            BackupArchive.create(source.toFile(), encrypted, PASS, family);
            byte[] payload = encrypted.toByteArray();
            require(BackupArchive.passwordProtected(new ByteArrayInputStream(payload)), "detect encrypted backup");
            try (BackupArchive.Prepared review = BackupArchive.prepare(target.toFile(), new ByteArrayInputStream(payload), PASS)) {
                require(review.preview().working() == 1 && review.preview().saved() == 1, "staged counts");
                require(!Files.exists(target.resolve("documents")) && !Files.exists(target.resolve("saved-pdfs")),
                        "backup review must not create any live records before confirmation");
            }
            try (var files = Files.list(target)) { require(files.findAny().isEmpty(), "cancel must clean staged files"); }
            BackupArchive.Restored restored = BackupArchive.restore(target.toFile(), new ByteArrayInputStream(payload), PASS);
            require(restored.working() == 1 && restored.saved() == 1, "counts for a new restore");
            require(Arrays.equals(family, restored.family()), "family round trip");
            Path restoredDoc = target.resolve("documents").resolve(ID);
            require(Arrays.equals(image, Files.readAllBytes(restoredDoc.resolve("page-001.jpg"))), "all encrypted image chunks should round trip");
            Files.writeString(restoredDoc.resolve("document.json"), "retained local edit");
            BackupArchive.Restored repeated = BackupArchive.restore(target.toFile(), new ByteArrayInputStream(payload), PASS);
            require(repeated.working() == 0 && repeated.saved() == 0, "repeated imports must not duplicate records");
            require(Files.readString(restoredDoc.resolve("document.json")).equals("retained local edit"), "local changes must win");
            assertFails(work, payload, "wrong password".toCharArray(), "wrong password");
            byte[] corrupted = payload.clone();
            corrupted[20000] ^= 1;
            assertFails(work, corrupted, PASS, "corrupted chunk");
            assertFails(work, Arrays.copyOf(payload, payload.length - 11), PASS, "missing final authentication tag");
            assertFails(work, Arrays.copyOf(payload, payload.length + 1), PASS, "trailing data after end marker");
            ByteArrayOutputStream malicious = new ByteArrayOutputStream();
            try (ZipOutputStream zip = new ZipOutputStream(BackupCipher.encrypt(malicious, PASS))) {
                zip.putNextEntry(new ZipEntry("../escape")); zip.write(1); zip.closeEntry();
            }
            assertFails(work, malicious.toByteArray(), PASS, "paths outside the backup schema");
            ByteArrayOutputStream plain = new ByteArrayOutputStream();
            BackupArchive.create(source.toFile(), plain, null, family);
            require(!BackupArchive.passwordProtected(new ByteArrayInputStream(plain.toByteArray())), "detect plain backup");
            Path plainTarget = Files.createDirectory(work.resolve("plain-target"));
            BackupArchive.Restored plainResult = BackupArchive.restore(plainTarget.toFile(),
                    new ByteArrayInputStream(plain.toByteArray()), null);
            require(plainResult.working() == 1 && plainResult.saved() == 1, "plain backup must restore both collections");
            require(Arrays.equals(image, Files.readAllBytes(plainTarget.resolve("documents").resolve(ID).resolve("page-001.jpg"))),
                    "plain image bytes should round trip");
            PageEdit.Recipe recipe = new PageEdit.Recipe(Geometry.Quad.inset(), 1, ScanProcessing.ColorMode.ORIGINAL,
                    new ScanProcessing.Settings(0, 44, 0, 8));
            PageEdit.Revision revision = new PageEdit.Revision(1, ID, ID, recipe);
            Files.delete(document.resolve("page-001.jpg"));
            Files.write(revision.image(document.toFile()).toPath(), new byte[]{8, 9});
            Files.write(revision.original(document.toFile()).toPath(), image);
            try (var stream = Files.newOutputStream(PageEdit.manifest(document.toFile(), 1).toPath())) {
                PageEdit.write(revision, stream);
            }
            ByteArrayOutputStream editable = new ByteArrayOutputStream();
            BackupArchive.create(source.toFile(), editable, PASS, family);
            Path editedTarget = Files.createDirectory(work.resolve("editable-target"));
            BackupArchive.restore(editedTarget.toFile(), new ByteArrayInputStream(editable.toByteArray()), PASS);
            File restoredFolder = editedTarget.resolve("documents").resolve(ID).toFile();
            require(PageEdit.read(PageEdit.manifest(restoredFolder, 1)).recipe().equals(recipe), "restore must preserve crop and strength settings");
            require(Arrays.equals(image, Files.readAllBytes(revision.original(restoredFolder).toPath())), "restore must preserve original image bytes");
            require(Arrays.equals(new byte[]{8, 9}, Files.readAllBytes(revision.image(restoredFolder).toPath())), "restore must preserve the separate rendered page");
            System.out.println("Encrypted and plain backup tests passed");
        } finally {
            try (var files = Files.walk(work)) {
                for (Path path : files.sorted(Comparator.reverseOrder()).toArray(Path[]::new)) Files.deleteIfExists(path);
            }
        }
    }

    private static void assertFails(Path work, byte[] bytes, char[] password, String caseName) throws Exception {
        Path clean = Files.createTempDirectory(work, "failed-");
        try {
            BackupArchive.restore(clean.toFile(), new ByteArrayInputStream(bytes), password);
            throw new AssertionError("Unexpected success: " + caseName);
        } catch (IOException expected) {
            try (var files = Files.list(clean)) { require(files.findAny().isEmpty(), "failed restore must leave no files"); }
        }
    }

    private static void require(boolean condition, String reason) {
        if (!condition) throw new AssertionError(reason);
    }
}
