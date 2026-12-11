package iq.mustamsakati.rebuild;

import android.app.Activity;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.text.Editable;
import android.text.InputFilter;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.DragEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.window.OnBackInvokedDispatcher;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.DateFormat;
import java.text.Normalizer;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import iq.mustamsakati.rebuild.Geometry.Quad;

public final class MainActivity extends Activity {
    private enum Screen { HOME, SAVED, DETAILS, CROP, PAGE, PDF, SETTINGS, LOCKED }

    private int INK = 0xFFF2F5F1;
    private int MUTED = 0xFFB3BCB8;
    private int PRIMARY = 0xFF202B1D;
    private int BACKGROUND = 0xFF090A0A;
    private int PALE = 0xFF1B1E1F;
    private int PAPER = 0xFF141617;
    private int BORDER = 0xFF2C3131;
    private int ACCENT = 0xFFC4E8A6;
    private int ACTION = 0xFFC4E8A6;
    private int ON_ACTION = 0xFF172511;
    private int WARNING = 0xFFF3CA98;
    private int WARNING_SURFACE = 0xFF32271C;
    private int DANGER = 0xFFF1AAA1;
    private int DANGER_SURFACE = 0xFF3A2423;
    private static final int DARK = Color.BLACK;
    private static final int REQUEST_PHOTO = 101;
    private static final int REQUEST_CAMERA = 102;
    private static final int REQUEST_EXPORT = 103;
    private static final int REQUEST_BACKUP_SAVE = 104;
    private static final int REQUEST_BACKUP_LOAD = 105;
    private static final int REQUEST_OVERLAY_PHOTO = 106;
    private static final long MAX_INPUT_BYTES = 64L * 1024 * 1024;
    private static final int AUTHENTICATORS = BiometricManager.Authenticators.BIOMETRIC_STRONG
            | BiometricManager.Authenticators.DEVICE_CREDENTIAL;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final android.util.LruCache<String, Bitmap> thumbnails = new android.util.LruCache<>(8 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Bitmap bitmap) { return bitmap.getByteCount(); }
    };
    private Typeface regularFont;
    private Typeface strongFont;
    private AppTypography.Family fontFamily;
    private float fontScale;
    private Runnable pdfBack;
    private List<ArchiveStore.Document> docs = List.of();
    private ArchiveStore archive;
    private SavedPdfStore pdfArchive;
    private OverlayStore overlayStore;
    private WorkingPdf overlayDraft;
    private int overlayPage;
    private List<SavedPdfStore.Entry> saved = List.of();
    private final java.util.Set<String> unselected = new java.util.HashSet<>();
    private DocumentType pendingType;
    private String pendingMember = "";
    private int pendingPage = -1;
    private String categoryFilter = "";
    private String memberFilter = "";
    private LinearLayout typeFilters;
    private LinearLayout memberFilters;
    private ArchiveStore.Document current;
    private Screen screen;
    private LinearLayout root;
    private FrameLayout screenHost;
    private FrameLayout drawerOverlay;
    private LinearLayout results;
    private TextView cropStatus;
    private CropView cropView;
    private Quad initialCrop;
    private int initialWeakEdge = -1;
    private Bitmap preview;
    private Bitmap balancedPreview;
    private File cropSource;
    private boolean temporaryCropSource;
    private boolean editingSavedPage;
    private boolean legacyCrop;
    private File cameraOutput;
    private boolean retakingPhoto;
    private boolean cropFromCamera;
    private boolean softCapture;
    private ScanProcessing.ColorMode autoColor = ScanProcessing.ColorMode.ORIGINAL;
    private File pendingPdf;
    private File pendingBackup;
    private BackupArchive.Prepared pendingRestore;
    private boolean lightAppearance;
    private boolean english;
    private String destinationId;
    private String search = "";
    private int quarterTurns;
    private boolean busy;
    private ScanProcessing.ColorMode filter = ScanProcessing.ColorMode.ORIGINAL;
    private ScanProcessing.Settings processing = ScanProcessing.AUTO;
    private CancellationSignal authentication;
    private Runnable deferredActivityResult;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        english = UiLanguage.isEnglish(this);
        setAppearance();
        updateScreenPrivacy();
        getWindow().setDecorFitsSystemWindows(false);
        fontFamily = AppTypography.family(this);
        fontScale = AppTypography.size(this) / 100f;
        regularFont = AppTypography.face(this, fontFamily, false);
        strongFont = AppTypography.face(this, fontFamily, true);
        if (Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::goBack);
        }
        archive = new ArchiveStore(this);
        docs = orderedDocuments();
        pdfArchive = new SavedPdfStore(this);
        overlayStore = new OverlayStore(this);
        saved = pdfArchive.list();
        if (state != null) {
            destinationId = state.getString("destination");
            String remembered = state.getString("capture_type");
            if (remembered != null) pendingType = DocumentType.forLabel(remembered);
            pendingMember = state.getString("capture_member", "");
            pendingPage = state.getInt("capture_page", -1);
            cameraOutput = restoreTransfer(state, "camera", "capture", ".jpg");
            pendingPdf = restoreTransfer(state, "pdf", "exports", ".pdf");
            pendingBackup = restoreTransfer(state, "backup", "backups", ".mskb");
        }
        if (needsUnlock()) {
            showLocked();
            unlock(this::afterUnlock);
        } else {
            showHome();
        }
        worker.execute(this::pruneTransfers);
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        if (cameraOutput != null) state.putString("camera", cameraOutput.getName());
        if (pendingPdf != null) state.putString("pdf", pendingPdf.getName());
        if (pendingBackup != null) state.putString("backup", pendingBackup.getName());
        if (destinationId != null) state.putString("destination", destinationId);
        if (pendingType != null) state.putString("capture_type", pendingType.label());
        if (!pendingMember.isEmpty()) state.putString("capture_member", pendingMember);
        if (pendingPage >= 0) state.putInt("capture_page", pendingPage);
        super.onSaveInstanceState(state);
    }

    private File restoreTransfer(Bundle bundle, String key, String folder, String extension) {
        String value = bundle.getString(key);
        return value != null && value.matches("[a-zA-Z0-9_-]{1,96}\\.(jpg|pdf|mskb)") && value.endsWith(extension)
                ? new File(TransferProvider.folder(this, folder), value) : null;
    }

    // A launcher alias must use the same settings file as the original MainActivity entry point.
    private android.content.SharedPreferences preferences() {
        return getSharedPreferences("MainActivity", MODE_PRIVATE);
    }

    private void showHome() {
        screen = Screen.HOME;
        current = null;
        startScreen();
        navigation("مستمسكاتي", iconButton(UiMark.MENU, "القائمة", this::showMenu),
                iconButton(UiMark.ARCHIVE, "المستندات المحفوظة", this::showSaved));
        LinearLayout body = scrollContent(scroll(root, true));
        TextView heading = text("مستمسكاتك", 29, INK, true);
        heading.setAccessibilityHeading(true);
        append(body, heading, 16);
        TextView printCount = text(printSelectionLabel(), 14, MUTED, false);
        printCount.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        append(body, printCount, 5);
        if (docs.isEmpty()) {
            LinearLayout empty = vertical();
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(16), dp(23), dp(16), dp(23));
            empty.setBackground(bordered(PAPER, 20, BORDER, false));
            UiMark art = new UiMark(this, UiMark.STACK, ACCENT);
            empty.addView(art, new LinearLayout.LayoutParams(dp(65), dp(59)));
            TextView title = text("ابدأ بإضافة أول مستمسك", 20, INK, true);
            title.setGravity(Gravity.CENTER);
            append(empty, title, 8);
            TextView hint = text("صوّر البطاقة أو اختر صورة لتجهيزها للطباعة.", 14, MUTED, false);
            hint.setGravity(Gravity.CENTER);
            append(empty, hint, 5);
            View add = decoratedButton("إضافة مستمسك", UiMark.ADD, ACTION, ON_ACTION, this::chooseType);
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-2, -2);
            size.topMargin = dp(16);
            empty.addView(add, size);
            append(body, empty, 17);
            return;
        }
        LinearLayout add = decoratedButton("إضافة مستمسك", UiMark.ADD, PRIMARY, ACCENT, this::chooseType);
        add.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        add.setPaddingRelative(dp(14), dp(8), dp(14), dp(8));
        add.setMinimumHeight(dp(46));
        add.setBackground(bordered(PRIMARY, 14, mix(ACCENT, BORDER, .35f), false));
        append(body, add, 16);
        LinearLayout footer = horizontal();
        footer.setPadding(dp(16), dp(10), dp(16), dp(4));
        footer.setBackground(bordered(PAPER, 0, BORDER, false));
        View previewButton = decoratedButton("معاينة", UiMark.VIEW, PAPER, INK,
                () -> withSelected("حدد مستمسكاً واحداً على الأقل للمعاينة", this::previewPdf));
        previewButton.setBackground(bordered(PAPER, 14, BORDER, false));
        append(footer, previewButton, 0, 1);
        LinearLayout print = decoratedButton("طباعة", UiMark.PRINT, ACTION, ON_ACTION,
                () -> withSelected("حدد مستمسكاً واحداً على الأقل للطباعة", this::startPrinting));
        append(footer, print, 10, 1.55f);
        for (ArchiveStore.Document document : docs) append(body, homeDocument(document, printCount), 13);
        View clear = decoratedButton("مسح جميع المستندات", UiMark.DELETE, Color.TRANSPARENT, MUTED, this::clearDocuments);
        append(body, clear, 15);
        LinearLayout.LayoutParams bar = new LinearLayout.LayoutParams(-1, -2);
        bar.setMarginStart(-dp(16));
        bar.setMarginEnd(-dp(16));
        root.setClipToPadding(false);
        root.addView(footer, bar);
    }

    private String printSelectionLabel() {
        return String.format(english ? Locale.ENGLISH : Locale.forLanguageTag("ar-IQ"),
                uiText("%1$d من %2$d مستمسكات محددة للطباعة"),
                docs.stream().filter(document -> !unselected.contains(document.id())).count(), docs.size());
    }

    private View homeDocument(ArchiveStore.Document document, TextView printCount) {
        DocumentType type = DocumentType.forLabel(document.category());
        boolean missingBack = type.twoSides() && document.pages().size() == 1;
        LinearLayout card = vertical();
        card.setPadding(dp(13), dp(11), dp(13), dp(11));
        card.setBackground(bordered(PAPER, 20, BORDER, false));
        LinearLayout header = horizontal();
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout labels = vertical();
        TextView title = text(document.title(), 18, INK, true);
        title.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        labels.addView(title);
        TextView state = statusPill(missingBack ? "ناقص الوجه الخلفي" : "جاهزة للطباعة",
                missingBack ? WARNING_SURFACE : PRIMARY, missingBack ? WARNING : ACCENT);
        LinearLayout.LayoutParams pillSize = new LinearLayout.LayoutParams(-2, -2);
        pillSize.topMargin = dp(3);
        labels.addView(state, pillSize);
        if (!document.member().isEmpty() && !document.title().contains(document.member())) {
            append(labels, text(document.member(), 13, MUTED, false), 1);
        }
        append(header, labels, 0, 1);
        View options = iconButton(UiMark.MORE, "خيارات " + document.title(), () -> documentOptions(document));
        options.setBackground(ripple(Color.TRANSPARENT, 12));
        header.addView(options, new LinearLayout.LayoutParams(dp(40), dp(43)));
        android.widget.CheckBox included = new android.widget.CheckBox(this);
        included.setButtonTintList(new ColorStateList(new int[][]{{android.R.attr.state_checked}, {}},
                new int[]{ACCENT, MUTED}));
        included.setChecked(!unselected.contains(document.id()));
        included.setContentDescription(uiText("إدراج " + document.title() + " في PDF"));
        included.setOnCheckedChangeListener((view, checked) -> {
            if (checked) unselected.remove(document.id());
            else unselected.add(document.id());
            printCount.setText(printSelectionLabel());
        });
        header.addView(included, new LinearLayout.LayoutParams(dp(34), dp(43)));
        card.addView(header);
        LinearLayout faces = horizontal();
        append(faces, faceSlot(document, 0, type.twoSides() ? "الوجه الأمامي" : "الصفحة الأولى"), 0, 1);
        if (type.twoSides()) append(faces, faceSlot(document, 1, "الوجه الخلفي"), 9, 1);
        else if (document.pages().size() > 1) append(faces, faceSlot(document, 1, "الصفحة الثانية"), 9, 1);
        append(card, faces, 9);
        return card;
    }

    private View faceSlot(ArchiveStore.Document document, int index, String label) {
        LinearLayout slot = vertical();
        boolean missing = index >= document.pages().size();
        if (missing) {
            int placeholderColor = WARNING_SURFACE;
            LinearLayout placeholder = decoratedButton("أضف الوجه الخلفي", UiMark.CAMERA, placeholderColor, WARNING,
                    () -> chooseSource(document));
            placeholder.setOrientation(LinearLayout.VERTICAL);
            placeholder.setBackground(bordered(placeholderColor, 14, WARNING, true));
            slot.addView(placeholder, new LinearLayout.LayoutParams(-1, dp(94)));
        } else {
            ImageView image = new ImageView(this);
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            image.setPadding(dp(6), dp(5), dp(6), dp(5));
            image.setBackground(bordered(BACKGROUND, 12, BORDER, false));
            image.setClipToOutline(true);
            image.setContentDescription(uiText(pageLabel(document, index)));
            image.setOnClickListener(view -> { if (!busy) openPage(document, index); });
            int thumbnailHeight = DocumentType.forLabel(document.category()).fullPage() ? 120 : 94;
            slot.addView(image, new LinearLayout.LayoutParams(-1, dp(thumbnailHeight)));
            loadThumbnail(document.pages().get(index), image);
        }
        TextView caption = text(label, 13, missing ? WARNING : MUTED, false);
        caption.setGravity(Gravity.CENTER);
        append(slot, caption, 5);
        return slot;
    }

    private void loadThumbnail(File source, ImageView target) {
        String key = source.getAbsolutePath() + ':' + source.lastModified();
        Bitmap found = thumbnails.get(key);
        if (found != null) { target.setImageBitmap(found); return; }
        worker.execute(() -> {
            try {
                Bitmap bitmap = ImagePipeline.decode(source, 310);
                thumbnails.put(key, bitmap);
                // The thumbnail can finish before the first layout attaches the card to the window.
                runOnUiThread(() -> target.setImageBitmap(bitmap));
            } catch (IOException | RuntimeException ignored) {
                // The document remains available from its title and options.
            }
        });
    }

    private void documentOptions(ArchiveStore.Document document) {
        int position = docs.indexOf(document);
        List<DialogOption> actions = new java.util.ArrayList<>(List.of(
                option("فتح المستمسك", UiMark.VIEW, () -> showDocument(document)),
                option("تعديل القص والمعالجة", UiMark.EDIT, () -> choosePageToEdit(document)),
                option("إضافة وجه أو صفحة", UiMark.ADD, () -> chooseSource(document)),
                option("قياس البطاقة", UiMark.RULER, () -> editCardSize(document))));
        if (position > 0) actions.add(option("تحريك إلى الأعلى", UiMark.UP, () -> moveDocument(position, -1)));
        if (position < docs.size() - 1) actions.add(option("تحريك إلى الأسفل", UiMark.DOWN, () -> moveDocument(position, 1)));
        actions.add(option("حذف المستمسك", UiMark.DELETE, () -> confirmDelete(document)));
        showOptionMenu(document.title(), "إلغاء", actions, true);
    }

    private List<ArchiveStore.Document> orderedDocuments() {
        List<ArchiveStore.Document> documents = archive.documents();
        List<String> order = List.of(preferences().getString("document_order", "").split(","));
        java.util.Map<String, Integer> positions = new java.util.HashMap<>();
        for (int i = 0; i < order.size(); i++) positions.put(order.get(i), i);
        documents.sort(java.util.Comparator.comparingInt(document -> positions.getOrDefault(document.id(), Integer.MAX_VALUE)));
        return documents;
    }

    private void moveDocument(int position, int offset) {
        int target = position + offset;
        if (position < 0 || target < 0 || target >= docs.size() || busy) return;
        java.util.Collections.swap(docs, position, target);
        List<String> order = docs.stream().map(ArchiveStore.Document::id).collect(java.util.stream.Collectors.toList());
        preferences().edit().putString("document_order", String.join(",", order)).apply();
        showHome();
    }

    private List<ArchiveStore.Document> selectedDocuments() {
        return docs.stream().filter(document -> !unselected.contains(document.id()))
                .sorted(ArchiveStore.CAPTURE_ORDER)
                .collect(java.util.stream.Collectors.toList());
    }

    private void withSelected(String emptySelectionMessage, Consumer<List<ArchiveStore.Document>> action) {
        List<ArchiveStore.Document> selected = selectedDocuments();
        if (selected.isEmpty()) notifyUser(emptySelectionMessage);
        else action.accept(selected);
    }

    private void clearDocuments() {
        confirmAction("مسح جميع المستندات؟", uiText("سيُمسح تجهيز المستمسكات الحالي وأفراد العائلة."),
                "تبقى ملفات PDF في المستندات المحفوظة.", "مسح الجميع", true,
                () -> runJob("جارٍ مسح المستندات…", () -> {
                    for (ArchiveStore.Document document : docs) archive.delete(document);
                    return orderedDocuments();
                }, updated -> {
                    docs = updated;
                    unselected.clear();
                    thumbnails.evictAll();
                    preferences().edit().remove("family_members").remove("document_order").apply();
                    showHome();
                    notifyUser("تم مسح جميع المستندات");
                }, () -> {
                    docs = orderedDocuments();
                    showHome();
                    notifyUser("تعذّر مسح جميع المستندات. حاول مرة أخرى.");
                }));
    }

    private void showMenu() {
        if (drawerOverlay != null || screenHost == null) return;
        FrameLayout overlay = new FrameLayout(this);
        overlay.setBackgroundColor(0x99000000);
        overlay.setOnClickListener(view -> closeDrawer());
        overlay.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout panel = vertical();
        panel.setLayoutDirection(layoutDirection());
        LinearLayout heading = vertical();
        heading.setPadding(dp(18), dp(12), dp(18), dp(17));
        heading.setBackgroundColor(mix(ACCENT, PAPER, .16f));
        LinearLayout title = horizontal();
        title.setGravity(Gravity.CENTER_VERTICAL);
        TextView titleLabel = text("القائمة", 19, INK, true);
        titleLabel.setAccessibilityHeading(true);
        append(title, titleLabel, 0, 1);
        title.addView(iconButton(UiMark.CLOSE, "إغلاق القائمة", this::closeDrawer),
                new LinearLayout.LayoutParams(dp(40), dp(40)));
        heading.addView(title);
        LinearLayout brand = horizontal();
        brand.setGravity(Gravity.CENTER_VERTICAL);
        ImageView logo = launcherTile(LauncherIcon.selected(this));
        brand.addView(logo, new LinearLayout.LayoutParams(dp(58), dp(58)));
        append(brand, text("مستمسكاتي", 22, INK, true), 10, 1);
        append(heading, brand, 10);
        append(heading, text("تصوير المستمسكات وتجهيزها للطباعة", 14, MUTED, false), 9);
        panel.addView(heading);

        LinearLayout groups = vertical();
        groups.setPadding(dp(12), dp(12), dp(12), dp(16));
        panel.addView(groups);
        View home = drawerItem("الرئيسية", UiMark.STACK, 0, this::showHome);
        home.setBackground(bordered(PRIMARY, 13, mix(ACCENT, BORDER, .35f), false));
        home.setSelected(true);
        append(groups, home, 0);
        append(groups, drawerItem("المستندات المحفوظة", UiMark.ARCHIVE, saved.size(), this::showSaved), 4);
        append(groups, drawerItem("النسخ الاحتياطي", UiMark.LOCK, 0, this::showBackup), 4);

        View separator = new View(this);
        separator.setBackgroundColor(BORDER);
        LinearLayout.LayoutParams divider = new LinearLayout.LayoutParams(-1, dp(1));
        divider.setMargins(dp(4), dp(10), dp(4), dp(10));
        groups.addView(separator, divider);

        append(groups, drawerItem("المظهر", UiMark.SUN, 0, this::showAppearance), 0);
        append(groups, drawerItem("نوع الخط", UiMark.TYPE, 0, this::showFontSettings), 4);
        append(groups, drawerItem("أيقونة التطبيق", UiMark.GALLERY, 0, this::showLauncherIcons), 4);
        append(groups, drawerItem("الحماية", UiMark.SHIELD, 0, this::showSecurity), 4);
        append(groups, drawerItem("اللغة", UiMark.LANGUAGE, 0, this::showLanguage), 4);
        ScrollView content = new ScrollView(this);
        content.setFillViewport(true);
        content.setVerticalScrollBarEnabled(false);
        content.setClickable(true);
        content.setAccessibilityPaneTitle(uiText("القائمة"));
        GradientDrawable panelBackground = shape(PAPER, 0);
        float r = dp(27);
        panelBackground.setCornerRadii(english ? new float[]{0, 0, r, r, r, r, 0, 0}
                : new float[]{r, r, 0, 0, 0, 0, r, r});
        content.setBackground(panelBackground);
        content.setClipToOutline(true);
        content.addView(panel, new ScrollView.LayoutParams(-1, -2));
        int parentWidth = screenHost.getWidth();
        int drawerWidth = Math.min(dp(344), Math.round(parentWidth * .84f));
        overlay.addView(content, new FrameLayout.LayoutParams(drawerWidth, -1,
                (english ? Gravity.LEFT : Gravity.RIGHT) | Gravity.TOP));
        overlay.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            int width = Math.min(dp(344), Math.round((right - left) * .84f));
            if (content.getLayoutParams().width != width) {
                FrameLayout.LayoutParams layout = (FrameLayout.LayoutParams) content.getLayoutParams();
                layout.width = width;
                content.setLayoutParams(layout);
            }
        });
        overlay.setOnApplyWindowInsetsListener((view, insets) -> {
            Insets safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            heading.setPadding(dp(18) + safe.left, dp(12) + safe.top, dp(18) + safe.right, dp(17));
            groups.setPadding(dp(12) + safe.left, dp(12), dp(12) + safe.right, dp(16) + safe.bottom);
            return WindowInsets.CONSUMED;
        });
        root.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        drawerOverlay = overlay;
        screenHost.addView(overlay, new FrameLayout.LayoutParams(-1, -1));
        overlay.requestApplyInsets();
    }

    private void closeDrawer() {
        if (drawerOverlay == null) return;
        screenHost.removeView(drawerOverlay);
        drawerOverlay = null;
        root.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
    }

    private View drawerItem(String title, int mark, int count, Runnable action) {
        LinearLayout item = horizontal();
        item.setBackground(ripple(Color.TRANSPARENT, 14));
        item.setPaddingRelative(dp(10), dp(6), dp(10), dp(6));
        item.setMinimumHeight(dp(48));
        item.setGravity(Gravity.CENTER_VERTICAL);
        UiMark icon = new UiMark(this, mark, ACCENT);
        item.addView(icon, new LinearLayout.LayoutParams(dp(27), dp(27)));
        append(item, text(title, 16, INK, true), 8, 1);
        if (count > 0) {
            TextView badge = text(String.valueOf(count), 12, INK, true);
            badge.setGravity(Gravity.CENTER);
            badge.setBackground(shape(PRIMARY, 12));
            LinearLayout.LayoutParams badgeSize = new LinearLayout.LayoutParams(dp(28), dp(21));
            badgeSize.setMarginStart(dp(7));
            item.addView(badge, badgeSize);
        }
        item.setScreenReaderFocusable(true);
        item.setFocusable(true);
        item.setOnClickListener(view -> {
            if (busy) return;
            closeDrawer();
            action.run();
        });
        return item;
    }

    private ImageView launcherTile(LauncherIcon icon) {
        ImageView image = new ImageView(this);
        image.setImageResource(icon.tile(this));
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setBackground(shape(PRIMARY, 12));
        image.setClipToOutline(true);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return image;
    }

    private void showLauncherIcons() {
        LinearLayout body = vertical();
        Dialog dialog = bottomSheet("أيقونة التطبيق", "اختر الأيقونة التي تظهر على الشاشة الرئيسية.", body);
        LauncherIcon currentIcon = LauncherIcon.selected(this);
        LauncherIcon[] pending = {currentIcon};
        java.util.Map<LauncherIcon, LinearLayout> choices = new java.util.EnumMap<>(LauncherIcon.class);
        List<LauncherIcon> icons = List.of(LauncherIcon.values());
        LinearLayout row = null;
        for (int i = 0; i < icons.size(); i++) {
            LauncherIcon icon = icons.get(i);
            if (i % 3 == 0) {
                row = horizontal();
                append(body, row, i == 0 ? 0 : 8);
            }
            LinearLayout tile = vertical();
            tile.setPadding(dp(4), dp(8), dp(4), dp(6));
            tile.setGravity(Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            tile.setMinimumHeight(dp(108));
            tile.addView(launcherTile(icon), new LinearLayout.LayoutParams(dp(56), dp(56)));
            String number = java.text.NumberFormat.getIntegerInstance(english ? Locale.ENGLISH
                    : Locale.forLanguageTag("ar-IQ")).format(icon.number);
            TextView label = text(number + " · " + icon.label, 13, INK, true);
            label.setGravity(Gravity.CENTER);
            append(tile, label, 5);
            tile.setFocusable(true);
            tile.setScreenReaderFocusable(true);
            choices.put(icon, tile);
            styleLauncherChoice(tile, icon == currentIcon);
            tile.setOnClickListener(view -> {
                pending[0] = icon;
                choices.forEach((choice, control) -> styleLauncherChoice(control, choice == icon));
            });
            append(row, tile, i % 3 == 0 ? 0 : 7, 1);
        }
        int emptyColumns = (3 - icons.size() % 3) % 3;
        if (emptyColumns > 0) {
            LinearLayout.LayoutParams space = new LinearLayout.LayoutParams(0, 0, emptyColumns);
            space.setMarginStart(dp(7));
            row.addView(new View(this), space);
        }
        LinearLayout actions = horizontal();
        append(actions, button("إلغاء", PALE, INK, dialog::dismiss), 0, 1);
        append(actions, button("اعتماد الأيقونة", ACTION, ON_ACTION, () -> {
            try {
                if (pending[0] != currentIcon) pending[0].apply(this);
                dialog.dismiss();
                showHome();
                if (pending[0] != currentIcon) notifyUser("تم تغيير أيقونة التطبيق");
            } catch (RuntimeException failure) {
                android.util.Log.w("Mustamsakati", "Launcher icon could not be changed", failure);
                notifyUser("تعذّر تغيير أيقونة التطبيق.");
            }
        }), 8, 1.3f);
        append(body, actions, 12);
        dialog.show();
    }

    private void styleLauncherChoice(LinearLayout tile, boolean selected) {
        tile.setSelected(selected);
        tile.setBackground(bordered(selected ? PRIMARY : PALE, 14, selected ? ACCENT : BORDER, false));
    }

    private String uiText(String value) { return english ? UiLanguage.english(this, value) : value; }

    private String[] uiItems(String[] labels) {
        return java.util.Arrays.stream(labels).map(this::uiText).toArray(String[]::new);
    }

    private int layoutDirection() { return english ? View.LAYOUT_DIRECTION_LTR : View.LAYOUT_DIRECTION_RTL; }

    private void chooseType() {
        LinearLayout body = vertical();
        android.app.Dialog dialog = bottomSheet("إضافة مستمسك", "اختر نوع المستمسك", body);
        List<DocumentType> types = DocumentType.OPTIONS;
        for (int i = 0; i < types.size(); i += 3) {
            LinearLayout row = horizontal();
            for (int j = i; j < Math.min(i + 3, types.size()); j++) {
                DocumentType type = types.get(j);
                append(row, pictureTile(type.label(), type.mark(), false, () -> {
                    dialog.dismiss();
                    startCapture(type);
                }), j == i ? 0 : 8, 1);
            }
            append(body, row, 8);
        }
        dialog.show();
    }

    private void startCapture(DocumentType type) {
        showCaptureSources(type.captureTitle(0), () -> prepareCapture(type, "", null, true),
                () -> prepareCapture(type, "", null, false));
    }

    private void prepareCapture(DocumentType type, String member, String id, boolean takePhoto) {
        prepareCapture(type, member, id, -1, takePhoto);
    }

    private void prepareCapture(DocumentType type, String member, String id, int page, boolean takePhoto) {
        pendingType = type;
        pendingMember = member;
        destinationId = id;
        pendingPage = page;
        if (takePhoto) camera();
        else pickImage();
    }

    private void showCaptureSources(String title, Runnable takePhoto, Runnable fromGallery) {
        LinearLayout body = vertical();
        android.app.Dialog dialog = bottomSheet("مصدر الصورة", title, body);
        LinearLayout row = horizontal();
        append(row, pictureTile("التقاط صورة", UiMark.CAMERA, true, () -> { dialog.dismiss(); takePhoto.run(); }), 0, 1);
        append(row, pictureTile("اختيار من المعرض", UiMark.GALLERY, true, () -> { dialog.dismiss(); fromGallery.run(); }), 12, 1);
        append(body, row, 8);
        dialog.show();
    }

    private void showSaved() {
        screen = Screen.SAVED;
        startScreen();
        navigation("المستندات المحفوظة", iconButton(UiMark.BACK, "رجوع", this::showHome), null);
        LinearLayout body = scrollContent(scroll(root, true));
        TextView title = text("المستندات المحفوظة", 27, INK, true);
        title.setAccessibilityHeading(true);
        append(body, title, 14);
        append(body, text("معاينات PDF التي حفظتها من التطبيق", 14, MUTED, false), 4);
        EditText field = new EditText(this);
        field.setSingleLine(true);
        field.setTextSize(sp(15));
        field.setTypeface(regularFont);
        field.setTextColor(INK);
        field.setHintTextColor(MUTED);
        field.setHint(uiText("بحث بالاسم أو نوع المستمسك"));
        field.setContentDescription(uiText("البحث في المستندات المحفوظة"));
        field.setPadding(dp(15), dp(10), dp(15), dp(10));
        field.setBackgroundColor(Color.TRANSPARENT);
        field.setText(search);
        LinearLayout searchBox = horizontal();
        searchBox.setGravity(Gravity.CENTER_VERTICAL);
        searchBox.setPadding(dp(12), 0, 0, 0);
        searchBox.setMinimumHeight(dp(54));
        searchBox.setBackground(bordered(PAPER, 16, BORDER, false));
        searchBox.addView(new UiMark(this, UiMark.SEARCH, MUTED), new LinearLayout.LayoutParams(dp(24), dp(24)));
        append(searchBox, field, 0, 1);
        append(body, searchBox, 9);
        java.util.Set<String> categories = new java.util.LinkedHashSet<>();
        java.util.Set<String> members = new java.util.LinkedHashSet<>();
        for (SavedPdfStore.Entry entry : saved) {
            categories.addAll(entry.categories());
            members.addAll(entry.members());
        }
        if (!categories.contains(categoryFilter)) categoryFilter = "";
        if (!members.contains(memberFilter)) memberFilter = "";
        typeFilters = filterStrip(body);
        memberFilters = filterStrip(body);
        results = vertical();
        append(body, results, 8);
        updateSavedFilters(categories, members);
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) {
                search = value.toString();
                populateSaved();
            }
            @Override public void afterTextChanged(Editable value) {}
        });
        root.setFocusableInTouchMode(true);
        root.requestFocus();
    }

    private void updateSavedFilters(java.util.Set<String> categories, java.util.Set<String> members) {
        updateFilters(typeFilters, "كل المستمسكات", categories, categoryFilter, value -> {
            categoryFilter = value;
            updateSavedFilters(categories, members);
        });
        updateFilters(memberFilters, "كل الأفراد", members, memberFilter, value -> {
            memberFilter = value;
            updateSavedFilters(categories, members);
        });
        populateSaved();
    }

    private void populateSaved() {
        results.removeAllViews();
        String query = normalize(search);
        int found = 0;
        for (SavedPdfStore.Entry entry : saved) {
            if (!categoryFilter.isEmpty() && !entry.categories().contains(categoryFilter)) continue;
            if (!memberFilter.isEmpty() && !entry.members().contains(memberFilter)) continue;
            if (!normalize(entry.title() + " " + String.join(" ", entry.categories()) + " "
                    + String.join(" ", entry.members())).contains(query)) continue;
            found++;
            LinearLayout row = horizontal();
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), dp(12), dp(7), dp(12));
            row.setBackground(bordered(PAPER, 18, BORDER, false));
            UiMark mark = new UiMark(this, entry.protectedPdf() ? UiMark.LOCK : UiMark.PDF, DANGER);
            mark.setBackground(shape(DANGER_SURFACE, 12));
            row.addView(mark, new LinearLayout.LayoutParams(dp(49), dp(49)));
            LinearLayout details = vertical();
            TextView title = text(entry.title(), 16, INK, true);
            title.setMaxLines(2);
            title.setEllipsize(TextUtils.TruncateAt.END);
            details.addView(title);
            append(details, text(String.join("، ", entry.categories()), 14, MUTED, false), 3);
            if (!entry.members().isEmpty()) append(details, text("الأفراد  " + String.join("، ", entry.members()), 13, MUTED, false), 3);
            String date = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, Locale.forLanguageTag("ar-IQ"))
                    .format(new Date(entry.date()));
            append(details, text(date, 12, MUTED, false), 4);
            append(row, details, 11, 1);
            row.setOnClickListener(view -> openSaved(entry, 0));
            row.setFocusable(true);
            View more = iconButton(UiMark.MORE, "خيارات المستند " + entry.title(), () -> savedOptions(entry));
            row.addView(more, new LinearLayout.LayoutParams(dp(44), dp(48)));
            append(results, row, 8);
        }
        if (found == 0) {
            LinearLayout panel = vertical();
            panel.setPadding(dp(12), dp(19), dp(12), dp(19));
            panel.setGravity(Gravity.CENTER);
            panel.setBackground(bordered(PAPER, 20, BORDER, false));
            panel.addView(new UiMark(this, UiMark.ARCHIVE, ACCENT), new LinearLayout.LayoutParams(dp(45), dp(45)));
            TextView empty = text(saved.isEmpty() ? "بعد ما حفظت أي مستند" : "ماكو نتائج تطابق البحث.", 18, INK, true);
            empty.setGravity(Gravity.CENTER);
            append(panel, empty, 6);
            if (saved.isEmpty()) {
                TextView hint = text("تظهر الملفات هنا بعد حفظها من شاشة المعاينة.", 14, MUTED, false);
                hint.setGravity(Gravity.CENTER);
                append(panel, hint, 5);
            }
            append(results, panel, 8);
        }
    }

    private void showDocument(ArchiveStore.Document document) {
        screen = Screen.DETAILS;
        current = document;
        startScreen();
        header("المستمسك", "رجوع", this::showHome);
        LinearLayout body = scrollContent(scroll(root, true));
        append(body, text(document.title(), 27, INK, true), 7);
        append(body, text(document.category() + "  ·  " + document.pages().size() + " ص", 15, MUTED, false), 5);
        LinearLayout row = horizontal();
        append(row, button(DocumentType.forLabel(document.category()).twoSides() && document.pages().size() == 1 ? "إضافة الوجه الخلفي" : "إضافة صفحة", PRIMARY, INK, () -> chooseSource(document)), 0, 1);
        append(row, button("إخراج PDF", PRIMARY, INK, () -> choosePdf(List.of(document))), 8, 1);
        append(body, row, 16);
        append(body, text("الصفحات", 19, INK, true), 22);
        for (int index = 0; index < document.pages().size(); index++) {
            int page = index;
            append(body, button(pageLabel(document, page), PAPER, INK,
                    () -> openPage(document, page)), 7);
        }
        LinearLayout changes = horizontal();
        append(changes, button("تعديل الاسم والنوع", PALE, INK, () -> nameDialog(document)), 0, 1);
        append(changes, button("حذف المستمسك", PAPER, 0xFFF7A08F, () -> confirmDelete(document)), 8, 1);
        append(body, changes, 18);
    }

    private void editCardSize(ArchiveStore.Document document) {
        LinearLayout fields = vertical();
        EditText width = measurement(fields, "عرض البطاقة بالملم", document.cardSize().width());
        EditText height = measurement(fields, "ارتفاع البطاقة بالملم", document.cardSize().height());
        showDialogForm("قياس البطاقة الطبيعي", "ضع قياس البطاقة الحقيقي بالملّيمتر. يطبّق القياس نفسه على الوجهين.",
                fields, "حفظ", dialog -> {
            double w = readMeasurement(width), h = readMeasurement(height);
            if (!CardSize.valid(w, h)) {
                height.setError(uiText("العرض 10–132 ملم، الارتفاع 10–180 ملم"));
                return;
            }
            CardSize size = new CardSize(w, h);
            dialog.dismiss();
            runJob("جارٍ حفظ القياس…", () -> archive.resizeCard(document, size), result -> {
                docs = orderedDocuments();
                showHome();
            });
        });
    }

    private EditText measurement(LinearLayout fields, String label, double current) {
        append(fields, text(label, 14, MUTED, false), 4);
        EditText field = new EditText(this);
        field.setContentDescription(uiText(label));
        field.setInputType(android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
        field.setText(String.format(Locale.ROOT, "%.2f", current));
        styleDialogInput(field);
        append(fields, field, 0);
        return field;
    }

    private static double readMeasurement(EditText field) {
        String value = field.getText().toString().trim().replace('٫', '.').replace(',', '.');
        StringBuilder normal = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char character = value.charAt(i);
            int digit = Character.digit(character, 10);
            normal.append(digit == -1 ? character : (char) ('0' + digit));
        }
        try { return Double.parseDouble(normal.toString()); }
        catch (NumberFormatException invalid) { return Double.NaN; }
    }

    private void chooseSource(ArchiveStore.Document document) {
        DocumentType type = DocumentType.forLabel(document.category());
        showCaptureSources(type.captureTitle(document.pages().size()),
                () -> prepareCapture(type, document.member(), document.id(), true),
                () -> prepareCapture(type, document.member(), document.id(), false));
    }

    private void replaceSource(ArchiveStore.Document document, int page) {
        DocumentType type = DocumentType.forLabel(document.category());
        showCaptureSources(type.captureTitle(page),
                () -> prepareCapture(type, document.member(), document.id(), page, true),
                () -> prepareCapture(type, document.member(), document.id(), page, false));
    }

    private void choosePageToEdit(ArchiveStore.Document document) {
        if (document.pages().size() == 1) { editPageCrop(document, 0); return; }
        List<DialogOption> pages = new java.util.ArrayList<>();
        for (int i = 0; i < document.pages().size(); i++) {
            int page = i;
            pages.add(option(pageLabel(document, page), UiMark.EDIT, () -> editPageCrop(document, page)));
        }
        showOptionMenu(uiText("تعديل القص والمعالجة"), "إلغاء", pages);
    }

    private record SavedCrop(File source, PageEdit.Recipe recipe, Bitmap preview, Bitmap balancedPreview) {}

    private void editPageCrop(ArchiveStore.Document document, int index) {
        runJob("جارٍ تحميل الصورة للتحرير…", () -> {
            ArchiveStore.Editable saved = archive.editablePage(document, index);
            Bitmap original = ImagePipeline.decode(saved.source(), ImagePipeline.PREVIEW_EDGE);
            PageEdit.Recipe recipe = saved.recipe();
            Bitmap oriented = original;
            if (recipe != null && recipe.turns() != 0) {
                try { oriented = ImagePipeline.rotate(original, recipe.turns()); }
                finally { original.recycle(); }
            }
            Bitmap balanced = recipe != null && recipe.color() == ScanProcessing.ColorMode.BALANCED
                    ? ImagePipeline.balancedPreview(oriented, ImagePipeline.reviewCapture(oriented, recipe.crop()).balance()) : null;
            return new SavedCrop(saved.source(), recipe, oriented, balanced);
        }, loaded -> {
            destinationId = document.id();
            pendingPage = index;
            pendingType = DocumentType.forLabel(document.category());
            editingSavedPage = true;
            legacyCrop = loaded.recipe() == null;
            temporaryCropSource = false;
            cropSource = loaded.source();
            preview = loaded.preview();
            balancedPreview = loaded.balancedPreview();
            PageEdit.Recipe recipe = loaded.recipe();
            quarterTurns = recipe == null ? 0 : recipe.turns();
            filter = recipe == null ? ScanProcessing.ColorMode.ORIGINAL : recipe.color();
            autoColor = filter == ScanProcessing.ColorMode.BALANCED ? filter : ScanProcessing.ColorMode.ORIGINAL;
            processing = recipe == null ? ScanProcessing.OFF : recipe.settings();
            showCrop(new DocumentDetector.Result(recipe == null ? Quad.full() : recipe.crop(), 1));
        }, () -> notifyUser("تعذّر فتح الصورة للتحرير."), loaded -> {
            loaded.preview().recycle();
            if (loaded.balancedPreview() != null) loaded.balancedPreview().recycle();
        });
    }

    private String pageLabel(ArchiveStore.Document document, int index) {
        if (DocumentType.forLabel(document.category()).twoSides() && index < 2) {
            return index == 0 ? "عرض الوجه الأمامي" : "عرض الوجه الخلفي";
        }
        return "عرض الصفحة " + (index + 1);
    }

    private void openPage(ArchiveStore.Document document, int index) {
        runJob("جارٍ تحميل الصفحة…", () -> ImagePipeline.decode(document.pages().get(index), 1450), bitmap -> {
            screen = Screen.PAGE;
            current = document;
            startScreen();
            header(pageLabel(document, index), "رجوع", () -> showDocument(document));
            ImageView image = new ImageView(this);
            image.setBackground(shape(DARK, 14));
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            image.setImageBitmap(bitmap);
            image.setContentDescription(uiText("صورة الصفحة " + (index + 1)));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, 0, 1);
            params.topMargin = dp(8);
            root.addView(image, params);
            LinearLayout row = horizontal();
            if (index > 0) append(row, button("السابقة", PALE, INK, () -> openPage(document, index - 1)), 0, 1);
            if (index + 1 < document.pages().size()) {
                append(row, button("التالية", PRIMARY, INK, () -> openPage(document, index + 1)), 8, 1);
            }
            if (row.getChildCount() > 0) append(root, row, 9);
            append(root, button("تعديل القص والمعالجة", PRIMARY, INK, () -> editPageCrop(document, index)), 9);
            append(root, button("استبدال الصورة", PALE, INK, () -> replaceSource(document, index)), 6);
        });
    }

    private void pickImage() { pickImage(REQUEST_PHOTO); }

    private void pickImage(int request) {
        Intent gallery = new Intent(Intent.ACTION_PICK).setDataAndType(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "image/*");
        try {
            startActivityForResult(gallery, request);
        } catch (ActivityNotFoundException noGallery) {
            try {
                startActivityForResult(new Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*"), request);
            } catch (ActivityNotFoundException failure) {
                if (request == REQUEST_PHOTO) {
                    if (!retakingPhoto) resetCapture();
                    retakingPhoto = false;
                }
                else overlayDraft = null;
                notifyUser("الاستوديو أو منتقي الصور غير متاح على الجهاز.");
            }
        }
    }

    private void camera() {
        try {
            cameraOutput = new File(TransferProvider.folder(this, "capture"), UUID.randomUUID() + ".jpg");
            if (!cameraOutput.createNewFile()) throw new IOException("Capture file unavailable");
            ArchiveStore.Document existing = destinationDocument();
            float aspect = (float) cropAspect(true);
            String title = pendingType == null ? "التقاط صورة" : pendingType.captureTitle(capturePage(existing));
            Intent capture = new Intent(this, CameraCaptureActivity.class)
                    .putExtra(CameraCaptureActivity.OUTPUT, cameraOutput.getName())
                    .putExtra(CameraCaptureActivity.ASPECT, aspect)
                    .putExtra(CameraCaptureActivity.ACCENT, appearanceAccent().darkText)
                    .putExtra(CameraCaptureActivity.CARD, pendingType != null && pendingType.card())
                    .putExtra(CameraCaptureActivity.TITLE, title);
            startActivityForResult(capture, REQUEST_CAMERA);
        } catch (ActivityNotFoundException | IOException failure) {
            if (cameraOutput != null) cameraOutput.delete();
            cameraOutput = null;
            if (!retakingPhoto) resetCapture();
            retakingPhoto = false;
            notifyUser("الكاميرا غير متاحة. تقدر تختار صورة من الجهاز.");
        }
    }

    private double cropAspect(boolean fromCamera) {
        if (pendingType == null || !pendingType.card()) return fromCamera ? 210.0 / 297.0 : 0;
        ArchiveStore.Document existing = destinationDocument();
        CardSize size = existing == null ? CardSize.STANDARD : existing.cardSize();
        return size.width() / size.height();
    }

    private void replaceCropPhoto() {
        showCaptureSources("استبدال الصورة", () -> {
            retakingPhoto = true;
            camera();
        }, () -> {
            retakingPhoto = true;
            pickImage();
        });
    }

    private int capturePage(ArchiveStore.Document document) {
        return pendingPage >= 0 ? pendingPage : (document == null ? 0 : document.pages().size());
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (screen == Screen.LOCKED) {
            deferredActivityResult = () -> processActivityResult(request, result, data);
            return;
        }
        processActivityResult(request, result, data);
    }

    private void afterUnlock() {
        showHome();
        Runnable pending = deferredActivityResult;
        deferredActivityResult = null;
        if (pending != null) pending.run();
    }

    private void processActivityResult(int request, int result, Intent data) {
        if (request == REQUEST_PHOTO) {
            boolean keepCrop = retakingPhoto && cropSource != null;
            retakingPhoto = false;
            if (result == RESULT_OK && data != null && data.getData() != null) openCrop(data.getData(), null, keepCrop);
            else {
                if (!keepCrop) resetCapture();
                if (result == RESULT_OK) notifyUser("تعذر اختيار الصورة، حاول مرة أخرى");
            }
        } else if (request == REQUEST_CAMERA) {
            File file = cameraOutput;
            cameraOutput = null;
            boolean keepCrop = retakingPhoto && cropSource != null;
            retakingPhoto = false;
            if (result == CameraCaptureActivity.CHOOSE_GALLERY) {
                if (file != null) file.delete();
                retakingPhoto = keepCrop;
                pickImage();
            } else if (result == RESULT_OK && file != null && file.length() > 0) {
                openCrop(null, file, keepCrop);
            } else {
                if (file != null) file.delete();
                if (!keepCrop) resetCapture();
                if (result == RESULT_OK) notifyUser("الكاميرا لم تحفظ الصورة. جرّب الالتقاط مرة ثانية.");
            }
        } else if (request == REQUEST_OVERLAY_PHOTO) {
            if (result == RESULT_OK && data != null && data.getData() != null) receiveOverlayPhoto(data.getData());
            else overlayDraft = null;
        } else if (request == REQUEST_BACKUP_SAVE || request == REQUEST_BACKUP_LOAD) {
            if (result == RESULT_OK && data != null && data.getData() != null) handleBackupUri(request, data.getData());
            else if (request == REQUEST_BACKUP_SAVE && pendingBackup != null) { pendingBackup.delete(); pendingBackup = null; }
        } else if (request == REQUEST_EXPORT) {
            File pdf = pendingPdf;
            pendingPdf = null;
            if (pdf != null && result == RESULT_OK && data != null && data.getData() != null) {
                Uri uri = data.getData();
                runJob("جارٍ حفظ PDF…", () -> {
                    try (InputStream source = new FileInputStream(pdf);
                         OutputStream target = getContentResolver().openOutputStream(uri, "w")) {
                        if (target == null) throw new IOException("Export destination unavailable");
                        copy(source, target);
                    }
                    return null;
                }, value -> notifyUser("تم حفظ PDF."));
            }
        }
    }

    private record Loaded(File source, Bitmap preview, DocumentDetector.Result result,
                          ImagePipeline.CaptureReview review, Bitmap balancedPreview) {}

    private void openCrop(Uri uri, File captured) {
        openCrop(uri, captured, false);
    }

    private void openCrop(Uri uri, File captured, boolean keepCrop) {
        boolean fromCamera = captured != null;
        boolean automatic = preferences().getBoolean("scan_auto", true);
        double aspect = cropAspect(fromCamera);
        runJob("جاري تحديد حواف المستمسك...", () -> {
            File source = captured == null ? new File(TransferProvider.folder(this, "capture"),
                    UUID.randomUUID() + ".jpg") : captured;
            try {
                if (uri != null) copyUri(uri, source);
                if (source.length() == 0 || source.length() > MAX_INPUT_BYTES) throw new IOException("Invalid image file");
                Bitmap bitmap = ImagePipeline.decode(source, ImagePipeline.PREVIEW_EDGE);
                long start = SystemClock.elapsedRealtime();
                DocumentDetector.Result detected = ImagePipeline.detect(bitmap, aspect, fromCamera);
                android.util.Log.d("Mustamsakati", "edge_detection_ms=" + (SystemClock.elapsedRealtime() - start));
                ImagePipeline.CaptureReview review = fromCamera ? ImagePipeline.reviewCapture(bitmap, detected.quad()) : null;
                Bitmap proof = automatic && review != null && review.blueCast()
                        ? ImagePipeline.balancedPreview(bitmap, review.balance()) : null;
                return new Loaded(source, bitmap, detected, review, proof);
            } catch (Exception | OutOfMemoryError failure) {
                source.delete();
                throw failure;
            }
        }, loaded -> {
            File previous = cropSource;
            if (temporaryCropSource && previous != null && !previous.equals(loaded.source)) worker.execute(previous::delete);
            cropSource = loaded.source;
            temporaryCropSource = true;
            editingSavedPage = false;
            legacyCrop = false;
            preview = loaded.preview;
            balancedPreview = loaded.balancedPreview;
            quarterTurns = 0;
            cropFromCamera = fromCamera;
            softCapture = loaded.review != null && loaded.review.softDetails();
            autoColor = loaded.review != null && loaded.review.blueCast() ? ScanProcessing.ColorMode.BALANCED : ScanProcessing.ColorMode.ORIGINAL;
            filter = automatic ? autoColor : ScanProcessing.ColorMode.ORIGINAL;
            processing = automatic ? ScanProcessing.AUTO : ScanProcessing.OFF;
            showCrop(loaded.result);
        }, () -> {
            if (!keepCrop) resetCapture();
            notifyUser(uri != null ? "تعذر اختيار الصورة، حاول مرة أخرى" : "تعذّر فتح الصورة الملتقطة. حاول مرة أخرى.");
        }, loaded -> {
            loaded.source().delete();
            loaded.preview().recycle();
            if (loaded.balancedPreview() != null) loaded.balancedPreview().recycle();
        });
    }

    private static void copy(InputStream source, OutputStream target) throws IOException {
        byte[] buffer = new byte[64 * 1024];
        for (int count; (count = source.read(buffer)) != -1; ) target.write(buffer, 0, count);
    }

    private void copyUri(Uri uri, File destination) throws IOException {
        try (InputStream source = getContentResolver().openInputStream(uri);
             OutputStream target = new FileOutputStream(destination)) {
            if (source == null) throw new IOException("Image unavailable");
            byte[] buffer = new byte[64 * 1024];
            long size = 0;
            for (int count; (count = source.read(buffer)) != -1; ) {
                size += count;
                if (size > MAX_INPUT_BYTES) throw new IOException("Image file too large");
                target.write(buffer, 0, count);
            }
        }
    }

    private void showCrop(DocumentDetector.Result result) {
        screen = Screen.CROP;
        startScreen();
        navigation("ضبط المستمسك", iconButton(UiMark.BACK, "إلغاء", this::discardCrop), null);
        TextView title = text("ضبط الحواف", 28, INK, true);
        title.setAccessibilityHeading(true);
        append(root, title, 15);
        if (pendingType != null) {
            ArchiveStore.Document target = destinationDocument();
            append(root, text(pendingType.captureTitle(capturePage(target)), 14, MUTED, false), 2);
        }
        String instructions = legacyCrop ? "يمكن تعديل الحدود داخل الصورة المحفوظة سابقًا."
                : editingSavedPage ? "اسحب الزوايا أو الأضلاع لتعديل حدود القص." : resultText(result);
        cropStatus = text(instructions, 14, MUTED, false);
        styleCropNotice(result.weakEdge() >= 0 || !result.detected());
        append(root, cropStatus, 10);
        if (cropFromCamera && softCapture) append(root, text("التفاصيل غير حادة. جرّب إعادة التصوير بعد تثبيت الهاتف.", 14, WARNING, true), 5);
        initialCrop = result.quad();
        initialWeakEdge = result.weakEdge();
        cropView = new CropView(this, preview, initialCrop, appearanceAccent().darkText);
        cropView.setWeakEdge(initialWeakEdge);
        cropView.changeFilter(filter);
        cropView.setBalancedPreview(balancedPreview);
        cropView.setBackground(shape(DARK, 20));
        cropView.setClipToOutline(true);
        LinearLayout.LayoutParams cropSize = new LinearLayout.LayoutParams(-1, 0, 1);
        cropSize.topMargin = dp(10);
        cropSize.bottomMargin = dp(9);
        root.addView(cropView, cropSize);
        LinearLayout tools = horizontal();
        append(tools, cropTool("تحديد تلقائي", UiMark.SCAN, false, this::redetect), 0, 1);
        append(tools, cropTool("تدوير", UiMark.RESTORE, false, this::cropAdjustments), 6, 1);
        append(tools, cropTool("المعالجة", UiMark.TUNE, true, this::chooseTreatment), 6, 1);
        root.addView(tools);
        String saveLabel = editingSavedPage ? "حفظ تعديل الصورة" : pendingPage >= 0 ? "قص واستبدال الصورة" : "قص وحفظ الصفحة";
        LinearLayout actions = horizontal();
        append(actions, cropTool("استبدال الصورة", UiMark.CAMERA, false, this::replaceCropPhoto), 0, 1);
        append(actions, decoratedButton(saveLabel, UiMark.CHECK, ACTION, ON_ACTION, () -> {
            ArchiveStore.Document document = destinationDocument();
            if (document != null) finishCrop(document, document.title(), document.category());
            else if (pendingType == null) nameDialog(null);
            else finishCrop(null, pendingMember.isEmpty() ? pendingType.label() : pendingType.label() + " — " + pendingMember,
                    pendingType.label());
        }), 8, 1.35f);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        append(root, actions, 8);
    }

    private void styleCropNotice(boolean review) {
        cropStatus.setTextColor(review ? WARNING : MUTED);
        cropStatus.setBackground(shape(review ? WARNING_SURFACE : PAPER, 14));
        cropStatus.setPadding(dp(11), dp(8), dp(11), dp(8));
    }

    private View cropTool(String title, int mark, boolean accent, Runnable action) {
        LinearLayout tool = decoratedButton(title, mark, accent ? PRIMARY : PALE, accent ? ACCENT : INK, action);
        tool.setMinimumHeight(dp(46));
        tool.setPadding(dp(3), dp(5), dp(3), dp(5));
        tool.setBackground(bordered(accent ? PRIMARY : PALE, 14, BORDER, false));
        ((TextView) tool.getChildAt(1)).setTextSize(sp(12));
        tool.setScreenReaderFocusable(true);
        return tool;
    }

    private String resultText(DocumentDetector.Result result) {
        if (result.weakEdge() >= 0) return "راجع الضلع المميّز باللون الكهرماني واسحبه لضبط القص.";
        return result.detected() ? "تم اقتراح الحدود. اسحب الزوايا أو منتصف الضلع لتعديلها."
                : "لم يتم التعرف على الحواف تلقائياً. اسحب الزوايا الأربع إلى أطراف المستمسك.";
    }

    private void redetect() {
        Bitmap bitmap = preview;
        double aspect = cropAspect(cropFromCamera);
        boolean guided = cropFromCamera;
        runJob("جاري تحديد حواف المستمسك...", () -> ImagePipeline.detect(bitmap, aspect, guided), result -> {
            if (result.detected() || result.weakEdge() >= 0) {
                initialCrop = result.quad();
                initialWeakEdge = result.weakEdge();
                cropView.update(bitmap, initialCrop);
                cropView.setWeakEdge(initialWeakEdge);
            }
            cropStatus.setText(uiText(resultText(result)));
            styleCropNotice(result.weakEdge() >= 0 || !result.detected());
        });
    }

    private void cropAdjustments() {
        showOptionMenu(uiText("تدوير"), "إلغاء", List.of(
                option("تدوير لليمين", UiMark.NONE, () -> rotate(1)),
                option("تدوير لليسار", UiMark.NONE, () -> rotate(3)),
                option("إعادة الضبط", UiMark.RESTORE, () -> {
                    cropView.update(preview, initialCrop);
                    cropView.setWeakEdge(initialWeakEdge);
                })));
    }

    private void rotate(int turns) {
        Bitmap bitmap = preview;
        Bitmap proof = balancedPreview;
        Quad rotation = cropView.quad();
        Quad reset = initialCrop;
        for (int i = 0; i < turns; i++) {
            rotation = rotation.clockwise();
            reset = reset.clockwise();
        }
        Quad rotated = rotation;
        Quad rotatedReset = reset;
        runJob("جارٍ تدوير الصورة…", () -> new RotatedPreview(ImagePipeline.rotate(bitmap, turns),
                proof == null ? null : ImagePipeline.rotate(proof, turns)), turned -> {
            preview = turned.original();
            balancedPreview = turned.balanced();
            quarterTurns = (quarterTurns + turns) % 4;
            initialCrop = rotatedReset;
            if (initialWeakEdge >= 0) initialWeakEdge = (initialWeakEdge + turns) % 4;
            cropView.update(preview, rotated);
            cropView.setBalancedPreview(balancedPreview);
            cropView.setWeakEdge(initialWeakEdge);
        });
    }

    private record RotatedPreview(Bitmap original, Bitmap balanced) {}

    private void chooseTreatment() {
        Bitmap image = preview;
        Quad bounds = cropView.quad();
        runJob("جارٍ تجهيز المعاينة…", () -> ImagePipeline.previewCrop(image, bounds), this::showTreatment,
                () -> notifyUser("تعذّر تجهيز معاينة المعالجة."), Bitmap::recycle);
    }

    private void showTreatment(Bitmap plain) { new TreatmentPanel(plain).show(); }

    private final class TreatmentPanel {
        private final Bitmap plain;
        private final LinearLayout body = vertical();
        private final Dialog dialog = fullScreenDialog(body);
        private final ImageView sample = new ImageView(MainActivity.this);
        private final TextView previewStatus = text("معاينة بعد القص", 13, MUTED, false);
        private final android.widget.SeekBar[] strengths = new android.widget.SeekBar[4];
        private final TextView[] colorChoices = new TextView[ScanProcessing.ColorMode.values().length];
        private final android.widget.Switch automatic = new android.widget.Switch(MainActivity.this);
        private final Runnable redraw = this::renderPreview;
        private final TextView before = button("قبل المعالجة", PALE, INK, () -> selectPreview(true));
        private final TextView after = button("بعد المعالجة", PALE, INK, () -> selectPreview(false));
        private ScanProcessing.ColorMode color = filter;
        private boolean original;
        private volatile int request;
        private volatile boolean closed;

        TreatmentPanel(Bitmap plain) { this.plain = plain; }

        void show() {
            appendDialogHeading(body, "المعالجة", dialog::dismiss);
            sample.setScaleType(ImageView.ScaleType.FIT_CENTER);
            sample.setBackground(bordered(PAPER, 20, BORDER, false));
            sample.setClipToOutline(true);
            sample.setContentDescription(uiText("معاينة بعد القص"));
            sample.setImageBitmap(plain);
            int windowHeight = getResources().getDisplayMetrics().heightPixels;
            int sampleHeight = Math.min(dp(184), windowHeight / 5);
            LinearLayout.LayoutParams imageSize = new LinearLayout.LayoutParams(-1, sampleHeight);
            imageSize.topMargin = dp(12);
            body.addView(sample, imageSize);
            append(body, previewStatus, 4);
            LinearLayout compare = horizontal();
            append(compare, before, 0, 1);
            append(compare, after, 6, 1);
            append(body, compare, 6);

            LinearLayout presets = horizontal();
            append(presets, button("تلقائي خفيف", PALE, ACCENT, () -> setPreset(ScanProcessing.AUTO)), 0, 1);
            append(presets, button("إيقاف الكل", PALE, INK, () -> setPreset(ScanProcessing.OFF)), 6, 1);
            ScrollView scroller = new ScrollView(MainActivity.this);
            scroller.setNestedScrollingEnabled(true);
            scroller.setVerticalScrollBarEnabled(true);
            LinearLayout controls = scrollContent(scroller);
            append(controls, text("لون الصورة", 16, INK, true), 7);
            LinearLayout colors = null;
            for (ScanProcessing.ColorMode candidate : ScanProcessing.ColorMode.values()) {
                if (candidate.ordinal() % 2 == 0) {
                    colors = horizontal();
                    append(controls, colors, 5);
                }
                TextView choice = button(candidate.label, PALE, INK, () -> {
                    color = candidate;
                    refreshColors();
                    selectPreview(false);
                });
                colorChoices[candidate.ordinal()] = choice;
                append(colors, choice, candidate.ordinal() % 2 == 0 ? 0 : 6, 1);
            }
            refreshColors();
            append(controls, slider(0, "تحسين السكنر", processing.scanner()), 12);
            append(controls, slider(1, "تقليل الظلال", processing.shadows()), 5);
            append(controls, slider(2, "تقليل الغشاوة", processing.haze()), 5);
            append(controls, slider(3, "تخفيف البقع الصغيرة", processing.spots()), 5);
            automatic.setText(uiText("المعالجة التلقائية للصور الجديدة"));
            automatic.setTextColor(INK);
            automatic.setTypeface(regularFont);
            automatic.setTextSize(sp(14));
            automatic.setChecked(preferences().getBoolean("scan_auto", true));
            tintSwitch(automatic);
            append(controls, automatic, 10);
            append(controls, presets, 6);
            LinearLayout.LayoutParams panelSize = new LinearLayout.LayoutParams(-1, 0, 1);
            panelSize.topMargin = dp(7);
            body.addView(scroller, panelSize);

            append(body, button("تطبيق على الصورة", ACTION, ON_ACTION, () -> {
                processing = currentSettings();
                filter = color;
                cropView.changeFilter(color);
                preferences().edit().putBoolean("scan_auto", automatic.isChecked()).apply();
                dialog.dismiss();
                if (color == ScanProcessing.ColorMode.BALANCED && balancedPreview == null) refreshBalancePreview();
            }), 9);
            dialog.setOnDismissListener(unused -> {
                closed = true;
                request++;
                ui.removeCallbacks(redraw);
                sample.setImageDrawable(null);
                if (!worker.isShutdown()) worker.execute(plain::recycle);
            });
            dialog.show();
            selectPreview(false);
        }

        private LinearLayout slider(int index, String label, int percent) {
            LinearLayout row = vertical();
            LinearLayout names = horizontal();
            append(names, text(label, 14, INK, true), 0, 1);
            TextView value = text(percent + "%", 13, MUTED, false);
            names.addView(value);
            append(row, names, 0);
            android.widget.SeekBar bar = new android.widget.SeekBar(MainActivity.this);
            strengths[index] = bar;
            bar.setMax(100);
            bar.setProgress(percent);
            bar.setMinimumHeight(dp(36));
            bar.setContentDescription(uiText(label));
            bar.setProgressTintList(ColorStateList.valueOf(ACCENT));
            bar.setThumbTintList(ColorStateList.valueOf(ACCENT));
            bar.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(android.widget.SeekBar seek, int progress, boolean fromUser) {
                    value.setText(progress + "%");
                    if (fromUser) selectPreview(false);
                }
                @Override public void onStartTrackingTouch(android.widget.SeekBar seek) {}
                @Override public void onStopTrackingTouch(android.widget.SeekBar seek) {}
            });
            append(row, bar, 0);
            return row;
        }

        private ScanProcessing.Settings currentSettings() {
            return new ScanProcessing.Settings(strengths[0].getProgress(), strengths[1].getProgress(),
                    strengths[2].getProgress(), strengths[3].getProgress());
        }

        private void setPreset(ScanProcessing.Settings preset) {
            strengths[0].setProgress(preset.scanner());
            strengths[1].setProgress(preset.shadows());
            strengths[2].setProgress(preset.haze());
            strengths[3].setProgress(preset.spots());
            color = preset.equals(ScanProcessing.AUTO) ? autoColor : ScanProcessing.ColorMode.ORIGINAL;
            refreshColors();
            selectPreview(false);
        }

        private void refreshColors() {
            for (ScanProcessing.ColorMode candidate : ScanProcessing.ColorMode.values()) {
                TextView choice = colorChoices[candidate.ordinal()];
                choice.setSelected(candidate == color);
                choice.setTextColor(candidate == color ? ACCENT : INK);
                choice.setBackground(ripple(candidate == color ? PRIMARY : PALE, 12));
            }
        }

        private void selectPreview(boolean showOriginal) {
            if (closed) return;
            original = showOriginal;
            before.setSelected(original);
            before.setBackground(ripple(original ? PRIMARY : PALE, 12));
            after.setSelected(!original);
            after.setBackground(ripple(original ? PALE : PRIMARY, 12));
            ui.removeCallbacks(redraw);
            request++;
            if (original || color == ScanProcessing.ColorMode.ORIGINAL && !currentSettings().enabled()) {
                sample.setImageBitmap(plain);
                previewStatus.setText(uiText("معاينة بعد القص"));
            } else {
                previewStatus.setText(uiText("جارٍ تحديث المعاينة…"));
                ui.postDelayed(redraw, 115);
            }
        }

        private void renderPreview() {
            int generation = request;
            ScanProcessing.Settings settings = currentSettings();
            ScanProcessing.ColorMode mode = color;
            worker.execute(() -> {
                if (closed || request != generation) return;
                try {
                    Bitmap rendered = ImagePipeline.previewProcessing(plain, mode, settings);
                    runOnUiThread(() -> {
                        if (closed || request != generation || isDestroyed()) rendered.recycle();
                        else {
                            sample.setImageBitmap(rendered);
                            previewStatus.setText(uiText("معاينة بعد القص"));
                        }
                    });
                } catch (RuntimeException | OutOfMemoryError failure) {
                    runOnUiThread(() -> {
                        if (!closed && request == generation && !isDestroyed()) {
                            sample.setImageBitmap(plain);
                            previewStatus.setText(uiText("تعذّر تجهيز معاينة المعالجة."));
                        }
                    });
                }
            });
        }
    }

    private void refreshBalancePreview() {
        Bitmap original = preview;
        Quad bounds = cropView.quad();
        runJob("جارٍ تحديث المعاينة…", () -> ImagePipeline.balancedPreview(original,
                ImagePipeline.reviewCapture(original, bounds).balance()), proof -> {
            balancedPreview = proof;
            cropView.setBalancedPreview(proof);
        });
    }

    private ArchiveStore.Document destinationDocument() {
        if (destinationId != null) for (ArchiveStore.Document document : docs) {
            if (destinationId.equals(document.id())) return document;
        }
        return null;
    }

    private void nameDialog(ArchiveStore.Document rename) {
        LinearLayout fields = vertical();
        EditText title = new EditText(this);
        title.setSingleLine();
        title.setHint(uiText("اسم المستمسك"));
        title.setFilters(new InputFilter[]{new InputFilter.LengthFilter(120)});
        styleDialogInput(title);
        append(fields, title, 0);
        if (rename != null) title.setText(rename.title());
        android.widget.Spinner categories = new android.widget.Spinner(this);
        String[] options = DocumentType.labels(rename == null ? null : rename.category());
        android.widget.ArrayAdapter<String> adapter = new android.widget.ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item, uiItems(options)) {
            @Override public View getView(int position, View view, android.view.ViewGroup parent) {
                return categoryLabel(position);
            }
            @Override public View getDropDownView(int position, View view, android.view.ViewGroup parent) {
                return categoryLabel(position);
            }
            private View categoryLabel(int position) {
                TextView label = text(options[position], 15, INK, false);
                label.setMinHeight(dp(48));
                label.setPaddingRelative(dp(12), dp(8), dp(8), dp(8));
                label.setBackgroundColor(PALE);
                return label;
            }
        };
        categories.setAdapter(adapter);
        categories.setContentDescription(uiText("نوع المستمسك"));
        if (rename != null) categories.setSelection(Math.max(0, java.util.Arrays.asList(options).indexOf(rename.category())));
        append(fields, categories, 8);
        showDialogForm(rename == null ? "حفظ المستمسك" : "تعديل المستمسك", null, fields, "حفظ", dialog -> {
            String name = title.getText().toString().trim();
            if (name.isEmpty()) { title.setError(uiText("أدخل اسم المستمسك")); return; }
            String category = options[categories.getSelectedItemPosition()];
            dialog.dismiss();
            if (rename == null) finishCrop(null, name, category);
            else runJob("جارٍ حفظ التعديل…", () -> archive.rename(rename, name, category), this::refreshDocument);
        });
    }

    private void finishCrop(ArchiveStore.Document document, String title, String category) {
        File source = cropSource;
        PageEdit.Recipe recipe = new PageEdit.Recipe(cropView.quad(), quarterTurns, filter, processing);
        String member = document == null ? pendingMember : document.member();
        int page = pendingPage;
        boolean returnToImage = editingSavedPage;
        runJob("جارٍ قص الصورة وحفظها…", () -> {
            long start = SystemClock.elapsedRealtime();
            Bitmap bitmap = ImagePipeline.render(source, recipe);
            try {
                ArchiveStore.Document item = archive.savePage(document == null ? null : document.id(), title, category,
                        member, page, bitmap, source, recipe);
                android.util.Log.d("Mustamsakati", "crop_and_save_ms=" + (SystemClock.elapsedRealtime() - start));
                return item;
            } finally {
                bitmap.recycle();
            }
        }, saved -> {
            clearCrop();
            docs = orderedDocuments();
            if (returnToImage) { openPage(saved, page); return; }
            showHome();
            if (document == null && needsBack(saved)) showBackSidePrompt(saved);
        });
    }

    private void showBackSidePrompt(ArchiveStore.Document document) {
        LinearLayout body = vertical();
        Dialog dialog = bottomSheet("تم حفظ الوجه الأمامي", "أكمل الوجه الخلفي ليظهر الوجهان معًا على الورقة.", body);
        Runnable add = () -> { dialog.dismiss(); chooseSource(document); };
        LinearLayout pair = horizontal();
        ImageView front = new ImageView(this);
        front.setScaleType(ImageView.ScaleType.FIT_CENTER);
        front.setContentDescription(uiText("الوجه الأمامي"));
        front.setBackground(bordered(BACKGROUND, 12, BORDER, false));
        front.setClipToOutline(true);
        loadThumbnail(document.pages().get(0), front);
        View back = pictureTile("الوجه الخلفي", UiMark.CAMERA, false, add);
        append(pair, front, 0, 1);
        front.getLayoutParams().height = dp(94);
        append(pair, back, 10, 1);
        append(body, pair, 0);
        append(body, button("أضف الوجه الخلفي", ACTION, ON_ACTION, add), 16);
        append(body, button("لاحقًا", PALE, INK, dialog::dismiss), 8);
        dialog.show();
    }

    private void refreshDocument(ArchiveStore.Document document) {
        docs = orderedDocuments();
        showDocument(document);
    }

    private void discardCrop() {
        if (busy) return;
        ArchiveStore.Document target = destinationDocument();
        int samePage = editingSavedPage ? pendingPage : -1;
        clearCrop();
        if (target == null) showHome();
        else if (samePage >= 0) openPage(target, samePage);
        else showDocument(target);
    }

    private void clearCrop() {
        File previous = cropSource;
        if (previous != null && temporaryCropSource) worker.execute(previous::delete);
        temporaryCropSource = false;
        editingSavedPage = false;
        legacyCrop = false;
        cropFromCamera = false;
        softCapture = false;
        cropSource = null;
        preview = null;
        balancedPreview = null;
        cropView = null;
        initialCrop = null;
        resetCapture();
    }

    private void resetCapture() {
        destinationId = null;
        pendingType = null;
        pendingMember = "";
        pendingPage = -1;
    }

    private void confirmDelete(ArchiveStore.Document document) {
        confirmAction("حذف المستمسك", uiText("سيُحذف المستمسك وصفحاته من الأرشيف المحلي."), document.title(), "حذف", true,
                () -> runJob("جارٍ حذف المستمسك…", () -> {
                    archive.delete(document);
                    return orderedDocuments();
                }, updated -> {
                    docs = updated;
                    unselected.remove(document.id());
                    showHome();
                }));
    }

    private void choosePdf(List<ArchiveStore.Document> documents) {
        showOptionMenu(uiText("تنسيق PDF"), "إلغاء", List.of(
                option("حسب نوع المستمسك", UiMark.STACK, () -> generatePdf(documents, PdfExport.Layout.MIXED)),
                option("A4 • صورة واحدة في كل ورقة", UiMark.PDF, () -> generatePdf(documents, PdfExport.Layout.A4)),
                option("بطاقات متجاورة بالقياس الطبيعي", UiMark.NONE, () -> generatePdf(documents, PdfExport.Layout.CARD))));
    }

    private record GeneratedPdf(File temporary, SavedPdfStore.Entry entry, PdfExport.PageInfo pages) {}

    private void generatePdf(List<ArchiveStore.Document> documents, PdfExport.Layout layout) {
        generatePdf(documents, layout, List.of(), null, output -> offerPdf(output.temporary, output.entry.title(), true));
    }

    private void startPrinting(List<ArchiveStore.Document> documents) { startPrinting(documents, List.of()); }

    private boolean needsBack(ArchiveStore.Document document) {
        return DocumentType.forLabel(document.category()).twoSides() && document.pages().size() == 1;
    }

    private void startPrinting(List<ArchiveStore.Document> documents, List<PdfExport.Mark> marks) {
        List<DialogOption> incomplete = new java.util.ArrayList<>();
        for (ArchiveStore.Document document : documents) {
            if (needsBack(document)) incomplete.add(new DialogOption(uiText("أضف الوجه الخلفي") + " · " + document.title(),
                    UiMark.CAMERA, () -> chooseSource(document)));
        }
        if (incomplete.isEmpty()) { sendToPrinter(documents, marks); return; }
        incomplete.add(option("متابعة الطباعة", UiMark.PRINT, () -> sendToPrinter(documents, marks)));
        showOptionMenu(uiText("بطاقات ينقصها الوجه الخلفي"), "إلغاء", incomplete);
    }

    private void sendToPrinter(List<ArchiveStore.Document> documents, List<PdfExport.Mark> marks) {
        generatePdf(documents, PdfExport.Layout.MIXED, marks, null, output -> {
            android.print.PrintManager manager = getSystemService(android.print.PrintManager.class);
            if (manager == null) { offerPdf(output.temporary, output.entry.title(), true); return; }
            notifyUser("للطباعة بالقياس الطبيعي، اختر الحجم الفعلي 100٪.");
            android.print.PrintAttributes.MediaSize a4 = android.print.PrintAttributes.MediaSize.ISO_A4;
            manager.print(output.entry.title(),
                    new PdfPrintAdapter(output.temporary, output.entry.title(), output.pages.count()),
                    new android.print.PrintAttributes.Builder().setMediaSize(output.pages.landscape() ? a4.asLandscape() : a4).build());
        });
    }

    private static final class WorkingPdf {
        List<ArchiveStore.Document> documents;
        final List<PdfExport.Mark> marks = new java.util.ArrayList<>();
        List<PdfExport.Sheet> sheets = List.of();
        WorkingPdf(List<ArchiveStore.Document> documents) { this.documents = List.copyOf(documents); }
    }

    private record BuiltPreview(List<PdfExport.Sheet> sheets, List<PdfExport.Mark> marks, int index, PdfPage page) {}

    private void previewPdf(List<ArchiveStore.Document> documents) {
        prepareWorking(new WorkingPdf(documents), 0);
    }

    private void prepareWorking(WorkingPdf draft, int page) {
        prepareWorking(draft, page, draft.documents);
    }

    private void prepareWorking(WorkingPdf draft, int page, List<ArchiveStore.Document> order) {
        List<ArchiveStore.Document> selection = List.copyOf(order);
        List<PdfExport.Mark> marks = List.copyOf(draft.marks);
        runJob("جارٍ تجهيز المعاينة…", () -> {
            List<PdfExport.Sheet> sheets = PdfExport.plan(selection, PdfExport.Layout.MIXED);
            if (sheets.isEmpty()) throw new IOException("No preview pages");
            List<PdfExport.Mark> retained = marks.stream().map(mark -> mark.page() < sheets.size() ? mark
                    : new PdfExport.Mark(sheets.size() - 1, mark.x(), mark.y(), mark.ink(), mark.photo()))
                    .collect(java.util.stream.Collectors.toList());
            int index = Math.min(page, sheets.size() - 1);
            Bitmap image = SheetPreview.render(sheets.get(index), index, retained);
            return new BuiltPreview(sheets, retained, index, new PdfPage(image, sheets.size()));
        }, built -> {
            draft.sheets = built.sheets();
            draft.documents = selection;
            draft.marks.clear();
            draft.marks.addAll(built.marks());
            displayWorkingPage(draft, built.index(), null, built.page());
        }, this::previewError, abandoned -> abandoned.page().image().recycle());
    }

    private void showWorkingPage(WorkingPdf draft, int page, Consumer<Geometry.Point> place) {
        PdfExport.Sheet sheet = draft.sheets.get(page);
        int count = draft.sheets.size();
        List<PdfExport.Mark> marks = List.copyOf(draft.marks);
        runJob("جارٍ تحميل الصفحة…", () -> new PdfPage(SheetPreview.render(sheet, page, marks), count),
                preview -> displayWorkingPage(draft, page, place, preview), this::previewError,
                abandoned -> abandoned.image().recycle());
    }

    private void displayWorkingPage(WorkingPdf draft, int page, Consumer<Geometry.Point> place, PdfPage preview) {
        Runnable back = place == null ? this::showHome : () -> showWorkingPage(draft, page, null);
        presentPdfPage(preview, page, back, place == null ? "خيارات" : "إلغاء",
                place == null ? () -> workingOptions(draft, page) : back,
                next -> showWorkingPage(draft, next, null), place,
                place == null ? () -> workingToolbar(draft, page) : null, place == null ? draft : null);
    }

    private void previewError() {
        notifyUser("تعذّر عرض المعاينة. تحقّق من صور المستمسكات المحددة.");
    }

    private void workingToolbar(WorkingPdf draft, int page) {
        if (draft.documents.size() > 1) {
            LinearLayout order = horizontal();
            order.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            TextView arrange = button("ترتيب المستمسكات", PALE, INK, () -> choosePreviewOrder(draft, page));
            arrange.setPadding(dp(12), dp(7), dp(12), dp(7));
            arrange.setMinHeight(dp(40));
            order.addView(arrange);
            append(root, order, 3);
        }
        LinearLayout row = horizontal();
        View save = decoratedButton("حفظ PDF", UiMark.UPLOAD, PALE, INK,
                () -> generatePdf(draft.documents, PdfExport.Layout.MIXED, draft.marks, null,
                        output -> exportPdf(output.temporary(), output.entry().title())));
        save.setBackground(bordered(PALE, 14, BORDER, false));
        append(row, save, 0, 1);
        append(row, decoratedButton("طباعة", UiMark.PRINT, ACTION, ON_ACTION,
                () -> startPrinting(draft.documents, draft.marks)), 8, 1);
        for (int i = 0; i < row.getChildCount(); i++) row.getChildAt(i).getLayoutParams().height = -1;
        append(root, row, 9);
    }

    private void workingOptions(WorkingPdf draft, int page) {
        List<DialogOption> actions = new java.util.ArrayList<>(List.of(
                option("حفظ أو مشاركة PDF", UiMark.SHARE, () -> generatePdf(draft.documents, PdfExport.Layout.MIXED,
                        draft.marks, null, output -> offerPdf(output.temporary, output.entry.title(), true))),
                option("مشاركة محمية", UiMark.LOCK, () -> askPassword("حماية الملف بكلمة سر", true, password ->
                        generatePdf(draft.documents, PdfExport.Layout.MIXED, draft.marks, password,
                                output -> offerPdf(output.temporary, output.entry.title(), true)))),
                option("إضافة توقيع", UiMark.EDIT, () -> editSignature(draft, page)),
                option("إضافة صورة شخصية", UiMark.GALLERY, () -> editPhoto(draft, page))));
        if (draft.documents.size() > 1) actions.add(option("ترتيب المستمسكات", UiMark.REORDER, () -> choosePreviewOrder(draft, page)));
        if (!draft.marks.isEmpty()) actions.add(option("مسح التوقيع والصورة من المعاينة", UiMark.DELETE, () -> {
            draft.marks.clear();
            prepareWorking(draft, page);
        }));
        showOptionMenu(uiText("خيارات PDF"), "إغلاق", actions);
    }

    private void movePreview(WorkingPdf draft, int page, int from, int to) {
        if (busy || from < 0 || to < 0 || from == to) return;
        List<ArchiveStore.Document> order = new java.util.ArrayList<>(draft.documents);
        order.add(to, order.remove(from));
        prepareWorking(draft, page, order);
    }

    private int previewIndex(WorkingPdf draft, String id) {
        for (int i = 0; i < draft.documents.size(); i++) if (draft.documents.get(i).id().equals(id)) return i;
        return -1;
    }

    private void choosePreviewOrder(WorkingPdf draft, int page) {
        LinearLayout shell = vertical();
        Dialog dialog = fullScreenDialog(shell);
        appendDialogHeading(shell, "ترتيب المستمسكات", dialog::dismiss);
        LinearLayout body = scrollContent(scroll(shell, true));
        TextView heading = text("ترتيب الورقة", 31, INK, true);
        heading.setAccessibilityHeading(true);
        append(body, heading, 19);
        append(body, text("اضغط مطولًا ثم اسحب المستمسك، أو استخدم الأسهم لتغيير ترتيبه.", 14, MUTED, false), 3);
        LinearLayout rows = vertical();
        append(body, rows, 18);
        List<ArchiveStore.Document> order = new java.util.ArrayList<>(draft.documents);
        class OrderRows {
            void move(int from, int to) {
                if (from < 0 || to < 0 || to >= order.size() || from == to) return;
                order.add(to, order.remove(from));
                redraw();
            }
            void redraw() {
                rows.removeAllViews();
                for (int i = 0; i < order.size(); i++) {
                    int index = i;
                    ArchiveStore.Document item = order.get(i);
                    LinearLayout row = horizontal();
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(dp(10), dp(8), dp(8), dp(8));
                    row.setMinimumHeight(dp(84));
                    row.setBackground(bordered(PAPER, 18, BORDER, false));
                    TextView position = statusPill(String.valueOf(i + 1), PRIMARY, ACCENT);
                    row.addView(position);
                    LinearLayout label = vertical();
                    append(label, text(item.title(), 16, INK, true), 0);
                    append(label, text(needsBack(item) ? "ناقص الوجه الخلفي"
                            : DocumentType.forLabel(item.category()).twoSides() ? "الوجهان معًا" : "صفحات المستمسك",
                            13, MUTED, false), 4);
                    append(row, label, 9, 1);
                    if (index > 0) row.addView(iconButton(UiMark.UP, "تحريك إلى الأعلى", () -> move(index, index - 1)),
                            new LinearLayout.LayoutParams(dp(44), dp(44)));
                    if (index + 1 < order.size()) row.addView(iconButton(UiMark.DOWN, "تحريك إلى الأسفل", () -> move(index, index + 1)),
                            new LinearLayout.LayoutParams(dp(44), dp(44)));
                    row.setOnLongClickListener(view -> view.startDragAndDrop(null, new View.DragShadowBuilder(view), item, 0));
                    row.setOnDragListener((view, event) -> {
                        if (!(event.getLocalState() instanceof ArchiveStore.Document grabbed)) return false;
                        if (event.getAction() == DragEvent.ACTION_DROP) {
                            move(order.indexOf(grabbed), index);
                            return true;
                        }
                        return event.getAction() == DragEvent.ACTION_DRAG_STARTED;
                    });
                    append(rows, row, i == 0 ? 0 : 9);
                }
            }
        }
        OrderRows list = new OrderRows();
        list.redraw();
        append(body, button("استعادة ترتيب الإضافة", PALE, INK, () -> {
            order.sort(ArchiveStore.CAPTURE_ORDER);
            list.redraw();
        }), 14);
        append(shell, button("تطبيق الترتيب", ACTION, ON_ACTION, () -> {
            dialog.dismiss();
            if (!order.equals(draft.documents)) prepareWorking(draft, page, order);
        }), 9);
        dialog.show();
    }

    private void editSignature(WorkingPdf draft, int page) {
        runJob("جارٍ تحميل التوقيع…", overlayStore::signature, previous -> {
            LinearLayout content = vertical();
            SignaturePad pad = new SignaturePad(this);
            pad.setSignature(previous);
            append(content, text("وقّع بإصبعك داخل المربع، ثم اضغط \"حفظ التوقيع\".", 14, MUTED, false), 0);
            LinearLayout.LayoutParams padSize = new LinearLayout.LayoutParams(-1, dp(155));
            padSize.topMargin = dp(8);
            content.addView(pad, padSize);
            append(content, button("مسح الرسم", PALE, INK, () -> pad.setSignature(List.of())), 8);
            showDialogForm("التوقيع", null, content, "حفظ التوقيع", dialog -> {
                List<List<Geometry.Point>> ink = pad.signature();
                if (ink.isEmpty()) { notifyUser("ارسم توقيعًا داخل المربع أولًا."); return; }
                dialog.dismiss();
                runJob("جارٍ حفظ التوقيع…", () -> { overlayStore.saveSignature(ink); return ink; },
                        signature -> selectOverlayPosition(draft, page, signature, null));
            });
        });
    }

    private void editPhoto(WorkingPdf draft, int page) {
        File photo = overlayStore.photo();
        if (!photo.isFile()) { chooseOverlayPhoto(draft, page); return; }
        showOptionMenu(uiText("الصورة الشخصية"), "إلغاء", List.of(
                option("استعمال الصورة المحفوظة", UiMark.VIEW, () -> runJob("جارٍ تحميل الصورة…", () -> snapshotPhoto(photo),
                        image -> selectOverlayPosition(draft, page, List.of(), image))),
                option("اختيار صورة من المعرض", UiMark.GALLERY, () -> chooseOverlayPhoto(draft, page))));
    }

    private void chooseOverlayPhoto(WorkingPdf draft, int page) {
        overlayDraft = draft;
        overlayPage = page;
        pickImage(REQUEST_OVERLAY_PHOTO);
    }

    private void receiveOverlayPhoto(Uri uri) {
        WorkingPdf draft = overlayDraft;
        int page = overlayPage;
        overlayDraft = null;
        if (draft == null) { notifyUser("افتح معاينة PDF من جديد لإضافة الصورة."); return; }
        runJob("جارٍ تجهيز الصورة الشخصية…", () -> {
            File input = File.createTempFile("overlay-", ".jpg", getCacheDir());
            File photo = overlayStore.photo();
            android.util.AtomicFile output = new android.util.AtomicFile(photo);
            try {
                copyUri(uri, input);
                Bitmap bitmap = ImagePipeline.decode(input, 1200);
                try {
                    FileOutputStream file = output.startWrite();
                    try {
                        if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 93, file)) throw new IOException("Cannot encode image");
                        output.finishWrite(file);
                    } catch (IOException | RuntimeException failure) { output.failWrite(file); throw failure; }
                } finally { bitmap.recycle(); }
                return snapshotPhoto(photo);
            } finally { input.delete(); }
        }, photo -> selectOverlayPosition(draft, page, List.of(), photo));
    }

    private PdfExport.Image snapshotPhoto(File photo) throws IOException {
        File snapshot = File.createTempFile("overlay-proof-", ".jpg", TransferProvider.folder(this, "capture"));
        try {
            java.nio.file.Files.copy(photo.toPath(), snapshot.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            return PdfExport.readImage(snapshot);
        } catch (IOException failure) { snapshot.delete(); throw failure; }
    }

    private void selectOverlayPosition(WorkingPdf draft, int page, List<List<Geometry.Point>> ink, PdfExport.Image image) {
        showWorkingPage(draft, page, point -> {
            draft.marks.removeIf(mark -> mark.page() == page && (mark.photo() == null) == (image == null));
            draft.marks.add(new PdfExport.Mark(page, point.x(), point.y(), ink, image));
            prepareWorking(draft, page);
        });
    }

    private void generatePdf(List<ArchiveStore.Document> documents, PdfExport.Layout layout,
                             List<PdfExport.Mark> annotations, char[] password, Consumer<GeneratedPdf> onReady) {
        List<PdfExport.Mark> marks = List.copyOf(annotations);
        String title = documents.get(0).title();
        if (documents.size() > 1) title += " + " + (documents.size() - 1) + " مستمسكات";
        String pdfTitle = title;
        runJob("جارٍ تجهيز PDF…", () -> {
            File pdf = temporaryPdf();
            try {
                PdfExport.PageInfo pages = PdfExport.create(documents, layout, pdf, marks, password);
                return new GeneratedPdf(pdf, pdfArchive.save(pdf, documents, pdfTitle, password != null), pages);
            } catch (IOException | RuntimeException failure) {
                pdf.delete();
                throw failure;
            } finally { if (password != null) java.util.Arrays.fill(password, '\0'); }
        }, output -> {
            saved = pdfArchive.list();
            onReady.accept(output);
        });
    }

    private File temporaryPdf() {
        return new File(TransferProvider.folder(this, "exports"), "mustamsakati-" + UUID.randomUUID() + ".pdf");
    }

    private void offerPdf(File pdf, String title, boolean newlySaved) {
        String name = title.replaceAll("[\\\\/:*?\"<>|]", "_") + ".pdf";
        showOptionMenu(uiText(newlySaved ? "حُفظت نسخة في المستندات المحفوظة" : "تصدير المستند"), "إغلاق", List.of(
                option("الحفظ على الجهاز", UiMark.ARCHIVE, () -> exportPdf(pdf, name)),
                option("مشاركة PDF", UiMark.SHARE, () -> sharePdf(pdf, name))));
    }

    private void savedOptions(SavedPdfStore.Entry entry) {
        showOptionMenu(entry.title(), "إغلاق", List.of(
                option("معاينة PDF", UiMark.VIEW, () -> openSaved(entry, 0)),
                option("حفظ أو مشاركة", UiMark.SHARE, () -> runJob("جارٍ تجهيز الملف…", () -> {
                    File target = temporaryPdf();
                    java.nio.file.Files.copy(entry.file().toPath(), target.toPath());
                    return target;
                }, temporary -> offerPdf(temporary, entry.title(), false))),
                option("تعديل الاسم", UiMark.EDIT, () -> renameSaved(entry)),
                option("حذف المستند المحفوظ", UiMark.DELETE, () -> confirmDeleteSaved(entry))));
    }

    private void confirmDeleteSaved(SavedPdfStore.Entry entry) {
        confirmAction("حذف المستند المحفوظ",
                String.format(uiText("هل تريد حذف «%1$s» من المستندات المحفوظة؟"), entry.title()),
                null, "حذف", true, () -> runJob("جارٍ حذف الملف…", () -> {
            pdfArchive.delete(entry);
            return pdfArchive.list();
        }, updated -> { saved = updated; showSaved(); }));
    }

    private void renameSaved(SavedPdfStore.Entry entry) {
        LinearLayout fieldBox = vertical();
        EditText field = new EditText(this);
        field.setSingleLine();
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(Math.max(120, entry.title().length()))});
        field.setHint(uiText("اسم المستمسك"));
        field.setText(entry.title());
        field.setSelectAllOnFocus(true);
        styleDialogInput(field);
        append(fieldBox, field, 0);
        showDialogForm("تعديل الاسم", null, fieldBox, "حفظ", dialog -> {
            String title = field.getText().toString().trim();
            if (title.isEmpty()) { field.setError(uiText("أدخل اسم المستمسك")); return; }
            dialog.dismiss();
            if (title.equals(entry.title())) return;
            runJob("جارٍ حفظ التعديل…", () -> {
                pdfArchive.rename(entry, title);
                return pdfArchive.list();
            }, updated -> { saved = updated; showSaved(); });
        });
    }

    private record PdfPage(Bitmap image, int count) {}

    private void openSaved(SavedPdfStore.Entry entry, int index) {
        if (!entry.protectedPdf()) {
            openSaved(entry, index, null);
        } else if (Build.VERSION.SDK_INT >= 35) {
            askPassword("كلمة مرور PDF", false, password -> {
                String pass = new String(password);
                java.util.Arrays.fill(password, '\0');
                openSaved(entry, index, pass);
            });
        } else {
            runJob("جارٍ تجهيز الملف…", () -> {
                File target = temporaryPdf();
                java.nio.file.Files.copy(entry.file().toPath(), target.toPath());
                return target;
            }, file -> openEncryptedPdf(file, entry.title()));
        }
    }

    private void openEncryptedPdf(File file, String title) {
        Intent open = new Intent(Intent.ACTION_VIEW).setDataAndType(TransferProvider.uri("exports", file), "application/pdf")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { startActivity(open); }
        catch (ActivityNotFoundException unavailable) { offerPdf(file, title, false); }
    }

    private void openSaved(SavedPdfStore.Entry entry, int index, String password) {
        runJob("جارٍ تحميل PDF…", () -> renderPdfPage(entry.file(), index, password),
                preview -> presentPdfPage(preview, index, this::showSaved, "خيارات", () -> savedOptions(entry),
                        next -> openSaved(entry, next, password), null, null, null),
                () -> notifyUser(password != null ? "تعذّر فتح الملف بكلمة المرور المدخلة." : "تعذّر عرض ملف PDF المحفوظ."),
                abandoned -> abandoned.image().recycle());
    }

    private static PdfPage renderPdfPage(File source, int index, String password) throws IOException {
        try (android.os.ParcelFileDescriptor file = android.os.ParcelFileDescriptor.open(source,
                android.os.ParcelFileDescriptor.MODE_READ_ONLY);
             android.graphics.pdf.PdfRenderer pdf = makeRenderer(file, password);
             android.graphics.pdf.PdfRenderer.Page page = pdf.openPage(index)) {
            float scale = 1350f / Math.max(page.getWidth(), page.getHeight());
            Bitmap bitmap = Bitmap.createBitmap(Math.max(1, Math.round(page.getWidth() * scale)),
                    Math.max(1, Math.round(page.getHeight() * scale)), Bitmap.Config.ARGB_8888);
            bitmap.eraseColor(Color.WHITE);
            page.render(bitmap, null, null, android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
            return new PdfPage(bitmap, pdf.getPageCount());
        }
    }

    private static android.graphics.pdf.PdfRenderer makeRenderer(android.os.ParcelFileDescriptor file, String password) throws IOException {
        if (password != null && Build.VERSION.SDK_INT >= 35) {
            return new android.graphics.pdf.PdfRenderer(file,
                    new android.graphics.pdf.LoadParams.Builder().setPassword(password).build());
        }
        return new android.graphics.pdf.PdfRenderer(file);
    }

    private void presentPdfPage(PdfPage preview, int index, Runnable back, String option, Runnable action,
                                java.util.function.IntConsumer next, Consumer<Geometry.Point> place, Runnable toolbar,
                                WorkingPdf draft) {
        screen = Screen.PDF;
        pdfBack = back;
        startScreen();
        String title = draft == null ? "معاينة PDF" : "معاينة الطباعة";
        navigation(title, iconButton(UiMark.BACK, draft == null ? "رجوع" : "الرئيسية", back),
                iconButton(option.equals("إلغاء") ? UiMark.CLOSE : UiMark.MORE, option, action));
        String pageLabel = String.format(english ? Locale.ENGLISH : Locale.forLanguageTag("ar-IQ"),
                uiText("صفحة %1$d من %2$d"), index + 1, preview.count);
        if (place == null) {
            LinearLayout description = horizontal();
            description.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout labels = vertical();
            TextView heading = text(title, 25, INK, true);
            heading.setAccessibilityHeading(true);
            labels.addView(heading);
            if (draft != null) append(labels, text("تنسيق المستمسكات على ورق A4", 13, MUTED, false), 4);
            append(description, labels, 0, 1);
            TextView home = button("الرئيسية", PALE, INK, this::showHome);
            home.setMinHeight(dp(42));
            home.setPadding(dp(10), dp(6), dp(10), dp(6));
            description.addView(home);
            append(root, description, 11);

            LinearLayout info = horizontal();
            info.setGravity(Gravity.CENTER_VERTICAL);
            if (draft != null) {
                info.addView(statusPill("A4 · " + uiText("الحجم الفعلي"), PRIMARY, ACCENT));
            }
            LinearLayout pages = horizontal();
            pages.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
            View prev = iconButton(UiMark.BACK, "الصفحة السابقة", () -> next.accept(index - 1));
            View after = iconButton(UiMark.BACK, "الصفحة التالية", () -> next.accept(index + 1));
            after.setLayoutDirection(english ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
            prev.setEnabled(index > 0);
            after.setEnabled(index + 1 < preview.count);
            prev.setAlpha(prev.isEnabled() ? 1 : .48f);
            after.setAlpha(after.isEnabled() ? 1 : .48f);
            pages.addView(prev, new LinearLayout.LayoutParams(dp(40), dp(42)));
            TextView pageNumber = text(pageLabel, 12, MUTED, true);
            pageNumber.setPadding(dp(5), 0, dp(5), 0);
            pages.addView(pageNumber, new LinearLayout.LayoutParams(-2, -2));
            pages.addView(after, new LinearLayout.LayoutParams(dp(40), dp(42)));
            append(info, pages, 5, 1);
            append(root, info, 12);
        } else {
            append(root, text("المس مكان وضع الإضافة على الصفحة", 15, ACCENT, true), 8);
        }
        ImageView image = new ImageView(this);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setImageBitmap(preview.image);
        image.setContentDescription(pageLabel);
        if (draft != null) PdfPreviewDrag.attach(image, draft.sheets.get(index), draft.documents, ACCENT,
                (from, to) -> movePreview(draft, index, previewIndex(draft, from), previewIndex(draft, to)));
        if (place != null) image.setOnTouchListener((view, event) -> {
            if (event.getActionMasked() == android.view.MotionEvent.ACTION_UP) {
                double scale = Math.min((double) image.getWidth() / preview.image.getWidth(),
                        (double) image.getHeight() / preview.image.getHeight());
                double width = preview.image.getWidth() * scale, height = preview.image.getHeight() * scale;
                double left = (image.getWidth() - width) / 2, top = (image.getHeight() - height) / 2;
                double x = (event.getX() - left) / width, y = (event.getY() - top) / height;
                if (x >= 0 && x <= 1 && y >= 0 && y <= 1) { view.performClick(); place.accept(new Geometry.Point(x, y)); }
            }
            return true;
        });
        FrameLayout stage = new FrameLayout(this);
        stage.setBackground(bordered(PAPER, 20, BORDER, false));
        stage.setPadding(dp(10), dp(10), dp(10), dp(10));
        stage.addView(image, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-1, 0, 1);
        size.setMargins(0, dp(10), 0, dp(4));
        root.addView(stage, size);
        if (toolbar != null) toolbar.run();
    }

    private void exportPdf(File pdf, String displayName) {
        pendingPdf = pdf;
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/pdf").putExtra(Intent.EXTRA_TITLE, displayName);
        try {
            startActivityForResult(intent, REQUEST_EXPORT);
        } catch (ActivityNotFoundException failure) {
            pendingPdf = null;
            notifyUser("تعذّر فتح منتقي الملفات.");
        }
    }

    private void sharePdf(File pdf, String displayName) {
        Uri uri = TransferProvider.uri("exports", pdf);
        Intent send = new Intent(Intent.ACTION_SEND).setType("application/pdf").putExtra(Intent.EXTRA_STREAM, uri)
                .putExtra(Intent.EXTRA_SUBJECT, displayName).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        send.setClipData(ClipData.newRawUri(displayName, uri));
        startActivity(Intent.createChooser(send, uiText("مشاركة PDF")));
    }

    private boolean needsUnlock() { return preferences().getBoolean("app_lock", false); }

    private void showSecurity() {
        screen = Screen.SETTINGS;
        startScreen();
        navigation("الحماية", iconButton(UiMark.BACK, "رجوع", this::showHome), null);
        LinearLayout body = scrollContent(scroll(root, true));
        append(body, text("قفل التطبيق", 21, INK, true), 12);
        append(body, text("اطلب البصمة أو رمز قفل الهاتف عند فتح التطبيق.", 15, MUTED, false), 4);
        boolean enabled = needsUnlock();
        append(body, button(enabled ? "إيقاف القفل" : "تفعيل القفل", PRIMARY, INK, () -> unlock(() -> {
            preferences().edit().putBoolean("app_lock", !enabled).apply();
            notifyUser(enabled ? "تم إيقاف القفل." : "تم تفعيل القفل.");
            showSecurity();
        })), 10);
        append(body, text("إخفاء محتوى المستمسكات", 21, INK, true), 21);
        android.widget.Switch privacy = new android.widget.Switch(this);
        privacy.setText(uiText("حماية الشاشة من الالتقاط"));
        privacy.setTextColor(INK);
        privacy.setTypeface(regularFont);
        privacy.setChecked(protectScreen());
        tintSwitch(privacy);
        privacy.setOnCheckedChangeListener((view, checked) -> {
            preferences().edit().putBoolean("secure_screen", checked).apply();
            updateScreenPrivacy();
        });
        append(body, privacy, 7);
    }

    private boolean protectScreen() { return preferences().getBoolean("secure_screen", true); }

    private void updateScreenPrivacy() {
        if (protectScreen()) getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }

    private void showAppearance() {
        String originalMode = appearanceMode();
        AppearanceAccent originalColor = appearanceAccent();
        LinearLayout body = vertical();
        android.app.Dialog dialog = centerDialog(body);
        appearanceContent(body, dialog);
        dialog.setOnDismissListener(unused -> {
            if (!originalMode.equals(appearanceMode()) || originalColor != appearanceAccent()) recreate();
        });
        dialog.show();
    }

    private void appearanceContent(LinearLayout body, android.app.Dialog dialog) {
        body.removeAllViews();
        append(body, text("المظهر", 25, INK, true), 0);
        append(body, text("اللون", 14, MUTED, true), 17);
        AppearanceAccent selected = appearanceAccent();
        AppearanceAccent[] colors = AppearanceAccent.values();
        for (int rowStart = 0; rowStart < colors.length; rowStart += 3) {
            LinearLayout row = horizontal();
            for (int index = rowStart; index < Math.min(rowStart + 3, colors.length); index++) {
                AppearanceAccent choice = colors[index];
                append(row, colorChoice(choice.label, choice.darkText, choice == selected, () -> {
                    preferences().edit().putString("appearance_accent", choice.key).apply();
                    appearanceContent(body, dialog);
                }), index == rowStart ? 0 : 7, 1);
            }
            append(body, row, 7);
        }
        append(body, text("الوضع", 14, MUTED, true), 18);
        String[] modes = {"system", "light", "dark"};
        String[] names = {"تلقائي (حسب الهاتف)", "فاتح", "ليلي"};
        int[] marks = {UiMark.AUTO, UiMark.SUN, UiMark.MOON};
        for (int i = 0; i < modes.length; i++) {
            String mode = modes[i];
            append(body, settingChoice(names[i], marks[i], appearanceMode().equals(mode), () -> {
                preferences().edit().putString("appearance", mode).apply();
                appearanceContent(body, dialog);
            }), 4);
        }
        LinearLayout actions = horizontal();
        actions.setGravity(Gravity.END);
        append(actions, button("تم", ACTION, ON_ACTION, dialog::dismiss), 0, 1);
        append(body, actions, 10);
    }

    private View colorChoice(String label, int color, boolean selected, Runnable action) {
        LinearLayout card = vertical();
        card.setGravity(Gravity.CENTER);
        card.setPadding(dp(4), dp(10), dp(4), dp(10));
        card.setBackground(bordered(selected ? PALE : PAPER, 14, selected ? color : BORDER, false));
        UiMark sample = new UiMark(this, selected ? UiMark.CHECK : UiMark.NONE, 0xFF172511);
        sample.setBackground(shape(color, 20));
        card.addView(sample, new LinearLayout.LayoutParams(dp(32), dp(32)));
        TextView name = text(label, 13, INK, selected);
        name.setGravity(Gravity.CENTER);
        append(card, name, 6);
        card.setSelected(selected);
        card.setOnClickListener(view -> action.run());
        return card;
    }

    private View settingChoice(String label, int mark, boolean selected, Runnable action) {
        LinearLayout row = horizontal();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(55));
        row.setPaddingRelative(dp(8), 0, dp(8), 0);
        row.setBackground(ripple(selected ? PRIMARY : Color.TRANSPARENT, 12));
        if (mark != UiMark.NONE) row.addView(new UiMark(this, mark, ACCENT), new LinearLayout.LayoutParams(dp(30), dp(30)));
        TextView title = text(label, 17, INK, selected);
        if (label.equals("English")) { title.setTextDirection(View.TEXT_DIRECTION_LTR); title.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL); }
        if (label.equals("العربية")) { title.setTextDirection(View.TEXT_DIRECTION_RTL); title.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL); }
        append(row, title, mark == UiMark.NONE ? 0 : 11, 1);
        if (selected) row.addView(new UiMark(this, UiMark.CHECK_CIRCLE, ACCENT), new LinearLayout.LayoutParams(dp(25), dp(25)));
        row.setSelected(selected);
        row.setOnClickListener(view -> action.run());
        return row;
    }

    private void showLanguage() {
        LinearLayout body = vertical();
        android.app.Dialog dialog = centerDialog(body);
        append(body, text("اللغة / Language", 23, INK, true), 0);
        append(body, settingChoice("العربية", UiMark.NONE, !english, () -> setLanguage(dialog, "ar")), 13);
        append(body, settingChoice("English", UiMark.NONE, english, () -> setLanguage(dialog, "en")), 3);
        dialog.show();
    }

    private String fontLabel(AppTypography.Family family) {
        return english ? family.english : family.arabic;
    }

    private void showFontSettings() {
        screen = Screen.SETTINGS;
        startScreen();
        navigation("نوع الخط", iconButton(UiMark.BACK, "رجوع", this::showHome), null);
        LinearLayout body = scrollContent(scroll(root, true));
        LinearLayout sample = vertical();
        sample.setPadding(dp(14), dp(13), dp(14), dp(12));
        sample.setBackground(bordered(PRIMARY, 16, BORDER, false));
        TextView example = text("مستمسكاتك جاهزة للطباعة", 22, ACCENT, true);
        TextView caption = text("معاينة حجم الخط", 14, MUTED, false);
        append(sample, example, 0);
        append(sample, caption, 2);
        append(body, sample, 10);
        TextView sizeLabel = text("حجم الخط", 17, INK, true);
        append(body, sizeLabel, 13);
        android.widget.SeekBar size = new android.widget.SeekBar(this);
        size.setContentDescription(uiText("حجم الخط"));
        size.setMax((AppTypography.MAX_SIZE - AppTypography.MIN_SIZE) / AppTypography.SIZE_STEP);
        size.setProgress((AppTypography.size(this) - AppTypography.MIN_SIZE) / AppTypography.SIZE_STEP);
        size.setProgressTintList(ColorStateList.valueOf(ACCENT));
        size.setThumbTintList(ColorStateList.valueOf(ACCENT));
        size.setMinimumHeight(dp(48));
        append(body, size, 0);
        LinearLayout scale = horizontal();
        append(scale, text(AppTypography.MIN_SIZE + "%", 12, MUTED, false), 0, 1);
        TextView max = text(AppTypography.MAX_SIZE + "%", 12, MUTED, false);
        max.setGravity(Gravity.END);
        append(scale, max, 0, 1);
        append(body, scale, 0);

        AppTypography.Family[] chosen = {fontFamily};
        TextView[] rows = new TextView[AppTypography.Family.values().length];
        Runnable refresh = () -> {
            int percent = AppTypography.MIN_SIZE + size.getProgress() * AppTypography.SIZE_STEP;
            sizeLabel.setText(uiText("حجم الخط") + " · " + percent + "%");
            size.setStateDescription(percent + "%");
            example.setTypeface(AppTypography.face(this, chosen[0], true));
            caption.setTypeface(AppTypography.face(this, chosen[0], false));
            example.setTextSize(22 * percent / 100f);
            caption.setTextSize(14 * percent / 100f);
            for (AppTypography.Family family : AppTypography.Family.values()) {
                TextView row = rows[family.ordinal()];
                boolean selected = family == chosen[0];
                row.setSelected(selected);
                row.setTextColor(selected ? ACCENT : INK);
                row.setBackground(bordered(selected ? PRIMARY : PALE, 12, selected ? ACCENT : BORDER, false));
            }
        };
        LinearLayout pair = null;
        for (AppTypography.Family family : AppTypography.Family.values()) {
            if (family.ordinal() % 2 == 0) {
                pair = horizontal();
                append(body, pair, 8);
            }
            TextView row = button(fontLabel(family), PAPER, INK, () -> {
                chosen[0] = family;
                refresh.run();
            });
            row.setTypeface(AppTypography.face(this, family, false));
            row.setGravity(Gravity.CENTER);
            row.setPaddingRelative(dp(6), dp(7), dp(6), dp(7));
            rows[family.ordinal()] = row;
            append(pair, row, family.ordinal() % 2 == 0 ? 0 : 8, 1);
            row.getLayoutParams().height = -1;
        }
        size.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar bar, int progress, boolean fromUser) { refresh.run(); }
            @Override public void onStartTrackingTouch(android.widget.SeekBar bar) {}
            @Override public void onStopTrackingTouch(android.widget.SeekBar bar) {}
        });
        refresh.run();
        append(root, button("تم", ACTION, ON_ACTION, () -> {
            int percent = AppTypography.MIN_SIZE + size.getProgress() * AppTypography.SIZE_STEP;
            AppTypography.save(this, chosen[0], percent);
            recreate();
        }), 7);
    }

    private void setLanguage(android.app.Dialog dialog, String language) {
        dialog.dismiss();
        if (english == language.equals("en")) return;
        preferences().edit().putString("language", language).apply();
        recreate();
    }

    private record DialogOption(String label, int mark, Runnable action) {}

    private DialogOption option(String label, int mark, Runnable action) {
        return new DialogOption(uiText(label), mark, action);
    }

    private void showOptionMenu(String title, String close, List<DialogOption> options) {
        showOptionMenu(title, close, options, false);
    }

    private void showOptionMenu(String title, String close, List<DialogOption> options, boolean sheet) {
        LinearLayout body = vertical();
        Dialog dialog = sheet ? bottomSheet(title, "خيارات المستمسك", body) : centerDialog(body);
        if (!sheet) {
            TextView heading = text(title, 24, INK, true);
            heading.setAccessibilityHeading(true);
            append(body, heading, 0);
        }
        for (int index = 0; index < options.size(); index++) {
            DialogOption option = options.get(index);
            boolean selected = option.mark() == UiMark.CHECK_CIRCLE;
            boolean destructive = option.mark() == UiMark.DELETE;
            int color = destructive ? DANGER : INK;
            LinearLayout row = horizontal();
            row.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(dp(sheet ? 56 : 49));
            row.setPadding(dp(10), dp(7), dp(10), dp(7));
            row.setBackground(ripple(selected ? PRIMARY : sheet ? PAPER : PALE, 12));
            UiMark icon = new UiMark(this, option.mark(), destructive ? color : ACCENT);
            icon.setBackground(shape(destructive ? DANGER_SURFACE : PRIMARY, 10));
            row.addView(icon, new LinearLayout.LayoutParams(dp(36), dp(36)));
            TextView label = text("", 15, color, selected);
            label.setText(option.label());
            label.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
            append(row, label, 9, 1);
            row.setSelected(selected);
            row.setScreenReaderFocusable(true);
            row.setFocusable(true);
            row.setOnClickListener(view -> {
                if (busy) return;
                dialog.dismiss();
                option.action().run();
            });
            append(body, row, index == 0 && !sheet ? 15 : 4);
        }
        if (!sheet) {
            LinearLayout actions = horizontal();
            actions.setGravity(Gravity.END);
            actions.addView(button(close, Color.TRANSPARENT, ACCENT, dialog::dismiss));
            append(body, actions, 9);
        }
        dialog.show();
    }

    private void showDialogForm(String title, String detail, LinearLayout fields, String submit,
                                Consumer<Dialog> save) {
        LinearLayout body = vertical();
        Dialog dialog = centerDialog(body);
        TextView heading = text(title, 22, INK, true);
        heading.setAccessibilityHeading(true);
        append(body, heading, 0);
        if (detail != null) append(body, text(detail, 14, MUTED, false), 9);
        append(body, fields, 14);
        LinearLayout actions = horizontal();
        actions.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        actions.addView(button("إلغاء", Color.TRANSPARENT, ACCENT, dialog::dismiss));
        TextView positive = button(submit, ACTION, ON_ACTION, () -> save.accept(dialog));
        positive.setPadding(dp(16), dp(8), dp(16), dp(8));
        actions.addView(positive);
        append(body, actions, 12);
        dialog.show();
    }

    private void styleDialogInput(EditText input) {
        android.graphics.drawable.StateListDrawable field = new android.graphics.drawable.StateListDrawable();
        field.addState(new int[]{android.R.attr.state_focused}, bordered(BACKGROUND, 12, ACCENT, false));
        field.addState(new int[]{}, bordered(BACKGROUND, 12, BORDER, false));
        input.setBackground(field);
        input.setTypeface(regularFont);
        input.setTextSize(sp(15));
        input.setTextColor(INK);
        input.setHintTextColor(MUTED);
        input.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        input.setPadding(dp(12), dp(8), dp(12), dp(8));
        input.setMinimumHeight(dp(48));
    }

    private Dialog centerDialog(LinearLayout body) {
        Dialog dialog = new Dialog(this);
        android.view.Window window = dialog.getWindow();
        window.requestFeature(android.view.Window.FEATURE_NO_TITLE);
        window.setBackgroundDrawableResource(android.R.color.transparent);
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.setDimAmount(.61f);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setLayoutDirection(layoutDirection());
        scroll.setBackground(bordered(PAPER, 28, BORDER, false));
        scroll.setClipToOutline(true);
        body.setPadding(dp(25), dp(22), dp(25), dp(17));
        body.setFocusableInTouchMode(true);
        scroll.addView(body, new ScrollView.LayoutParams(-1, -2));
        body.requestFocus();
        dialog.setContentView(scroll);
        window.setLayout(Math.min(dp(420), getResources().getDisplayMetrics().widthPixels - dp(40)), -2);
        return dialog;
    }

    private Dialog fullScreenDialog(LinearLayout body) {
        Dialog dialog = new Dialog(this);
        android.view.Window window = dialog.getWindow();
        window.requestFeature(Window.FEATURE_NO_TITLE);
        window.setBackgroundDrawableResource(android.R.color.transparent);
        window.setDecorFitsSystemWindows(false);
        body.setBackgroundColor(BACKGROUND);
        body.setLayoutDirection(layoutDirection());
        body.setOnApplyWindowInsetsListener((view, insets) -> {
            Insets safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout()
                    | WindowInsets.Type.ime());
            body.setPadding(safe.left + dp(16), safe.top + dp(6), safe.right + dp(16), safe.bottom + dp(10));
            return WindowInsets.CONSUMED;
        });
        dialog.setContentView(body);
        window.setLayout(-1, -1);
        body.requestApplyInsets();
        body.post(() -> {
            android.view.WindowInsetsController controller = body.getWindowInsetsController();
            int flags = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            if (controller != null) controller.setSystemBarsAppearance(lightAppearance ? flags : 0, flags);
        });
        return dialog;
    }

    private void appendDialogHeading(LinearLayout parent, String title, Runnable close) {
        LinearLayout row = horizontal();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(iconButton(UiMark.BACK, "رجوع", close), new LinearLayout.LayoutParams(dp(44), dp(44)));
        TextView heading = text(title, 23, INK, true);
        heading.setGravity(Gravity.CENTER);
        heading.setAccessibilityHeading(true);
        append(row, heading, 8, 1);
        row.addView(new View(this), new LinearLayout.LayoutParams(dp(52), dp(44)));
        append(parent, row, 5);
    }

    private void confirmAction(String title, CharSequence message, String detail, String label, boolean destructive,
                               Runnable action) {
        LinearLayout body = vertical();
        android.app.Dialog dialog = centerDialog(body);
        if (destructive) {
            UiMark trash = new UiMark(this, UiMark.DELETE, DANGER);
            trash.setBackground(shape(DANGER_SURFACE, 16));
            body.addView(trash, new LinearLayout.LayoutParams(dp(54), dp(54)));
        }
        TextView heading = text(title, 24, INK, true);
        heading.setAccessibilityHeading(true);
        append(body, heading, destructive ? 16 : 0);
        TextView explanation = text("", 16, MUTED, false);
        explanation.setText(message);
        append(body, explanation, 12);
        if (detail != null) append(body, text(detail, 14, MUTED, false), 8);

        LinearLayout actions = horizontal();
        actions.setGravity(Gravity.CENTER_VERTICAL);
        append(actions, button("إلغاء", PALE, INK, dialog::dismiss), 0, 1);
        int fill = destructive ? DANGER_SURFACE : ACTION;
        TextView confirm = button(label, fill, destructive ? DANGER : ON_ACTION, () -> {
            dialog.dismiss();
            action.run();
        });
        append(actions, confirm, 10, 1);
        append(body, actions, 16);
        dialog.show();
    }

    private void tintSwitch(android.widget.Switch control) {
        int[][] states = {{android.R.attr.state_checked}, {}};
        control.setThumbTintList(new ColorStateList(states, new int[]{ACCENT, MUTED}));
        control.setTrackTintList(new ColorStateList(states, new int[]{PRIMARY, BORDER}));
    }

    private AppearanceAccent appearanceAccent() {
        android.content.SharedPreferences preferences = preferences();
        return AppearanceAccent.fromPreference(preferences.getString("appearance_accent", null),
                preferences.getBoolean("burgundy", false));
    }

    private String appearanceMode() { return preferences().getString("appearance", "dark"); }

    private String appearanceLabel() {
        return switch (appearanceMode()) {
            case "light" -> "فاتح";
            case "dark" -> "ليلي";
            default -> "تلقائي (حسب الهاتف)";
        };
    }

    private void setAppearance() {
        String appearance = appearanceMode();
        boolean systemLight = (getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                != android.content.res.Configuration.UI_MODE_NIGHT_YES;
        lightAppearance = appearance.equals("light") || appearance.equals("system") && systemLight;
        AppearanceAccent accent = appearanceAccent();
        PRIMARY = lightAppearance ? accent.lightFill : accent.darkFill;
        ACCENT = lightAppearance ? accent.lightText : accent.darkText;
        ACTION = ACCENT;
        ON_ACTION = lightAppearance ? Color.WHITE : 0xFF172511;
        if (!lightAppearance) return;
        int theme = getResources().getIdentifier("AppThemeLight", "style", getPackageName());
        if (theme != 0) setTheme(theme);
        INK = 0xFF1B271F;
        MUTED = 0xFF405344;
        BACKGROUND = 0xFFF5F6F2;
        PALE = 0xFFEEF1ED;
        PAPER = Color.WHITE;
        BORDER = 0xFFD5DDD2;
        WARNING = 0xFF874F15;
        WARNING_SURFACE = 0xFFFFF2E1;
        DANGER = 0xFF8E2C25;
        DANGER_SURFACE = 0xFFFDE7E4;
    }

    private void showHelp() {
        screen = Screen.SETTINGS;
        startScreen();
        navigation("طريقة الاستخدام", iconButton(UiMark.BACK, "رجوع", this::showHome), null);
        LinearLayout body = scrollContent(scroll(root, true));
        append(body, text("إضافة المستمسكات", 22, INK, true), 15);
        append(body, text("اختر نوع البطاقة، صوّر الوجه الأمامي والخلفي، وعدّل الزوايا قبل الحفظ.", 16, MUTED, false), 6);
        append(body, text("معاينة وطباعة", 22, INK, true), 19);
        append(body, text("حدد المستمسكات واستخدم المعاينة لوضع توقيع أو صورة على الصفحة. للطباعة بالقياس الطبيعي اختر A4 والحجم الفعلي 100٪.",
                16, MUTED, false), 6);
        append(body, text("المستندات المحفوظة", 22, INK, true), 19);
        append(body, text("افتح الأرشيف للبحث عن ملفات PDF أو تصفيتها حسب نوع المستمسك والفرد.", 16, MUTED, false), 6);
    }

    private void showBackup() {
        LinearLayout screenContent = vertical();
        Dialog dialog = fullScreenDialog(screenContent);
        appendDialogHeading(screenContent, "النسخ الاحتياطي", dialog::dismiss);
        LinearLayout body = scrollContent(scroll(screenContent, true));
        backupContent(body, dialog, true);
        dialog.show();
    }

    private void backupContent(LinearLayout body, android.app.Dialog dialog, boolean exporting) {
        body.removeAllViews();
        TextView heading = text("نسخة احتياطية", 31, INK, true);
        heading.setAccessibilityHeading(true);
        append(body, heading, 17);
        append(body, text("تُحفظ كل المستمسكات وأفراد العائلة والمستندات المحفوظة في ملف واحد.",
                14, MUTED, false), 4);
        LinearLayout tabs = horizontal();
        tabs.setBackground(bordered(PAPER, 32, BORDER, false));
        tabs.setClipToOutline(true);
        append(tabs, button("تصدير نسخة احتياطية", exporting ? PRIMARY : PALE, exporting ? ACCENT : MUTED,
                () -> backupContent(body, dialog, true)), 0, 1);
        append(tabs, button("استعادة الأرشيف", exporting ? PALE : PRIMARY, exporting ? MUTED : ACCENT,
                () -> backupContent(body, dialog, false)), 8, 1);
        append(body, tabs, 18);

        if (!exporting) {
            append(body, text("اختر ملف النسخة الاحتياطية لاستعادة المستمسكات والملفات المحفوظة.", 14, MUTED, false), 17);
            backupDialogActions(body, dialog, "استعادة النسخة", () -> backupAuthorization(this::pickBackup));
            return;
        }

        LinearLayout policy = horizontal();
        policy.setGravity(Gravity.CENTER_VERTICAL);
        policy.setPadding(dp(12), dp(14), dp(12), dp(14));
        policy.setBackground(bordered(PAPER, 18, BORDER, false));
        UiMark lock = new UiMark(this, UiMark.LOCK, ACCENT);
        lock.setBackground(shape(PRIMARY, 12));
        policy.addView(lock, new LinearLayout.LayoutParams(dp(44), dp(44)));
        LinearLayout explanation = vertical();
        append(explanation, text("حماية النسخة بكلمة سر", 17, INK, true), 0);
        append(explanation, text("مشفّرة AES-256 (موصى به)", 14, INK, false), 1);
        append(policy, explanation, 10, 1);
        android.widget.Switch encrypt = new android.widget.Switch(this);
        encrypt.setContentDescription(uiText("حماية النسخة بكلمة سر"));
        encrypt.setChecked(true);
        tintSwitch(encrypt);
        policy.addView(encrypt);
        append(body, policy, 18);

        LinearLayout credentials = vertical();
        EditText first = passwordField("كلمة السر");
        EditText second = passwordField("تأكيد كلمة السر");
        append(credentials, eyeField(first), 0);
        append(credentials, eyeField(second), 10);
        TextView passwordTip = text("احفظ كلمة السر في مكان آمن. لا يمكن فتح النسخة بدونها.", 14, WARNING, false);
        passwordTip.setBackground(shape(WARNING_SURFACE, 14));
        passwordTip.setPadding(dp(12), dp(10), dp(12), dp(10));
        append(credentials, passwordTip, 13);
        append(body, credentials, 15);
        TextView plain = text("بدون كلمة سر — يستطيع أي شخص يحصل على الملف فتحه", 14, WARNING, false);
        plain.setVisibility(View.GONE);
        append(body, plain, 9);
        encrypt.setOnCheckedChangeListener((control, checked) -> {
            credentials.setVisibility(checked ? View.VISIBLE : View.GONE);
            plain.setVisibility(checked ? View.GONE : View.VISIBLE);
        });
        backupDialogActions(body, dialog, "إنشاء النسخة", () -> {
            char[] password = null;
            if (encrypt.isChecked()) {
                password = passwordFrom(first, second, true);
                if (password == null) return;
            }
            char[] selected = password;
            dialog.dismiss();
            backupAuthorization(() -> createBackup(selected));
        }, false);
    }

    private View eyeField(EditText field) {
        LinearLayout row = horizontal();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(bordered(BACKGROUND, 13, BORDER, false));
        field.setBackgroundColor(Color.TRANSPARENT);
        field.setTextColor(INK);
        field.setHintTextColor(MUTED);
        field.setTypeface(regularFont);
        field.setPadding(dp(12), dp(9), dp(3), dp(9));
        field.setMinimumHeight(dp(48));
        append(row, field, 0, 1);
        View eye = iconButton(UiMark.VIEW, "عرض كلمة السر", () -> {
            boolean hidden = field.getTransformationMethod() != null;
            field.setTransformationMethod(hidden ? null : android.text.method.PasswordTransformationMethod.getInstance());
            field.setSelection(field.length());
            row.getChildAt(1).setContentDescription(uiText(hidden ? "إخفاء كلمة السر" : "عرض كلمة السر"));
        });
        row.addView(eye, new LinearLayout.LayoutParams(dp(44), dp(48)));
        return row;
    }

    private void backupDialogActions(LinearLayout body, android.app.Dialog dialog, String label, Runnable action) {
        backupDialogActions(body, dialog, label, action, true);
    }

    private void backupDialogActions(LinearLayout body, android.app.Dialog dialog, String label, Runnable action, boolean closeOnAction) {
        LinearLayout buttons = horizontal();
        buttons.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        buttons.addView(button("إغلاق", Color.TRANSPARENT, ACCENT, dialog::dismiss), new LinearLayout.LayoutParams(dp(62), -2));
        append(buttons, button(label, ACTION, ON_ACTION, () -> {
            if (closeOnAction) dialog.dismiss();
            action.run();
        }), 8, 1);
        append(body, buttons, 17);
    }

    private void backupAuthorization(Runnable action) {
        if (needsUnlock()) unlock(action);
        else action.run();
    }

    private void createBackup(char[] password) {
        java.util.Set<String> names = preferences().getStringSet("family_members", java.util.Set.of());
        byte[] family = new org.json.JSONArray(names).toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        runJob(password == null ? "جارٍ إعداد النسخة…" : "جارٍ إعداد النسخة وتشفيرها…", () -> {
            File target = File.createTempFile("mustamsakati-", ".mskb", TransferProvider.folder(this, "backups"));
            try (OutputStream output = new FileOutputStream(target)) {
                BackupArchive.create(getFilesDir(), output, password, family);
                return target;
            } catch (IOException | RuntimeException failure) {
                target.delete();
                throw failure;
            } finally { if (password != null) java.util.Arrays.fill(password, '\0'); }
        }, this::saveBackup);
    }

    private void saveBackup(File backup) {
        pendingBackup = backup;
        String date = new java.text.SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(new Date());
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE, "mustamsakati-" + date + ".mskb");
        try { startActivityForResult(intent, REQUEST_BACKUP_SAVE); }
        catch (ActivityNotFoundException unavailable) { pendingBackup = null; notifyUser("تعذّر فتح منتقي الملفات."); }
    }

    private void pickBackup() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        try { startActivityForResult(intent, REQUEST_BACKUP_LOAD); }
        catch (ActivityNotFoundException unavailable) { notifyUser("تعذّر فتح منتقي الملفات."); }
    }

    private void handleBackupUri(int request, Uri uri) {
        if (request == REQUEST_BACKUP_SAVE) {
            File source = pendingBackup;
            pendingBackup = null;
            if (source == null) { notifyUser("أنشئ النسخة الاحتياطية مرة ثانية."); return; }
            runJob("جارٍ حفظ النسخة الاحتياطية…", () -> {
                try (InputStream input = new FileInputStream(source);
                     OutputStream output = getContentResolver().openOutputStream(uri, "w")) {
                    if (output == null) throw new IOException("Backup destination unavailable");
                    copy(input, output);
                }
                source.delete();
                return null;
            }, ignored -> notifyUser("تم حفظ النسخة الاحتياطية."));
        } else {
            runJob("جارٍ فحص النسخة الاحتياطية…", () -> {
                try (InputStream input = getContentResolver().openInputStream(uri)) {
                    if (input == null) throw new IOException("Backup source unavailable");
                    return BackupArchive.passwordProtected(input);
                }
            }, locked -> {
                if (locked) askPassword("كلمة مرور النسخة الاحتياطية", false, password -> reviewBackup(uri, password));
                else reviewBackup(uri, null);
            }, () -> notifyUser("تحقق من كلمة المرور وصيغة ملف النسخة."));
        }
    }

    private void reviewBackup(Uri uri, char[] password) {
        runJob("جارٍ فحص النسخة الاحتياطية…", () -> {
            try (InputStream input = getContentResolver().openInputStream(uri)) {
                if (input == null) throw new IOException("Backup source unavailable");
                return BackupArchive.prepare(getFilesDir(), input, password);
            } finally { if (password != null) java.util.Arrays.fill(password, '\0'); }
        }, this::showRestoreReview, () -> notifyUser("تحقق من كلمة المرور وصيغة ملف النسخة."),
                prepared -> java.util.concurrent.CompletableFuture.runAsync(prepared::close));
    }

    private void showRestoreReview(BackupArchive.Prepared prepared) {
        pendingRestore = prepared;
        BackupArchive.Restored summary = prepared.preview();
        java.util.Set<String> additions = backupFamily(summary.family());
        additions.removeAll(preferences().getStringSet("family_members", java.util.Set.of()));
        for (ArchiveStore.Document document : docs) additions.remove(document.member());
        LinearLayout body = vertical();
        Dialog dialog = centerDialog(body);
        TextView heading = text("مراجعة الاستعادة", 22, INK, true);
        heading.setAccessibilityHeading(true);
        append(body, heading, 0);
        append(body, text("تُضاف السجلات التالية إلى البيانات الموجودة على جهازك.", 15, MUTED, false), 8);
        append(body, restoreCount("المستمسكات", summary.working()), 11);
        append(body, restoreCount("أفراد العائلة", additions.size()), 6);
        append(body, restoreCount("ملفات PDF", summary.saved()), 6);
        LinearLayout actions = horizontal();
        actions.setGravity(Gravity.END);
        actions.addView(button("إلغاء", Color.TRANSPARENT, ACCENT, dialog::dismiss));
        actions.addView(button("استعادة النسخة", PRIMARY, INK, () -> {
            pendingRestore = null;
            dialog.dismiss();
            applyBackup(prepared);
        }));
        append(body, actions, 12);
        dialog.setOnDismissListener(unused -> {
            if (pendingRestore == prepared) {
                pendingRestore = null;
                worker.execute(prepared::close);
            }
        });
        dialog.show();
    }

    private LinearLayout restoreCount(String label, int count) {
        LinearLayout row = horizontal();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(8), dp(10), dp(8));
        row.setBackground(shape(PALE, 10));
        append(row, text(label, 15, INK, false), 0, 1);
        row.addView(text(Integer.toString(count), 17, ACCENT, true));
        return row;
    }

    private void applyBackup(BackupArchive.Prepared prepared) {
        runJob("جارٍ التحقق والاستعادة…", () -> {
            try (prepared) {
                BackupArchive.Restored result = prepared.apply();
                java.util.Set<String> names = backupFamily(result.family());
                names.addAll(preferences().getStringSet("family_members", java.util.Set.of()));
                preferences().edit().putStringSet("family_members", names).apply();
                return null;
            }
        }, result -> {
            docs = orderedDocuments();
            saved = pdfArchive.list();
            thumbnails.evictAll();
            showHome();
            notifyUser("تمت استعادة المستمسكات بنجاح");
        }, () -> notifyUser("تعذر استعادة النسخة، حاول مرة أخرى"));
    }

    private java.util.Set<String> backupFamily(byte[] data) {
        java.util.Set<String> names = new java.util.HashSet<>();
        try {
            org.json.JSONArray values = new org.json.JSONArray(new String(data, java.nio.charset.StandardCharsets.UTF_8));
            for (int i = 0; i < values.length(); i++) {
                String name = values.optString(i, "").trim();
                if (!name.isEmpty() && name.length() <= 60) names.add(name);
            }
        } catch (org.json.JSONException ignored) {}
        return names;
    }

    private void askPassword(String title, boolean confirm, Consumer<char[]> action) {
        LinearLayout layout = vertical();
        EditText first = passwordField("كلمة المرور");
        EditText second = confirm ? passwordField("تأكيد كلمة المرور") : null;
        append(layout, eyeField(first), 0);
        if (second != null) append(layout, eyeField(second), 7);
        showDialogForm(title, null, layout, "متابعة", dialog -> {
            char[] password = passwordFrom(first, second, confirm);
            if (password == null) return;
            dialog.dismiss();
            action.accept(password);
        });
    }

    private char[] passwordFrom(EditText first, EditText second, boolean confirm) {
        Editable data = first.getText();
        if (data.length() < (confirm ? 6 : 1)) {
            first.setError(uiText(confirm ? "استخدم ستة أحرف على الأقل" : "أدخل كلمة المرور"));
            return null;
        }
        if (second != null && !TextUtils.equals(data, second.getText())) {
            second.setError(uiText("كلمتا المرور مختلفتان"));
            return null;
        }
        char[] password = new char[data.length()];
        data.getChars(0, data.length(), password, 0);
        data.clear();
        if (second != null) second.getText().clear();
        return password;
    }

    private EditText passwordField(String hint) {
        EditText field = new EditText(this);
        field.setHint(uiText(hint));
        field.setSingleLine(true);
        field.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        field.setTextSize(sp(15));
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(60)});
        return field;
    }

    private void showLocked() {
        screen = Screen.LOCKED;
        startScreen();
        header("مستمسكاتي", null, null);
        append(root, text("الأرشيف مقفل", 23, INK, true), 23);
        append(root, button("فتح الأرشيف", PRIMARY, INK, () -> unlock(this::afterUnlock)), 14);
    }

    private void unlock(Runnable onSuccess) {
        BiometricManager manager = getSystemService(BiometricManager.class);
        if (manager == null || manager.canAuthenticate(AUTHENTICATORS) != BiometricManager.BIOMETRIC_SUCCESS) {
            notifyUser("أضف بصمة أو رمز قفل من إعدادات الجهاز.");
            return;
        }
        if (authentication != null) authentication.cancel();
        authentication = new CancellationSignal();
        BiometricPrompt prompt = new BiometricPrompt.Builder(this).setTitle(uiText("فتح مستمسكاتي"))
                .setAllowedAuthenticators(AUTHENTICATORS).build();
        prompt.authenticate(authentication, getMainExecutor(), new BiometricPrompt.AuthenticationCallback() {
            @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) {
                authentication = null;
                onSuccess.run();
            }
            @Override public void onAuthenticationError(int code, CharSequence message) { authentication = null; }
        });
    }

    private void pruneTransfers() {
        long cutoff = System.currentTimeMillis() - 24 * 60 * 60 * 1000L;
        BackupArchive.prune(getFilesDir(), cutoff);
        for (String kind : List.of("capture", "exports", "backups")) {
            File[] entries = TransferProvider.folder(this, kind).listFiles();
            if (entries != null) for (File file : entries) {
                if (file.lastModified() < cutoff && !file.equals(cameraOutput) && !file.equals(pendingPdf) && !file.equals(pendingBackup)) file.delete();
            }
        }
    }

    private <T> void runJob(String label, Callable<T> action, Consumer<T> result) {
        runJob(label, action, result, () -> notifyUser("تعذّرت العملية. حاول مرة أخرى."));
    }

    private <T> void runJob(String label, Callable<T> action, Consumer<T> result, Runnable failed) {
        runJob(label, action, result, failed, abandoned -> {});
    }

    private <T> void runJob(String label, Callable<T> action, Consumer<T> result, Runnable failed,
                            Consumer<T> discard) {
        if (busy) return;
        busy = true;
        if (cropView != null) cropView.setEditable(false);
        LinearLayout indicator = horizontal();
        indicator.setGravity(Gravity.CENTER_VERTICAL);
        indicator.setPadding(dp(20), dp(16), dp(20), dp(16));
        ProgressBar progress = new ProgressBar(this);
        progress.setIndeterminateTintList(ColorStateList.valueOf(ACCENT));
        indicator.addView(progress, new LinearLayout.LayoutParams(dp(26), dp(26)));
        append(indicator, text(label, 15, INK, false), 13, 1);
        Dialog status = centerDialog(indicator);
        status.setCancelable(false);
        Runnable showProgress = () -> { if (!isFinishing() && !isDestroyed()) status.show(); };
        ui.postDelayed(showProgress, 170);
        worker.execute(() -> {
            try {
                T value = action.call();
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) discard.accept(value);
                    else complete(status, showProgress, () -> result.accept(value));
                });
            } catch (Exception | OutOfMemoryError failure) {
                android.util.Log.w("Mustamsakati", "Operation could not finish", failure);
                runOnUiThread(() -> complete(status, showProgress, failed));
            }
        });
    }

    private void complete(Dialog status, Runnable showProgress, Runnable callback) {
        ui.removeCallbacks(showProgress);
        busy = false;
        if (isFinishing() || isDestroyed()) return;
        if (status.isShowing()) status.dismiss();
        if (cropView != null) cropView.setEditable(true);
        callback.run();
    }

    @Override public void onBackPressed() { goBack(); }

    private void goBack() {
        if (busy) return;
        if (drawerOverlay != null) closeDrawer();
        else if (screen == Screen.CROP) discardCrop();
        else if (screen == Screen.PAGE) showDocument(current);
        else if (screen == Screen.PDF) { if (pdfBack != null) pdfBack.run(); else showSaved(); }
        else if (screen == Screen.DETAILS || screen == Screen.SAVED || screen == Screen.SETTINGS) showHome();
        else finish();
    }

    @Override protected void onDestroy() {
        if (authentication != null) authentication.cancel();
        if (pendingRestore != null) {
            BackupArchive.Prepared prepared = pendingRestore;
            pendingRestore = null;
            worker.execute(prepared::close);
        }
        ui.removeCallbacksAndMessages(null);
        worker.shutdown();
        super.onDestroy();
    }

    private void startScreen() {
        closeDrawer();
        getWindow().setStatusBarColor(BACKGROUND);
        getWindow().setNavigationBarColor(BACKGROUND);
        screenHost = new FrameLayout(this);
        root = vertical();
        root.setBackgroundColor(BACKGROUND);
        root.setLayoutDirection(layoutDirection());
        root.setPadding(dp(16), dp(6), dp(16), dp(10));
        root.setOnApplyWindowInsetsListener((view, compatibility) -> {
            Insets safe = compatibility.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout()
                    | WindowInsets.Type.ime());
            view.setPadding(safe.left + dp(16), safe.top + dp(6), safe.right + dp(16), safe.bottom + dp(10));
            return WindowInsets.CONSUMED;
        });
        screenHost.addView(root, new FrameLayout.LayoutParams(-1, -1));
        setContentView(screenHost);
        root.requestApplyInsets();
        View content = root;
        content.post(() -> {
            android.view.WindowInsetsController controller = content.getWindowInsetsController();
            int bars = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            if (controller != null) controller.setSystemBarsAppearance(lightAppearance ? bars : 0, bars);
        });
    }

    private void navigation(String title, View start, View end) {
        LinearLayout bar = horizontal();
        bar.setGravity(Gravity.CENTER_VERTICAL);
        int actionWidth = dp(44);
        if (end instanceof TextView label) {
            actionWidth = Math.max(actionWidth, Math.min(dp(100), (int) Math.ceil(label.getPaint().measureText(label.getText().toString()))
                    + label.getPaddingLeft() + label.getPaddingRight() + dp(2)));
        }
        bar.addView(start == null ? new View(this) : start, new LinearLayout.LayoutParams(actionWidth, dp(44)));
        TextView heading = text(title, 20, INK, true);
        heading.setGravity(Gravity.CENTER);
        heading.setAccessibilityHeading(true);
        append(bar, heading, 4, 1);
        bar.addView(end == null ? new View(this) : end, new LinearLayout.LayoutParams(actionWidth, dp(44)));
        append(root, bar, 4);
        View divider = new View(this);
        divider.setBackgroundColor(BORDER);
        LinearLayout.LayoutParams line = new LinearLayout.LayoutParams(-1, dp(1));
        line.topMargin = dp(9);
        root.addView(divider, line);
    }

    private LinearLayout decoratedButton(String label, int mark, int fill, int color, Runnable action) {
        LinearLayout button = horizontal();
        button.setGravity(Gravity.CENTER);
        button.setMinimumHeight(dp(52));
        button.setPadding(dp(10), dp(8), dp(10), dp(8));
        button.setBackground(ripple(fill, 16));
        UiMark icon = new UiMark(this, mark, color);
        button.addView(icon, new LinearLayout.LayoutParams(dp(21), dp(21)));
        TextView title = text(label, 15, color, true);
        title.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-2, -2);
        size.setMarginStart(dp(6));
        button.addView(title, size);
        button.setFocusable(true);
        button.setOnClickListener(view -> { if (!busy) action.run(); });
        return button;
    }

    private GradientDrawable bordered(int fill, int radius, int border, boolean dashed) {
        GradientDrawable drawable = shape(fill, radius);
        if (dashed) drawable.setStroke(dp(1), border, dp(6), dp(4));
        else drawable.setStroke(dp(1), border);
        return drawable;
    }

    private View iconButton(int mark, String label, Runnable action) {
        android.widget.FrameLayout control = new android.widget.FrameLayout(this);
        control.setBackground(ripple(PALE, 14));
        control.setContentDescription(uiText(label));
        control.setOnClickListener(view -> { if (!busy) action.run(); });
        control.setFocusable(true);
        UiMark icon = new UiMark(this, mark, INK);
        control.addView(icon, new android.widget.FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER));
        return control;
    }

    private View pictureTile(String title, int mark, boolean large, Runnable action) {
        LinearLayout tile = vertical();
        tile.setGravity(Gravity.CENTER);
        tile.setPadding(dp(5), dp(9), dp(5), dp(8));
        boolean capture = mark == UiMark.CAMERA && large;
        tile.setMinimumHeight(dp(large ? 125 : 94));
        tile.setBackground(bordered(capture ? PRIMARY : PALE, large ? 20 : 16, capture ? ACCENT : BORDER, false));
        int ink = capture ? ON_ACTION : ACCENT;
        UiMark art = new UiMark(this, mark, ink);
        art.setBackground(shape(capture ? ACTION : PRIMARY, 12));
        tile.addView(art, new LinearLayout.LayoutParams(dp(large ? 47 : 38), dp(large ? 47 : 38)));
        TextView label = text(title, large ? 15 : 13, INK, large);
        label.setGravity(Gravity.CENTER);
        append(tile, label, 8);
        tile.setFocusable(true);
        tile.setOnClickListener(view -> { if (!busy) action.run(); });
        return tile;
    }

    private android.app.Dialog bottomSheet(String title, String subtitle, LinearLayout body) {
        android.app.Dialog dialog = new android.app.Dialog(this);
        android.view.Window window = dialog.getWindow();
        window.requestFeature(android.view.Window.FEATURE_NO_TITLE);
        window.setBackgroundDrawableResource(android.R.color.transparent);
        window.setGravity(Gravity.BOTTOM);
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.setDimAmount(.68f);
        LinearLayout shell = vertical();
        shell.setLayoutDirection(layoutDirection());
        shell.setPadding(dp(20), dp(12), dp(20), dp(18));
        shell.setBackground(bordered(PAPER, 28, BORDER, false));
        View grip = new View(this);
        grip.setBackground(shape(BORDER, 3));
        LinearLayout.LayoutParams gripSize = new LinearLayout.LayoutParams(dp(34), dp(4));
        gripSize.gravity = Gravity.CENTER_HORIZONTAL;
        shell.addView(grip, gripSize);
        LinearLayout titleRow = horizontal();
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView heading = text(title, 24, INK, true);
        heading.setAccessibilityHeading(true);
        append(titleRow, heading, 0, 1);
        titleRow.addView(iconButton(UiMark.CLOSE, "إغلاق", dialog::dismiss),
                new LinearLayout.LayoutParams(dp(42), dp(42)));
        append(shell, titleRow, 14);
        append(shell, text(subtitle, 14, MUTED, false), 2);
        ScrollView scroller = new ScrollView(this) {
            @Override protected void onMeasure(int width, int height) {
                int limit = Math.round(getResources().getDisplayMetrics().heightPixels * .65f);
                super.onMeasure(width, MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST));
            }
        };
        scroller.setVerticalScrollBarEnabled(false);
        scroller.addView(body, new ScrollView.LayoutParams(-1, -2));
        append(shell, scroller, 12);
        dialog.setContentView(shell);
        window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT);
        return dialog;
    }

    private LinearLayout filterStrip(LinearLayout body) {
        android.widget.HorizontalScrollView scroller = new android.widget.HorizontalScrollView(this);
        scroller.setHorizontalScrollBarEnabled(false);
        scroller.setFillViewport(true);
        LinearLayout row = horizontal();
        row.setGravity(Gravity.START);
        scroller.addView(row, new android.widget.HorizontalScrollView.LayoutParams(-2, -2));
        append(body, scroller, 7);
        return row;
    }

    private void updateFilters(LinearLayout strip, String all, java.util.Set<String> values, String selected,
                               Consumer<String> consumer) {
        strip.removeAllViews();
        filterChip(strip, all, "", selected, consumer);
        for (String value : values) filterChip(strip, value, value, selected, consumer);
    }

    private void filterChip(LinearLayout strip, String label, String value, String selected, Consumer<String> consumer) {
        boolean active = selected.equals(value);
        TextView chip = button(active ? "✓ " + label : label, active ? PRIMARY : PALE,
                active ? ACCENT : MUTED, () -> consumer.accept(value));
        chip.setMinHeight(dp(38));
        chip.setBackground(bordered(active ? PRIMARY : PALE, 99, active ? ACCENT : BORDER, false));
        chip.setPadding(dp(13), dp(5), dp(13), dp(5));
        chip.setSelected(active);
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-2, -2);
        size.setMarginEnd(dp(6));
        strip.addView(chip, size);
    }

    private void header(String title, String action, Runnable click) {
        LinearLayout bar = horizontal();
        bar.setGravity(Gravity.CENTER_VERTICAL);
        TextView label = text(title, 25, INK, true);
        label.setAccessibilityHeading(true);
        append(bar, label, 0, 1);
        if (action != null) bar.addView(button(action, PALE, INK, click), new LinearLayout.LayoutParams(-2, dp(42)));
        append(root, bar, 4);
    }

    private ScrollView scroll(LinearLayout parent, boolean weight) {
        ScrollView view = new ScrollView(this);
        view.setFillViewport(true);
        view.setVerticalScrollBarEnabled(false);
        parent.addView(view, new LinearLayout.LayoutParams(-1, weight ? 0 : -2, weight ? 1 : 0));
        return view;
    }

    private LinearLayout scrollContent(ScrollView scroll) {
        LinearLayout content = vertical();
        content.setPadding(0, 0, 0, dp(10));
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        return content;
    }

    private TextView text(String value, int size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(uiText(value));
        view.setTextSize(sp(size));
        view.setTextColor(color);
        view.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        view.setTypeface(bold ? strongFont : regularFont);
        return view;
    }

    private TextView statusPill(String value, int fill, int ink) {
        TextView view = text(value, 12, ink, true);
        view.setGravity(Gravity.CENTER);
        view.setPadding(dp(10), dp(4), dp(10), dp(4));
        view.setBackground(shape(fill, 99));
        return view;
    }

    private TextView button(String label, int fill, int color, Runnable action) {
        TextView view = text(label, 14, color, true);
        view.setGravity(Gravity.CENTER);
        view.setPadding(dp(7), dp(8), dp(7), dp(8));
        view.setMinHeight(dp(48));
        view.setBackground(ripple(fill, 16));
        view.setFocusable(true);
        view.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host,
                    android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(android.widget.Button.class.getName());
            }
        });
        view.setOnClickListener(clicked -> { if (!busy) action.run(); });
        return view;
    }

    private LinearLayout vertical() { return layout(LinearLayout.VERTICAL); }
    private LinearLayout horizontal() { return layout(LinearLayout.HORIZONTAL); }

    private LinearLayout layout(int orientation) {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(orientation);
        return layout;
    }

    private void append(LinearLayout parent, View child, int gap) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(gap);
        parent.addView(child, params);
    }

    private void append(LinearLayout parent, View child, int gap, float weight) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, weight);
        params.setMarginStart(dp(gap));
        parent.addView(child, params);
    }

    private static int mix(int foreground, int background, float amount) {
        return Color.rgb(
                Math.round(Color.red(background) + (Color.red(foreground) - Color.red(background)) * amount),
                Math.round(Color.green(background) + (Color.green(foreground) - Color.green(background)) * amount),
                Math.round(Color.blue(background) + (Color.blue(foreground) - Color.blue(background)) * amount));
    }

    private GradientDrawable shape(int color, int radius) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(color);
        background.setCornerRadius(dp(radius));
        return background;
    }

    private RippleDrawable ripple(int color, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(lightAppearance ? 0x20000000 : 0x25FFFFFF),
                shape(color, radius), shape(Color.WHITE, radius));
    }

    private static String normalize(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFKD).replaceAll("\\p{M}", "")
                .replace('ى', 'ي').replace('ة', 'ه').replace("ـ", "").trim().toLowerCase(Locale.ROOT);
    }

    private void notifyUser(String message) { Toast.makeText(this, uiText(message), Toast.LENGTH_LONG).show(); }
    private float sp(float size) { return size * fontScale; }
    private int dp(float value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
