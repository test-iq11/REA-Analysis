package iq.mustamsakati.rebuild;

import android.content.Context;
import android.util.AtomicFile;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

final class SavedPdfStore {
    record Entry(String title, List<String> categories, List<String> members, long date, File file, boolean protectedPdf) {}

    private final File root;

    SavedPdfStore(Context context) {
        root = new File(context.getFilesDir(), "saved-pdfs");
        if (!root.isDirectory() && !root.mkdir()) throw new IllegalStateException("PDF archive unavailable");
    }

    Entry save(File pdf, List<ArchiveStore.Document> documents, String title, boolean protectedPdf) throws IOException {
        String id = UUID.randomUUID().toString();
        File staging = new File(root, "." + id);
        if (!staging.mkdir()) throw new IOException("Cannot stage PDF");
        try {
            List<String> categories = documents.stream().map(ArchiveStore.Document::category).distinct().collect(java.util.stream.Collectors.toList());
            List<String> members = documents.stream().map(ArchiveStore.Document::member)
                    .filter(member -> !member.isEmpty()).distinct().collect(java.util.stream.Collectors.toList());
            long date = System.currentTimeMillis();
            String metadata = new JSONObject().put("title", title).put("categories", new JSONArray(categories))
                    .put("members", new JSONArray(members)).put("date", date).put("protected", protectedPdf).toString();
            Files.copy(pdf.toPath(), new File(staging, "document.pdf").toPath());
            Files.write(new File(staging, "document.json").toPath(), metadata.getBytes(StandardCharsets.UTF_8));
            File destination = new File(root, id);
            if (!staging.renameTo(destination)) throw new IOException("Cannot commit saved PDF");
            return new Entry(title, categories, members, date, new File(destination, "document.pdf"), protectedPdf);
        } catch (JSONException failure) {
            throw new IOException("Invalid PDF metadata", failure);
        } finally {
            if (staging.isDirectory()) remove(staging);
        }
    }

    List<Entry> list() {
        List<Entry> entries = new ArrayList<>();
        File[] folders = root.listFiles(file -> file.isDirectory() && !file.getName().startsWith("."));
        if (folders == null) return entries;
        for (File folder : folders) {
            File pdf = new File(folder, "document.pdf");
            if (!pdf.isFile()) continue;
            try {
                JSONObject data = new JSONObject(new String(metadataFile(folder).readFully(), StandardCharsets.UTF_8));
                entries.add(new Entry(data.getString("title"), strings(data.getJSONArray("categories")),
                        strings(data.getJSONArray("members")), data.getLong("date"), pdf, data.optBoolean("protected", false)));
            } catch (IOException | JSONException ignored) {
                // Keep intact exports visible if an entry is unreadable.
            }
        }
        entries.sort(Comparator.comparingLong(Entry::date).reversed());
        return entries;
    }

    void delete(Entry entry) throws IOException {
        File folder = entryFolder(entry);
        File deleted = new File(root, ".deleted-" + folder.getName());
        if (!folder.renameTo(deleted)) throw new IOException("Cannot remove PDF");
        remove(deleted);
    }

    void rename(Entry entry, String title) throws IOException {
        AtomicFile metadata = metadataFile(entryFolder(entry));
        byte[] data;
        try {
            JSONObject previous = new JSONObject(new String(metadata.readFully(), StandardCharsets.UTF_8));
            data = previous.put("title", title).toString().getBytes(StandardCharsets.UTF_8);
        } catch (JSONException failure) {
            throw new IOException("Invalid PDF metadata", failure);
        }
        FileOutputStream output = metadata.startWrite();
        try {
            output.write(data);
            metadata.finishWrite(output);
        } catch (IOException | RuntimeException failure) {
            metadata.failWrite(output);
            throw failure;
        }
    }

    private File entryFolder(Entry entry) throws IOException {
        File folder = entry.file.getParentFile();
        if (folder == null || !root.equals(folder.getParentFile())) throw new IOException("Invalid PDF location");
        return folder;
    }

    private static AtomicFile metadataFile(File folder) { return new AtomicFile(new File(folder, "document.json")); }

    private static List<String> strings(JSONArray values) throws JSONException {
        List<String> list = new ArrayList<>();
        for (int i = 0; i < values.length(); i++) list.add(values.getString(i));
        return list;
    }

    private static void remove(File folder) {
        File[] files = folder.listFiles();
        if (files != null) for (File file : files) file.delete();
        folder.delete();
    }
}
