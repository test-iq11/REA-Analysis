package iq.mustamsakati.rebuild;

import android.content.Context;
import android.graphics.Bitmap;
import android.util.AtomicFile;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.TreeMap;
import java.util.UUID;

final class ArchiveStore {
    record Document(String id, String title, String category, String member, long date, List<File> pages, CardSize cardSize) {}
    record Editable(File source, PageEdit.Recipe recipe) {}
    static final Comparator<Document> CAPTURE_ORDER = Comparator.comparingLong(Document::date).thenComparing(Document::id);

    private final File root;
    private final java.util.concurrent.atomic.AtomicLong newestDate = new java.util.concurrent.atomic.AtomicLong();

    ArchiveStore(Context context) {
        root = new File(context.getFilesDir(), "documents");
        if (!root.isDirectory() && !root.mkdir()) throw new IllegalStateException("Archive unavailable");
    }

    List<Document> documents() {
        List<Document> documents = new ArrayList<>();
        File[] folders = root.listFiles(File::isDirectory);
        if (folders == null) return documents;
        for (File folder : folders) {
            if (!validId(folder.getName())) continue;
            try {
                documents.add(read(folder));
            } catch (IOException ignored) {
                // A damaged entry should not hide otherwise readable documents.
            }
        }
        documents.sort(CAPTURE_ORDER);
        if (!documents.isEmpty()) newestDate.accumulateAndGet(documents.get(documents.size() - 1).date(), Math::max);
        return documents;
    }

    Document savePage(String id, String title, String category, String member, int index,
                      Bitmap page, File original, PageEdit.Recipe recipe) throws IOException {
        synchronized (PageEdit.FILES) {
            return saveUnderLock(id, title, category, member, index, page, original, recipe);
        }
    }

    private Document saveUnderLock(String id, String title, String category, String member, int index,
                                   Bitmap page, File original, PageEdit.Recipe recipe) throws IOException {
        boolean created = id == null;
        File folder = new File(root, created ? UUID.randomUUID().toString() : requireId(id));
        if (created && !folder.mkdir()) throw new IOException("Cannot create document");
        try {
            List<File> pages = created ? List.of() : read(folder).pages();
            if (index >= pages.size()) throw new IOException("Page unavailable");
            int slot = index >= 0 ? PageEdit.slot(pages.get(index)) : pages.isEmpty() ? 1
                    : PageEdit.slot(pages.get(pages.size() - 1)) + 1;
            if (index < 0 && (pages.size() >= 99 || slot > 999)) throw new IOException("Document page limit");
            if (created) {
                long date = newestDate.updateAndGet(previous -> Math.max(System.currentTimeMillis(), previous + 1));
                writeMetadata(folder, title, category, member, date, CardSize.STANDARD);
            }
            writeRevision(folder, slot, page, original, recipe);
            return read(folder);
        } catch (IOException | RuntimeException | OutOfMemoryError failure) {
            if (created) removeFiles(folder);
            throw failure;
        }
    }

    Editable editablePage(Document document, int index) throws IOException {
        File folder = new File(root, requireId(document.id()));
        Document current = read(folder);
        if (index < 0 || index >= current.pages().size()) throw new IOException("Page unavailable");
        File image = current.pages().get(index);
        PageEdit.Revision revision = revision(folder, PageEdit.slot(image));
        if (revision != null && revision.image(folder).equals(image) && revision.original(folder).isFile()) {
            return new Editable(revision.original(folder), revision.recipe());
        }
        return new Editable(image, null);
    }

    private void writeRevision(File folder, int slot, Bitmap page, File original, PageEdit.Recipe recipe) throws IOException {
        PageEdit.Revision previous = revision(folder, slot);
        boolean reuse = previous != null && previous.original(folder).equals(original);
        String id = UUID.randomUUID().toString();
        PageEdit.Revision next = new PageEdit.Revision(slot, id, reuse ? previous.sourceId() : id, recipe);
        File rendered = next.image(folder);
        File source = next.original(folder);
        try {
            if (!reuse) {
                AtomicFile raw = new AtomicFile(source);
                FileOutputStream stream = raw.startWrite();
                try {
                    java.nio.file.Files.copy(original.toPath(), stream);
                    raw.finishWrite(stream);
                } catch (IOException | RuntimeException | OutOfMemoryError failure) {
                    raw.failWrite(stream);
                    throw failure;
                }
                if (!source.isFile()) throw new IOException("Cannot archive image source");
            }
            writePage(rendered, page);
            if (!rendered.isFile()) throw new IOException("Cannot archive rendered image");
            AtomicFile pointer = new AtomicFile(PageEdit.manifest(folder, slot));
            FileOutputStream stream = pointer.startWrite();
            try {
                PageEdit.write(next, stream);
                pointer.finishWrite(stream);
            } catch (IOException | RuntimeException | OutOfMemoryError failure) {
                pointer.failWrite(stream);
                throw failure;
            }
        } catch (IOException | RuntimeException | OutOfMemoryError failure) {
            rendered.delete();
            if (!reuse) source.delete();
            throw failure;
        }
        PageEdit.Revision committed = revision(folder, slot);
        if (committed == null || !committed.imageId().equals(next.imageId())) {
            throw new IOException("Cannot commit image revision");
        }
        PageEdit.legacy(folder, slot).delete();
        if (previous != null) {
            previous.image(folder).delete();
            if (!reuse) previous.original(folder).delete();
        }
    }

