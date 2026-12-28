package app.pococam;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.hardware.camera2.*;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.*;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.util.Size;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.util.*;

public class MainActivity extends Activity implements TextureView.SurfaceTextureListener {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private CameraManager manager;
    private CameraDevice camera;
    private CameraCaptureSession session;
    private ImageReader reader;
    private Surface previewSurface;
    private TextureView view;
    private String cameraId;
    private boolean opening, front, busy;
    private final List<byte[]> frames = new ArrayList<>();
    private static final int BURST = 6;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        manager = getSystemService(CameraManager.class);
        int background = Color.rgb(250, 250, 248);
        getWindow().setStatusBarColor(background);
        getWindow().setNavigationBarColor(background);
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setFitsSystemWindows(true);
        root.setBackgroundColor(background);

        TextView title = new TextView(this);
        title.setText("Poco Cam");
        title.setTextSize(18);
        title.setTextColor(Color.rgb(30, 30, 30));
        title.setGravity(Gravity.CENTER);
        root.addView(title, new LinearLayout.LayoutParams(-1, dp(56)));

        view = new TextureView(this);
        view.setSurfaceTextureListener(this);
        int width = getResources().getDisplayMetrics().widthPixels;
        root.addView(view, new LinearLayout.LayoutParams(width, width * 4 / 3));

        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER);
        TextView flip = label("Virar");
        flip.setOnClickListener(v -> {
            if (busy || opening) return;
            front = !front;
            closeCamera();
            openCamera();
        });
        View shoot = new View(this);
        android.graphics.drawable.GradientDrawable circle = new android.graphics.drawable.GradientDrawable();
        circle.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        circle.setColor(Color.rgb(30, 30, 30));
        circle.setStroke(dp(6), Color.rgb(215, 215, 210));
        shoot.setBackground(circle);
        shoot.setContentDescription("Tirar foto");
        shoot.setOnClickListener(v -> takePhoto());
        TextView info = label("Info");
        info.setOnClickListener(v -> showReport());
        bar.addView(flip, new LinearLayout.LayoutParams(0, dp(56), 1));
        bar.addView(shoot, new LinearLayout.LayoutParams(dp(76), dp(76)));
        bar.addView(info, new LinearLayout.LayoutParams(0, dp(56), 1));
        root.addView(bar, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.CAMERA}, 1);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private TextView label(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(16);
        t.setTextColor(Color.rgb(60, 60, 60));
        t.setGravity(Gravity.CENTER);
        return t;
    }

    @Override protected void onResume() { super.onResume(); openCamera(); }
    @Override protected void onPause() { closeCamera(); super.onPause(); }
    @Override public void onRequestPermissionsResult(int c, String[] p, int[] r) { openCamera(); }
    @Override public void onSurfaceTextureAvailable(SurfaceTexture s, int w, int h) { openCamera(); }
    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture s, int w, int h) { }
    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture s) { return true; }
    @Override public void onSurfaceTextureUpdated(SurfaceTexture s) { }

    private void openCamera() {
        if (camera != null || opening || !view.isAvailable()
                || checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return;
        try {
            for (String id : manager.getCameraIdList()) {
                Integer facing = manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING);
                if (facing != null && facing == (front ? CameraCharacteristics.LENS_FACING_FRONT
                        : CameraCharacteristics.LENS_FACING_BACK)) {
                    cameraId = id;
                    break;
                }
            }
            opening = true;
            manager.openCamera(cameraId, new CameraDevice.StateCallback() {
                @Override public void onOpened(CameraDevice d) { opening = false; camera = d; startPreview(); }
                @Override public void onDisconnected(CameraDevice d) { opening = false; d.close(); camera = null; }
                @Override public void onError(CameraDevice d, int e) {
                    opening = false; d.close(); camera = null; toast("Erro na câmera: " + e);
                }
            }, handler);
        } catch (Exception e) { opening = false; toast(e.toString()); }
    }

    private void startPreview() {
        try {
            StreamConfigurationMap map = manager.getCameraCharacteristics(cameraId)
                    .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            Size photo = largest(map.getOutputSizes(ImageFormat.JPEG));
            Size preview = new Size(640, 480);
            for (Size s : map.getOutputSizes(SurfaceTexture.class))
                if (s.getWidth() * 3 == s.getHeight() * 4 && s.getWidth() <= 1920
                        && s.getWidth() > preview.getWidth()) preview = s;
            view.getSurfaceTexture().setDefaultBufferSize(preview.getWidth(), preview.getHeight());
            previewSurface = new Surface(view.getSurfaceTexture());
            reader = ImageReader.newInstance(photo.getWidth(), photo.getHeight(), ImageFormat.JPEG, BURST + 2);
            reader.setOnImageAvailableListener(this::save, handler);
            camera.createCaptureSession(Arrays.asList(previewSurface, reader.getSurface()),
                    new CameraCaptureSession.StateCallback() {
                @Override public void onConfigured(CameraCaptureSession s) {
                    if (camera == null) return;
                    session = s;
                    try {
                        CaptureRequest.Builder b = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                        b.addTarget(previewSurface);
                        b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
                        underexpose(b);
                        s.setRepeatingRequest(b.build(), null, handler);
                    } catch (Exception e) { toast(e.toString()); }
                }
                @Override public void onConfigureFailed(CameraCaptureSession s) { toast("Falha na prévia"); }
            }, handler);
        } catch (Exception e) { toast(e.toString()); }
    }

    private void best(CaptureRequest.Builder b, CameraCharacteristics c,
            CameraCharacteristics.Key<int[]> available, CaptureRequest.Key<Integer> key, int value) {
        int[] modes = c.get(available);
        if (modes != null) for (int m : modes) if (m == value) b.set(key, value);
    }

    private void underexpose(CaptureRequest.Builder b) throws CameraAccessException {
        CameraCharacteristics c = manager.getCameraCharacteristics(cameraId);
        android.util.Range<Integer> range = c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE);
        float step = c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP).floatValue();
        if (step > 0) b.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION,
                range.clamp(Math.round(-0.5f / step)));
    }

    private void takePhoto() {
        if (session == null || busy) return;
        try {
            CameraCharacteristics c = manager.getCameraCharacteristics(cameraId);
            CaptureRequest.Builder b = camera.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
            b.addTarget(reader.getSurface());
            b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
            b.set(CaptureRequest.CONTROL_AE_LOCK, true);
            underexpose(b);
            b.set(CaptureRequest.JPEG_QUALITY, (byte) 100);
            b.set(CaptureRequest.JPEG_ORIENTATION, c.get(CameraCharacteristics.SENSOR_ORIENTATION));
            best(b, c, CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES,
                    CaptureRequest.NOISE_REDUCTION_MODE, CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY);
            best(b, c, CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES,
                    CaptureRequest.EDGE_MODE, CaptureRequest.EDGE_MODE_HIGH_QUALITY);
            best(b, c, CameraCharacteristics.TONEMAP_AVAILABLE_TONE_MAP_MODES,
                    CaptureRequest.TONEMAP_MODE, CaptureRequest.TONEMAP_MODE_HIGH_QUALITY);
            best(b, c, CameraCharacteristics.COLOR_CORRECTION_AVAILABLE_ABERRATION_MODES,
                    CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE,
                    CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE_HIGH_QUALITY);
            best(b, c, CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION,
                    CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
                    CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON);
            List<CaptureRequest> burst = Collections.nCopies(BURST, b.build());
            busy = true;
            frames.clear();
            toast("Segure firme...");
            session.captureBurst(burst, new CameraCaptureSession.CaptureCallback() {
                @Override public void onCaptureFailed(CameraCaptureSession s, CaptureRequest r, CaptureFailure f) {
                    busy = false;
                    toast("A captura falhou, tente de novo");
                }
            }, handler);
        } catch (Exception e) { busy = false; toast(e.toString()); }
    }

    private void save(ImageReader r) {
        try (Image image = r.acquireNextImage()) {
            ByteBuffer buffer = image.getPlanes()[0].getBuffer();
            byte[] bytes = new byte[buffer.remaining()];
            buffer.get(bytes);
            frames.add(bytes);
        } catch (Exception e) { busy = false; toast(e.toString()); }
        if (frames.size() < BURST) return;
        List<byte[]> shots = new ArrayList<>(frames);
        frames.clear();
        toast("Processando, aguarde...");
        new Thread(() -> process(shots)).start();
    }

    private void process(List<byte[]> shots) {
        String message = "Salvas: original e melhorada em DCIM/PocoCam";
        try {
            String name = "PocoCam_" + System.currentTimeMillis();
            write(name + "_original.jpg", shots.get(0));
            Bitmap result = merge(shots);
            enhance(result);
            int o = new android.media.ExifInterface(new ByteArrayInputStream(shots.get(0)))
                    .getAttributeInt("Orientation", 1);
            Matrix m = new Matrix();
            m.postRotate(o == 6 ? 90 : o == 3 ? 180 : o == 8 ? 270 : 0);
            result = Bitmap.createBitmap(result, 0, 0, result.getWidth(), result.getHeight(), m, true);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            result.compress(Bitmap.CompressFormat.JPEG, 97, out);
            write(name + "_melhorada.jpg", out.toByteArray());
        } catch (Throwable e) { message = "Erro no processamento: " + e; }
        String text = message;
        handler.post(() -> { busy = false; toast(text); });
    }

    private void write(String name, byte[] bytes) throws IOException {
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        values.put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg");
        values.put(MediaStore.MediaColumns.RELATIVE_PATH, "DCIM/PocoCam");
        Uri uri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
        try (OutputStream out = getContentResolver().openOutputStream(uri)) { out.write(bytes); }
    }

    private static Bitmap decode(byte[] data) {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inMutable = true;
        return BitmapFactory.decodeByteArray(data, 0, data.length, options);
    }

    private static int diff(int a, int b) {
        return Math.abs((a >> 16 & 255) - (b >> 16 & 255)) + Math.abs((a >> 8 & 255) - (b >> 8 & 255))
                + Math.abs((a & 255) - (b & 255));
    }

    // Deslocamento entre duas fotos: busca grossa e depois refino.
    private static int[] align(Bitmap ref, Bitmap other) {
        int[] best = {0, 0};
        for (int step : new int[]{8, 2, 1}) {
            int cx = best[0], cy = best[1], range = step == 8 ? 8 : step == 2 ? 4 : 2;
            long lowest = Long.MAX_VALUE;
            for (int j = -range; j <= range; j++)
                for (int i = -range; i <= range; i++) {
                    int dx = cx + i * step, dy = cy + j * step;
                    long sum = 0;
                    for (int y = ref.getHeight() / 5; y < ref.getHeight() * 4 / 5; y += 37)
                        for (int x = ref.getWidth() / 5; x < ref.getWidth() * 4 / 5; x += 37)
                            sum += diff(ref.getPixel(x, y), other.getPixel(x + dx, y + dy));
                    if (sum < lowest) { lowest = sum; best = new int[]{dx, dy}; }
                }
        }
        return best;
    }

    private static final int TILE = 256;

    // Refina o deslocamento de cada bloco em torno do deslocamento geral.
    private static int[] alignTile(Bitmap ref, Bitmap other, int left, int top, int w, int h, int[] base) {
        int[] found = base;
        long lowest = Long.MAX_VALUE;
        for (int dy = base[1] - 3; dy <= base[1] + 3; dy++)
            for (int dx = base[0] - 3; dx <= base[0] + 3; dx++) {
                long total = 0;
                int samples = 0;
                for (int y = top; y < top + h; y += 9)
                    for (int x = left; x < left + w; x += 9) {
                        int ox = x + dx, oy = y + dy;
                        if (ox < 0 || oy < 0 || ox >= other.getWidth() || oy >= other.getHeight()) continue;
                        total += diff(ref.getPixel(x, y), other.getPixel(ox, oy));
                        samples++;
                    }
                if (samples > 0 && total * 1000 / samples < lowest) {
                    lowest = total * 1000 / samples;
                    found = new int[]{dx, dy};
                }
            }
        return found;
    }

    // Média das fotos; pixels muito diferentes (movimento) são ignorados.
    private static Bitmap merge(List<byte[]> shots) {
        Bitmap ref = decode(shots.get(0));
        int w = ref.getWidth(), h = ref.getHeight();
        short[] sum = new short[w * h * 3];
        byte[] count = new byte[w * h];
        int[] a = new int[w], b = new int[w];
        for (int f = 0; f < shots.size(); f++) {
            Bitmap frame = f == 0 ? ref : decode(shots.get(f));
            int[] d = f == 0 ? new int[]{0, 0} : align(ref, frame);
            for (int top = 0; top < h; top += TILE) {
                for (int start = 0; start < w; start += TILE) {
                    int tw = Math.min(TILE, w - start), th = Math.min(TILE, h - top);
                    int[] t = f == 0 ? d : alignTile(ref, frame, start, top, tw, th, d);
                    int x0 = Math.max(start, -t[0]), x1 = Math.min(start + tw, w - t[0]);
                    if (x1 <= x0) continue;
                    for (int y = top; y < top + th; y++) {
                        if (y + t[1] < 0 || y + t[1] >= h) continue;
                        ref.getPixels(a, 0, w, x0, y, x1 - x0, 1);
                        frame.getPixels(b, 0, w, x0 + t[0], y + t[1], x1 - x0, 1);
                        for (int x = x0; x < x1; x++) {
                            int p = b[x - x0];
                            if (diff(a[x - x0], p) > 45) continue;
                            int i = y * w + x;
                            sum[i * 3] += p >> 16 & 255;
                            sum[i * 3 + 1] += p >> 8 & 255;
                            sum[i * 3 + 2] += p & 255;
                            count[i]++;
                        }
                    }
                }
            }
            if (f > 0) frame.recycle();
        }
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int i = y * w + x, n = count[i];
                a[x] = Color.rgb(sum[i * 3] / n, sum[i * 3 + 1] / n, sum[i * 3 + 2] / n);
            }
            ref.setPixels(a, 0, w, 0, y, w, 1);
        }
        return ref;
    }

    // Ajuste automático e suave: balanço de branco e sombras. Não cria nem remove nada.
    private static void enhance(Bitmap image) {
        int w = image.getWidth(), h = image.getHeight();
        double[] total = new double[3];
        for (int y = 0; y < h; y += 16)
            for (int x = 0; x < w; x += 16) {
                int p = image.getPixel(x, y);
                total[0] += Color.red(p); total[1] += Color.green(p); total[2] += Color.blue(p);
            }
        double gray = (total[0] + total[1] + total[2]) / 3;
        int[] histogram = new int[256];
        int samples = 0;
        for (int y = 0; y < h; y += 16)
            for (int x = 0; x < w; x += 16) {
                int p = image.getPixel(x, y);
                histogram[(Color.red(p) + Color.green(p) + Color.blue(p)) / 3]++;
                samples++;
            }
        int black = 0;
        for (int seen = histogram[0]; black < 12 && seen < samples / 200; seen += histogram[++black]) { }
        int[][] table = new int[3][256];
        for (int c = 0; c < 3; c++) {
            double gain = 1 + 0.3 * (gray / Math.max(1, total[c]) - 1);
            gain = Math.max(0.92, Math.min(1.08, gain));
            for (int v = 0; v < 256; v++) {
                double t = Math.max(0, Math.min(1, (v - black) * gain / (255 - black)));
                t = 1.45 * t / (1 + 0.45 * t);
                table[c][v] = (int) Math.round(255 * t);
            }
        }
        int[] row = new int[w];
        for (int y = 0; y < h; y++) {
            image.getPixels(row, 0, w, 0, y, w, 1);
            for (int x = 0; x < w; x++) {
                int p = row[x];
                row[x] = Color.rgb(table[0][p >> 16 & 255], table[1][p >> 8 & 255], table[2][p & 255]);
            }
            image.setPixels(row, 0, w, 0, y, w, 1);
        }
    }

    private void closeCamera() {
        if (camera != null) camera.close();
        if (reader != null) reader.close();
        if (previewSurface != null) previewSurface.release();
        camera = null; session = null; reader = null; previewSurface = null; opening = false;
        if (frames.size() > 0 || busy && frames.isEmpty()) busy = false;
        frames.clear();
    }

    private static Size largest(Size[] sizes) {
        Size best = sizes[0];
        for (Size s : sizes)
            if ((long) s.getWidth() * s.getHeight() > (long) best.getWidth() * best.getHeight()) best = s;
        return best;
    }

    private void showReport() {
        StringBuilder t = new StringBuilder(Build.MODEL + ", Android " + Build.VERSION.RELEASE + "\n");
        try {
            for (String id : manager.getCameraIdList()) {
                CameraCharacteristics c = manager.getCameraCharacteristics(id);
                StreamConfigurationMap map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
                t.append("\nCâmera ").append(id)
                 .append("\nLado (0=frente, 1=trás): ").append(c.get(CameraCharacteristics.LENS_FACING))
                 .append("\nFocal: ").append(Arrays.toString(c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)))
                 .append("\nNível: ").append(c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL))
                 .append("\nCapacidades: ").append(Arrays.toString(c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)))
                 .append("\nMaior JPEG: ").append(largest(map.getOutputSizes(ImageFormat.JPEG)))
                 .append("\nAlta resolução: ").append(Arrays.toString(map.getHighResolutionOutputSizes(ImageFormat.JPEG)))
                 .append("\nRAW: ").append(Arrays.toString(map.getOutputSizes(ImageFormat.RAW_SENSOR)))
                 .append("\nISO: ").append(c.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE))
                 .append("\nExposição (ns): ").append(c.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE))
                 .append("\nEstabilização óptica: ").append(Arrays.toString(c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)))
                 .append("\nLentes físicas: ").append(c.getPhysicalCameraIds()).append("\n");
            }
        } catch (Exception e) { t.append(e); }
        String report = t.toString();
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert).setMessage(report)
                .setPositiveButton("Copiar", (d, w) -> getSystemService(ClipboardManager.class)
                        .setPrimaryClip(ClipData.newPlainText("camera", report)))
                .setNegativeButton("Fechar", null).show();
    }

    private void toast(String m) { Toast.makeText(this, m, Toast.LENGTH_LONG).show(); }
}
