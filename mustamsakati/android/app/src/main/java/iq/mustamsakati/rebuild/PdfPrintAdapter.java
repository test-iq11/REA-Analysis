package iq.mustamsakati.rebuild;

import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.print.PageRange;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintDocumentInfo;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class PdfPrintAdapter extends PrintDocumentAdapter {
    private final File file;
    private final PrintDocumentInfo information;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();

    PdfPrintAdapter(File file, String title, int pages) {
        this.file = file;
        information = new PrintDocumentInfo.Builder(title + ".pdf").setPageCount(pages)
                .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).build();
    }

    @Override public void onLayout(PrintAttributes previous, PrintAttributes next, CancellationSignal signal,
                                   LayoutResultCallback result, Bundle extras) {
        if (signal.isCanceled()) result.onLayoutCancelled();
        else result.onLayoutFinished(information, !next.equals(previous));
    }

    @Override public void onWrite(PageRange[] requested, ParcelFileDescriptor destination,
                                  CancellationSignal signal, WriteResultCallback result) {
        worker.execute(() -> {
            try (FileInputStream input = new FileInputStream(file);
                 OutputStream output = new ParcelFileDescriptor.AutoCloseOutputStream(destination)) {
                byte[] buffer = new byte[64 * 1024];
                for (int count; !signal.isCanceled() && (count = input.read(buffer)) != -1; ) {
                    output.write(buffer, 0, count);
                }
            } catch (IOException failure) {
                try { destination.close(); } catch (IOException ignored) {}
                if (signal.isCanceled()) result.onWriteCancelled();
                else result.onWriteFailed("تعذّر تحضير الملف للطباعة");
                return;
            }
            // The spooler can extract the requested range from the pre-generated PDF.
            if (signal.isCanceled()) result.onWriteCancelled();
            else result.onWriteFinished(new PageRange[]{PageRange.ALL_PAGES});
        });
    }

    @Override public void onFinish() { worker.shutdown(); }
}
