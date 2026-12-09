package iq.mustamsakati.rebuild;

import android.content.Context;
import android.util.AtomicFile;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import iq.mustamsakati.rebuild.Geometry.Point;

final class OverlayStore {
    private final AtomicFile signature;
    private final File photo;

    OverlayStore(Context context) {
        File folder = new File(context.getFilesDir(), "overlays");
        if (!folder.isDirectory() && !folder.mkdir()) throw new IllegalStateException("Cannot create overlays");
        signature = new AtomicFile(new File(folder, "signature.json"));
        photo = new File(folder, "photo.jpg");
    }

    List<List<Point>> signature() {
        try {
            JSONArray data = new JSONArray(new String(signature.readFully(), StandardCharsets.UTF_8));
            List<List<Point>> output = new ArrayList<>();
            for (int i = 0; i < data.length(); i++) {
                JSONArray encoded = data.getJSONArray(i);
                List<Point> stroke = new ArrayList<>();
                for (int n = 0; n < encoded.length(); n += 2) {
                    stroke.add(new Point(encoded.getDouble(n), encoded.getDouble(n + 1)).clamp());
                }
                output.add(stroke);
            }
            return output;
        } catch (IOException | JSONException failure) { return List.of(); }
    }

    void saveSignature(List<List<Point>> points) throws IOException {
        AtomicFile target = signature;
        FileOutputStream stream = target.startWrite();
        try {
            JSONArray data = new JSONArray();
            for (List<Point> stroke : points) {
                JSONArray encoded = new JSONArray();
                for (Point p : stroke) {
                    encoded.put(Math.round(p.x() * 10000) / 10000.0);
                    encoded.put(Math.round(p.y() * 10000) / 10000.0);
                }
                data.put(encoded);
            }
            stream.write(data.toString().getBytes(StandardCharsets.UTF_8));
            target.finishWrite(stream);
        } catch (IOException | JSONException failure) {
            target.failWrite(stream);
            throw new IOException("Cannot write signature", failure);
        }
    }

    File photo() { return photo; }
}
