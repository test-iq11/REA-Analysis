package iq.mustamsakati.rebuild;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.ImageFormat;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.SurfaceTexture;
import android.graphics.drawable.GradientDrawable;
import android.hardware.Camera;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Comparator;
import java.util.List;

@SuppressWarnings("deprecation")
public final class CameraCaptureActivity extends Activity implements TextureView.SurfaceTextureListener {
    static final String OUTPUT = "output";
    static final String TITLE = "title";
    static final String ASPECT = "aspect";
    static final String CARD = "card";
    static final String ACCENT = "accent";
    static final int CHOOSE_GALLERY = RESULT_FIRST_USER;
    private static final int CAMERA_PERMISSION = 301;
    private static final int BACKGROUND = 0xFF050605;
    private static final int SURFACE = 0xFF1B1E1F;
    private static final int WHITE = 0xFFF2F5F1;
    private static final long MAX_JPEG_PIXELS = 12_500_000;
    private static final long FOCUS_TIMEOUT_MS = 1150;
    private static final long JPEG_TIMEOUT_MS = 8000;

    private HandlerThread cameraThread;
    private Handler cameraHandler;
    private FrameLayout stage;
    private TextureView preview;
    private Guide guide;
    private TextView status;
    private TextView shutter;
    private FrameLayout flash;
    private volatile SurfaceTexture activeTexture;
    private volatile boolean resumed;
    private boolean requestedPermission;
    private File output;
    private Camera camera;
    private int previewWidth;
    private int previewHeight;
    private int accent;
    private float fontScale;
    private AppTypography.Family fontFamily;
    private String readyLabel;
    private CameraQuality.Frame pastFrame;
    private CameraQuality.Advice lastAdvice = CameraQuality.Advice.READY;
    private long nextSample;
    private long previewStarted;
    private int previewDisplayAngle;
    private int previewOrientation;
    private int focusRequest;
    private int captureRequest;
    private boolean canFocus;
    private boolean takingPhoto;
    private boolean torchSupported;
    private boolean torchOn;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        String name = getIntent().getStringExtra(OUTPUT);
        if (name == null || !name.matches("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}\\.jpg")) {
            finish();
            return;
        }
        output = new File(TransferProvider.folder(this, "capture"), name);
        accent = getIntent().getIntExtra(ACCENT, AppearanceAccent.OLIVE.darkText);
        fontFamily = AppTypography.family(this);
        fontScale = AppTypography.size(this) / 100f;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setDecorFitsSystemWindows(false);
        cameraThread = new HandlerThread("mustamsakati-camera");
        cameraThread.start();
        cameraHandler = new Handler(cameraThread.getLooper());
        requestedPermission = state != null && state.getBoolean("requested");
        showControls();
    }

    private void showControls() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setLayoutDirection(UiLanguage.isEnglish(this) ? View.LAYOUT_DIRECTION_LTR : View.LAYOUT_DIRECTION_RTL);
        root.setBackgroundColor(BACKGROUND);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            Insets safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            return WindowInsets.CONSUMED;
        });
        LinearLayout toolbar = new LinearLayout(this);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        toolbar.setPadding(dp(14), dp(6), dp(14), dp(7));
        toolbar.addView(cameraControl(UiMark.BACK, "رجوع", this::finish), new LinearLayout.LayoutParams(dp(46), dp(46)));
        String requestedTitle = getIntent().getStringExtra(TITLE);
        TextView title = label("التقاط صورة", 22, WHITE, true);
        title.setAccessibilityHeading(true);
        toolbar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        flash = cameraControl(UiMark.FLASH_OFF, "تشغيل الفلاش", this::toggleTorch);
        updateFlash(false, false);
        toolbar.addView(flash, new LinearLayout.LayoutParams(dp(46), dp(46)));
        root.addView(toolbar, new LinearLayout.LayoutParams(-1, -2));
        if (requestedTitle != null && !requestedTitle.equals("التقاط صورة")) {
            TextView document = label(requestedTitle, 14, 0xFFB3BCB8, false);
            document.setPadding(dp(16), 0, dp(16), dp(9));
            root.addView(document, new LinearLayout.LayoutParams(-1, -2));
        }

        stage = new FrameLayout(this);
        stage.setBackgroundColor(BACKGROUND);
        stage.setClipChildren(true);
        preview = new TextureView(this);
        preview.setSurfaceTextureListener(this);
        stage.addView(preview, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        float requested = getIntent().getFloatExtra(ASPECT, 85.6f / 53.98f);
        guide = new Guide(Float.isFinite(requested) && requested > 0.2f && requested < 3f
                ? requested : 85.6f / 53.98f);
        stage.addView(guide, new FrameLayout.LayoutParams(-1, -1));
        guide.setOnClickListener(view -> focusAt(guide.area.centerX(), guide.area.centerY()));
        guide.setOnTouchListener((view, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_UP) focusAt(event.getX(), event.getY());
            return true;
        });
        stage.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) fitPreview();
        });
        root.addView(stage, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.VERTICAL);
        controls.setGravity(Gravity.CENTER);
        controls.setPadding(dp(10), dp(9), dp(10), dp(13));
        controls.setBackgroundColor(BACKGROUND);
        readyLabel = getIntent().getBooleanExtra(CARD, false)
                ? "ضع البطاقة داخل الإطار بحيث تظهر حوافها الأربع" : "ضع المستمسك داخل الإطار";
        status = label(readyLabel, 15, WHITE, false);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        controls.addView(status, new LinearLayout.LayoutParams(-1, -2));
        FrameLayout row = new FrameLayout(this);
        FrameLayout shutterSlot = new FrameLayout(this);
        shutter = label("", 15, BACKGROUND, true);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(accent);
        circle.setStroke(dp(3), BACKGROUND);
        shutter.setBackground(circle);
        shutter.setContentDescription(UiLanguage.text(this, "التقاط صورة"));
        shutter.setEnabled(false);
        shutter.setAlpha(.5f);
        shutter.setOnClickListener(view -> takePicture());
        GradientDrawable ring = new GradientDrawable();
        ring.setShape(GradientDrawable.OVAL);
        ring.setColor(BACKGROUND);
        ring.setStroke(dp(2), accent);
        shutterSlot.setBackground(ring);
        shutterSlot.addView(shutter, new FrameLayout.LayoutParams(dp(72), dp(72), Gravity.CENTER));
        shutterSlot.addView(new UiMark(this, UiMark.CAMERA, BACKGROUND),
                new FrameLayout.LayoutParams(dp(32), dp(32), Gravity.CENTER));
        row.addView(shutterSlot, new FrameLayout.LayoutParams(dp(84), dp(84), Gravity.CENTER));
        FrameLayout gallery = cameraControl(UiMark.GALLERY, "اختيار من المعرض", () -> {
            setResult(CHOOSE_GALLERY);
            finish();
        });
        FrameLayout.LayoutParams gallerySize = new FrameLayout.LayoutParams(dp(46), dp(46), Gravity.LEFT | Gravity.CENTER_VERTICAL);
        gallerySize.leftMargin = dp(25);
        row.addView(gallery, gallerySize);
        LinearLayout.LayoutParams shutterSize = new LinearLayout.LayoutParams(-1, dp(90));
        shutterSize.topMargin = dp(8);
        controls.addView(row, shutterSize);
        TextView shutterLabel = label("التقاط", 14, WHITE, false);
        shutterLabel.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        controls.addView(shutterLabel);
        root.addView(controls, new LinearLayout.LayoutParams(-1, -2));
        setContentView(root);
        root.requestApplyInsets();
    }

    private FrameLayout cameraControl(int mark, String title, Runnable click) {
        FrameLayout control = new FrameLayout(this);
        GradientDrawable surface = new GradientDrawable();
        surface.setColor(SURFACE);
        surface.setCornerRadius(dp(14));
        control.setBackground(surface);
        control.addView(new UiMark(this, mark, WHITE), new FrameLayout.LayoutParams(dp(27), dp(27), Gravity.CENTER));
        control.setFocusable(true);
        control.setContentDescription(UiLanguage.text(this, title));
        control.setOnClickListener(view -> click.run());
        return control;
    }

    private void updateFlash(boolean supported, boolean active) {
        flash.setEnabled(supported);
        flash.setAlpha(supported ? 1f : .48f);
        flash.setSelected(active);
        flash.setContentDescription(UiLanguage.text(this, active ? "إطفاء الفلاش" : "تشغيل الفلاش"));
        flash.removeAllViews();
        flash.addView(new UiMark(this, active ? UiMark.FLASH : UiMark.FLASH_OFF, active ? accent : WHITE),
                new FrameLayout.LayoutParams(dp(27), dp(27), Gravity.CENTER));
    }

    private void toggleTorch() {
        cameraHandler.post(() -> {
            Camera device = camera;
            if (device == null || !resumed || takingPhoto || !torchSupported) return;
            try {
                Camera.Parameters config = device.getParameters();
                boolean next = !torchOn;
                config.setFlashMode(next ? Camera.Parameters.FLASH_MODE_TORCH : Camera.Parameters.FLASH_MODE_OFF);
                device.setParameters(config);
                torchOn = next;
                runOnUiThread(() -> { if (resumed && !isFinishing()) updateFlash(true, next); });
            } catch (RuntimeException failure) {
                showStatus("تعذّر تشغيل الفلاش.");
            }
        });
    }

    private void showStatus(String message) {
        runOnUiThread(() -> { if (resumed && !isFinishing()) status.setText(UiLanguage.text(this, message)); });
    }

    private TextView label(String text, int size, int color, boolean strong) {
        TextView view = new TextView(this);
        view.setText(UiLanguage.text(this, text));
        view.setTextColor(color);
        view.setTextSize(size * fontScale);
        view.setTypeface(AppTypography.face(this, fontFamily, strong));
        view.setGravity(Gravity.CENTER);
        return view;
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        if (cameraHandler == null) return;
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startWhenReady();
        } else if (!requestedPermission) {
            requestedPermission = true;
            requestPermissions(new String[]{Manifest.permission.CAMERA}, CAMERA_PERMISSION);
        }
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        if (request != CAMERA_PERMISSION) return;
        if (grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED) startWhenReady();
        else unavailable("يرجى السماح للتطبيق باستخدام الكاميرا من إعدادات الهاتف");
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean("requested", requestedPermission);
    }

    @Override protected void onPause() {
        resumed = false;
        if (cameraHandler != null) cameraHandler.post(this::releaseCamera);
        if (shutter != null) { shutter.setEnabled(false); shutter.setAlpha(.5f); }
        if (flash != null) updateFlash(false, false);
        super.onPause();
    }

    @Override protected void onDestroy() {
        if (cameraThread != null) cameraThread.quitSafely();
        super.onDestroy();
    }

    @Override public void onSurfaceTextureAvailable(SurfaceTexture texture, int width, int height) {
        activeTexture = texture;
        startWhenReady();
    }

    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture texture, int width, int height) { fitPreview(); }
    @Override public void onSurfaceTextureUpdated(SurfaceTexture texture) {}

    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture texture) {
        activeTexture = null;
        if (cameraHandler != null) cameraHandler.post(this::releaseCamera);
        return true;
    }

    private void startWhenReady() {
        SurfaceTexture texture = activeTexture;
        if (!resumed || texture == null || cameraHandler == null
                || checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return;
        int orientation = switch (getDisplay().getRotation()) {
            case Surface.ROTATION_90 -> 90;
            case Surface.ROTATION_180 -> 180;
            case Surface.ROTATION_270 -> 270;
            default -> 0;
        };
        cameraHandler.post(() -> openCamera(texture, orientation));
    }

    private void openCamera(SurfaceTexture texture, int displayAngle) {
        if (!resumed || activeTexture != texture || camera != null) return;
        try {
            int id = backCamera();
            if (id < 0) { unavailable("الكاميرا غير متاحة على هذا الجهاز."); return; }
            Camera.CameraInfo info = new Camera.CameraInfo();
            Camera.getCameraInfo(id, info);
            camera = Camera.open(id);
            Camera.Parameters config = camera.getParameters();
            Camera.Size jpeg = captureSize(config.getSupportedPictureSizes());
            Camera.Size live = previewSize(config.getSupportedPreviewSizes(), jpeg);
            config.setPictureSize(jpeg.width, jpeg.height);
            config.setPreviewSize(live.width, live.height);
            List<Integer> formats = config.getSupportedPreviewFormats();
            if (formats != null && formats.contains(ImageFormat.NV21)) config.setPreviewFormat(ImageFormat.NV21);
            config.setJpegQuality(98);
            previewOrientation = (info.orientation - displayAngle + 360) % 360;
            config.setRotation(previewOrientation);
            List<String> whiteBalance = config.getSupportedWhiteBalance();
            if (whiteBalance != null && whiteBalance.contains(Camera.Parameters.WHITE_BALANCE_AUTO)) {
                config.setWhiteBalance(Camera.Parameters.WHITE_BALANCE_AUTO);
            }
            List<String> focusModes = config.getSupportedFocusModes();
            if (focusModes != null && focusModes.contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE)) {
                config.setFocusMode(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE);
            } else if (focusModes != null && focusModes.contains(Camera.Parameters.FOCUS_MODE_AUTO)) {
                config.setFocusMode(Camera.Parameters.FOCUS_MODE_AUTO);
            }
            List<String> flashModes = config.getSupportedFlashModes();
            boolean canUseTorch = flashModes != null && flashModes.contains(Camera.Parameters.FLASH_MODE_TORCH)
                    && flashModes.contains(Camera.Parameters.FLASH_MODE_OFF);
            if (canUseTorch) config.setFlashMode(Camera.Parameters.FLASH_MODE_OFF);
            camera.setParameters(config);
            torchSupported = canUseTorch;
            String focus = config.getFocusMode();
            canFocus = Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE.equals(focus) || Camera.Parameters.FOCUS_MODE_AUTO.equals(focus);
            camera.setDisplayOrientation(previewOrientation);
            texture.setDefaultBufferSize(live.width, live.height);
            camera.setPreviewTexture(texture);
            if (config.getPreviewFormat() == ImageFormat.NV21) startQualityChecks(camera, live, previewOrientation);
            camera.startPreview();
            previewStarted = SystemClock.elapsedRealtime();
            previewDisplayAngle = displayAngle;
            boolean vertical = previewOrientation % 180 == 90;
            runOnUiThread(() -> {
                if (isFinishing() || !resumed || texture != activeTexture) return;
                previewWidth = vertical ? live.height : live.width;
                previewHeight = vertical ? live.width : live.height;
                fitPreview();
                updateFlash(canUseTorch, false);
                shutter.setEnabled(true);
                shutter.setAlpha(1f);
            });
        } catch (RuntimeException | IOException failure) {
            releaseCamera();
            unavailable("تعذّر تشغيل الكاميرا. يمكنك اختيار صورة من المعرض.");
        }
    }

    private void startQualityChecks(Camera device, Camera.Size size, int orientation) {
        int bufferSize = size.width * size.height * ImageFormat.getBitsPerPixel(ImageFormat.NV21) / 8;
        device.addCallbackBuffer(new byte[bufferSize]);
        device.addCallbackBuffer(new byte[bufferSize]);
        device.setPreviewCallbackWithBuffer((bytes, source) -> {
            if (source != camera || bytes == null) return;
            try {
                long now = SystemClock.elapsedRealtime();
                if (!resumed || takingPhoto || now < nextSample || bytes.length < size.width * size.height) return;
                nextSample = now + 550;
                CameraQuality.Frame frame = CameraQuality.sample(bytes, size.width, size.height, orientation);
                CameraQuality.Advice advice = CameraQuality.inspect(frame, pastFrame, guide.aspect);
                pastFrame = frame;
                if (advice == lastAdvice) runOnUiThread(() -> showAdvice(advice));
                lastAdvice = advice;
            } finally {
                if (source == camera) source.addCallbackBuffer(bytes);
            }
        });
    }

    private void showAdvice(CameraQuality.Advice advice) {
        if (!resumed || isFinishing() || !shutter.isEnabled()) return;
        String message = UiLanguage.text(this, advice.label == null ? readyLabel : advice.label);
        if (message.contentEquals(status.getText())) return;
        status.setText(message);
        status.setTextColor(advice == CameraQuality.Advice.READY ? WHITE : 0xFFFFC788);
    }

    private static int backCamera() {
        Camera.CameraInfo info = new Camera.CameraInfo();
        for (int i = 0; i < Camera.getNumberOfCameras(); i++) {
            Camera.getCameraInfo(i, info);
            if (info.facing == Camera.CameraInfo.CAMERA_FACING_BACK) return i;
        }
        return -1;
    }

    private static Camera.Size captureSize(List<Camera.Size> sizes) {
        Comparator<Camera.Size> size = Comparator.comparingLong(s -> (long) s.width * s.height);
        return sizes.stream().filter(s -> (long) s.width * s.height <= MAX_JPEG_PIXELS).max(size)
                .orElseGet(() -> sizes.stream().min(size).orElseThrow());
    }

    private static Camera.Size previewSize(List<Camera.Size> sizes, Camera.Size jpeg) {
        double ratio = (double) jpeg.width / jpeg.height;
        return sizes.stream().min(Comparator.comparingDouble(size -> 5 * Math.abs((double) size.width / size.height - ratio)
                + Math.abs(Math.log((double) size.width * size.height / 1_100_000)))).orElseThrow();
    }

    private void fitPreview() {
        if (stage == null || stage.getWidth() == 0 || stage.getHeight() == 0) return;
        int width = stage.getWidth(), height = stage.getHeight();
        if (previewWidth > 0 && previewHeight > 0) {
            float scale = Math.min((float) width / previewWidth, (float) height / previewHeight);
            width = Math.max(1, Math.round(previewWidth * scale));
            height = Math.max(1, Math.round(previewHeight * scale));
        }
        FrameLayout.LayoutParams frame = (FrameLayout.LayoutParams) preview.getLayoutParams();
        if (frame.width != width || frame.height != height) {
            frame.width = width;
            frame.height = height;
            preview.setLayoutParams(frame);
        }
        float x = (stage.getWidth() - width) / 2f, y = (stage.getHeight() - height) / 2f;
        guide.area.set(x, y, x + width, y + height);
        guide.invalidate();
    }

    private void takePicture() {
        shutter.setEnabled(false);
        shutter.setAlpha(.5f);
        status.setTextColor(WHITE);
        status.setText(UiLanguage.text(this, "جارٍ ضبط التركيز…"));
        cameraHandler.post(() -> {
            Camera device = camera;
            if (device == null || !resumed || takingPhoto) return;
            takingPhoto = true;
            captureRequest++;
            long settle = Math.max(0, previewStarted + 470 - SystemClock.elapsedRealtime());
            cameraHandler.postDelayed(() -> {
                if (device == camera && resumed && takingPhoto) focusThen(device, () -> captureJpeg(device));
            }, settle);
        });
    }

    private void focusAt(float x, float y) {
        if (!shutter.isEnabled() || !guide.area.contains(x, y)) return;
        double u = (x - guide.area.left) / guide.area.width();
        double v = (y - guide.area.top) / guide.area.height();
        guide.focus(x, y);
        cameraHandler.post(() -> {
            Camera device = camera;
            if (device == null || takingPhoto || !canFocus || !resumed) return;
            Geometry.Point point = sensorPoint(u, v, previewOrientation);
            int left = Math.max(-1000, Math.min(800, (int) (point.x() * 2000) - 1100));
            int top = Math.max(-1000, Math.min(800, (int) (point.y() * 2000) - 1100));
            Camera.Area area = new Camera.Area(new Rect(left, top, left + 200, top + 200), 800);
            try {
                Camera.Parameters config = device.getParameters();
                if (config.getMaxNumFocusAreas() > 0) config.setFocusAreas(List.of(area));
                if (config.getMaxNumMeteringAreas() > 0) config.setMeteringAreas(List.of(area));
                device.setParameters(config);
            } catch (RuntimeException ignored) {
                // Some devices autofocus without reporting supported focus regions reliably.
            }
            focusThen(device, () -> {});
        });
    }

    private static Geometry.Point sensorPoint(double x, double y, int rotation) {
        return switch (rotation) {
            case 90 -> new Geometry.Point(y, 1 - x);
            case 180 -> new Geometry.Point(1 - x, 1 - y);
            case 270 -> new Geometry.Point(1 - y, x);
            default -> new Geometry.Point(x, y);
        };
    }

    private void focusThen(Camera device, Runnable done) {
        int request = ++focusRequest;
        Runnable complete = () -> {
            if (request == focusRequest && camera == device && resumed) {
                focusRequest++;
                done.run();
            }
        };
        if (!canFocus) { complete.run(); return; }
        try {
            device.cancelAutoFocus();
            device.autoFocus((success, source) -> {
                if (success) complete.run();
            });
            cameraHandler.postDelayed(complete, FOCUS_TIMEOUT_MS);
        } catch (RuntimeException noFocus) { complete.run(); }
    }

    private void captureJpeg(Camera device) {
        int request = captureRequest;
        runOnUiThread(() -> status.setText(UiLanguage.text(this, "جارٍ التقاط الصورة…")));
        try {
            device.takePicture(null, null, (bytes, source) -> {
                if (camera != source || !resumed || !takingPhoto || request != captureRequest) return;
                if (bytes == null || bytes.length == 0) { retryCapture(device, "تعذّر التقاط الصورة."); return; }
                try (FileOutputStream file = new FileOutputStream(output)) {
                    file.write(bytes);
                } catch (IOException failure) {
                    retryCapture(device, "تعذّر حفظ الصورة.");
                    return;
                }
                takingPhoto = false;
                runOnUiThread(() -> { if (!isFinishing()) { setResult(RESULT_OK); finish(); } });
            });
            cameraHandler.postDelayed(() -> {
                if (camera != device || !resumed || !takingPhoto || request != captureRequest) return;
                SurfaceTexture texture = activeTexture;
                releaseCamera();
                unavailable("تعذّر التقاط الصورة.");
                if (texture != null) openCamera(texture, previewDisplayAngle);
            }, JPEG_TIMEOUT_MS);
        } catch (RuntimeException failure) { retryCapture(device, "تعذّر التقاط الصورة."); }
    }

    private void retryCapture(Camera device, String message) {
        if (camera != device || !resumed) return;
        try {
            takingPhoto = false;
            device.startPreview();
            previewStarted = SystemClock.elapsedRealtime();
            runOnUiThread(() -> {
                if (isFinishing() || !resumed) return;
                shutter.setEnabled(true);
                shutter.setAlpha(1f);
                status.setText(UiLanguage.text(this, message));
            });
        } catch (RuntimeException failure) { unavailable(message); }
    }

    private void unavailable(String message) {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            shutter.setEnabled(false);
            shutter.setAlpha(.5f);
            status.setText(UiLanguage.text(this, message));
        });
    }

    private void releaseCamera() {
        Camera current = camera;
        camera = null;
        focusRequest++;
        takingPhoto = false;
        torchSupported = false;
        torchOn = false;
        pastFrame = null;
        lastAdvice = CameraQuality.Advice.READY;
        nextSample = 0;
        if (current != null) {
            try { current.release(); } catch (RuntimeException ignored) {}
        }
    }

    private int dp(float value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private final class Guide extends View {
        final RectF area = new RectF();
        private final RectF frame = new RectF();
        private final Path dim = new Path();
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float aspect;
        private float focusX, focusY;
        private long markerUntil;

        Guide(float aspect) {
            super(CameraCaptureActivity.this);
            this.aspect = aspect;
            setContentDescription(UiLanguage.text(CameraCaptureActivity.this, "المس موضعًا على المستمسك لضبط التركيز"));
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        }

        void focus(float x, float y) {
            focusX = x;
            focusY = y;
            markerUntil = SystemClock.elapsedRealtime() + 850;
            invalidate();
            postInvalidateDelayed(850);
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float width = Math.min(area.width() * .87f, area.height() * .76f * aspect);
            if (width <= 0) return;
            float height = width / aspect;
            frame.set(area.centerX() - width / 2, area.centerY() - height / 2,
                    area.centerX() + width / 2, area.centerY() + height / 2);
            float radius = Math.min(dp(23), Math.min(width, height) * .16f);
            dim.reset();
            dim.setFillType(Path.FillType.EVEN_ODD);
            dim.addRect(area, Path.Direction.CW);
            dim.addRoundRect(frame, radius, radius, Path.Direction.CW);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x66000000);
            canvas.drawPath(dim, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(2.5f));
            paint.setColor(accent);
            canvas.drawRoundRect(frame, radius, radius, paint);
            if (SystemClock.elapsedRealtime() < markerUntil) canvas.drawCircle(focusX, focusY, dp(18), paint);
        }
    }
}