    private static PageEdit.Revision revision(File folder, int slot) {
        try { return PageEdit.read(PageEdit.manifest(folder, slot)); }
        catch (IOException ignored) { return null; }
    }

    private void writePage(File file, Bitmap page) throws IOException {
        AtomicFile target = new AtomicFile(file);
        FileOutputStream stream = target.startWrite();
        try {
            if (!page.compress(Bitmap.CompressFormat.JPEG, 94, stream)) throw new IOException("JPEG encoder failed");
            target.finishWrite(stream);
        } catch (IOException | RuntimeException | OutOfMemoryError failure) {
            target.failWrite(stream);
            throw failure;
        }
    }

    Document rename(Document document, String title, String category) throws IOException {
        File folder = new File(root, requireId(document.id()));
        writeMetadata(folder, title, category, document.member(), document.date(), document.cardSize());
        return read(folder);
    }

    Document resizeCard(Document document, CardSize size) throws IOException {
        File folder = new File(root, requireId(document.id()));
        writeMetadata(folder, document.title(), document.category(), document.member(), document.date(), size);
        return read(folder);
    }

    void delete(Document document) throws IOException {
        synchronized (PageEdit.FILES) {
            File folder = new File(root, requireId(document.id()));
            File removed = new File(root, ".deleted-" + document.id());
            if (!folder.renameTo(removed)) throw new IOException("Cannot remove document");
            removeFiles(removed);
        }
    }

    private Document read(File folder) throws IOException {
        AtomicFile metadata = new AtomicFile(new File(folder, "document.json"));
        File[] files = folder.listFiles((file, name) -> name.matches("page-[0-9]{3}\\.jpg|edit-[0-9]{3}\\.dat"));
        if (files == null) throw new IOException("No pages");
        TreeMap<Integer, File> pages = new TreeMap<>();
        for (File file : files) if (file.getName().startsWith("page-")) pages.put(PageEdit.slot(file), file);
        for (File file : files) {
            if (!file.getName().startsWith("edit-")) continue;
            int slot = PageEdit.slot(file);
            PageEdit.Revision active = revision(folder, slot);
            if (active != null && !active.image(folder).isFile()) active = revision(folder, slot);
            if (active != null && active.image(folder).isFile()) pages.put(slot, active.image(folder));
        }
        if (pages.isEmpty()) throw new IOException("No pages");
        try {
            JSONObject data = new JSONObject(new String(metadata.readFully(), StandardCharsets.UTF_8));
            double width = data.optDouble("cardWidth", CardSize.STANDARD.width());
            double height = data.optDouble("cardHeight", CardSize.STANDARD.height());
            CardSize size = CardSize.valid(width, height) ? new CardSize(width, height) : CardSize.STANDARD;
            return new Document(folder.getName(), data.getString("title"), data.getString("category"),
                    data.optString("member", ""), data.getLong("date"), List.copyOf(pages.values()), size);
        } catch (JSONException invalid) {
            throw new IOException("Invalid archive metadata", invalid);
        }
    }

    private void writeMetadata(File folder, String title, String category, String member, long date, CardSize size) throws IOException {
        if (title.trim().isEmpty() || title.length() > 120 || category.trim().isEmpty() || category.length() > 60) {
            throw new IOException("Invalid archive metadata");
        }
        AtomicFile metadata = new AtomicFile(new File(folder, "document.json"));
        FileOutputStream stream = metadata.startWrite();
        try {
            JSONObject data = new JSONObject().put("title", title).put("category", category).put("member", member).put("date", date)
                    .put("cardWidth", size.width()).put("cardHeight", size.height());
            stream.write(data.toString().getBytes(StandardCharsets.UTF_8));
            metadata.finishWrite(stream);
        } catch (JSONException | IOException failure) {
            metadata.failWrite(stream);
            throw new IOException("Cannot save document metadata", failure);
        }
    }

    private static String requireId(String id) throws IOException {
        if (!validId(id)) throw new IOException("Invalid archive id");
        return id;
    }

    private static boolean validId(String id) {
        return id != null && id.matches("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}");
    }

    private static void removeFiles(File directory) {
        File[] files = directory.listFiles();
        if (files != null) for (File file : files) file.delete();
        directory.delete();
    }
}
