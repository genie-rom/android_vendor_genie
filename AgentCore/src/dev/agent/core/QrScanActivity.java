/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.agent.core;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ImageFormat;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;
import android.util.Size;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.ReaderException;
import com.google.zxing.Result;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Full-screen QR scanner. Returns the decoded text as {@link #EXTRA_TEXT}.
 * Camera2 preview on a TextureView plus a YUV ImageReader; only the Y plane goes
 * to ZXing. A stopgap for entering the API key until there is a better setup flow.
 */
public class QrScanActivity extends Activity {
    static final String EXTRA_TEXT = "text";
    private static final String TAG = "GenieQr";
    private static final int REQ_CAMERA = 1;
    private static final int TARGET_W = 1280, TARGET_H = 720;

    private TextureView preview;
    private HandlerThread thread;
    private Handler handler;
    private CameraDevice camera;
    private CameraCaptureSession session;
    private ImageReader reader;
    private Size previewSize;
    private final AtomicBoolean done = new AtomicBoolean(false);
    private final QRCodeReader qr = new QRCodeReader();
    private final Map<DecodeHintType, Object> hints = new EnumMap<>(DecodeHintType.class);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        hints.put(DecodeHintType.POSSIBLE_FORMATS, Arrays.asList(BarcodeFormat.QR_CODE));
        hints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        preview = new TextureView(this);
        root.addView(preview);
        root.addView(new Viewfinder(this));

        TextView hint = new TextView(this);
        hint.setText("Point the camera at the QR code with your OpenAI API key");
        hint.setTextColor(Color.WHITE);
        hint.setTextSize(16);
        hint.setGravity(Gravity.CENTER);
        int pad = Math.round(24 * getResources().getDisplayMetrics().density);
        hint.setPadding(pad, pad, pad, pad * 3);
        root.addView(hint, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        thread = new HandlerThread("qr-camera");
        thread.start();
        handler = new Handler(thread.getLooper());
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {Manifest.permission.CAMERA}, REQ_CAMERA);
            return;
        }
        startWhenReady();
    }

    @Override
    protected void onPause() {
        closeCamera();
        if (thread != null) {
            thread.quitSafely();
            thread = null;
            handler = null;
        }
        super.onPause();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        if (requestCode != REQ_CAMERA) return;
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
            startWhenReady();
        } else {
            finish();
        }
    }

    private void startWhenReady() {
        if (preview.isAvailable()) {
            openCamera();
            return;
        }
        preview.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override public void onSurfaceTextureAvailable(SurfaceTexture s, int w, int h) { openCamera(); }
            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture s, int w, int h) { fitPreview(); }
            @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture s) { return true; }
            @Override public void onSurfaceTextureUpdated(SurfaceTexture s) {}
        });
    }

    private void openCamera() {
        if (handler == null || camera != null) return;
        CameraManager manager = getSystemService(CameraManager.class);
        try {
            String id = backCamera(manager);
            if (id == null) {
                fail("No camera found");
                return;
            }
            StreamConfigurationMap map = manager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            previewSize = closest(map.getOutputSizes(SurfaceTexture.class));
            Size yuv = closest(map.getOutputSizes(ImageFormat.YUV_420_888));
            reader = ImageReader.newInstance(yuv.getWidth(), yuv.getHeight(), ImageFormat.YUV_420_888, 2);
            reader.setOnImageAvailableListener(this::onFrame, handler);
            manager.openCamera(id, new CameraDevice.StateCallback() {
                @Override public void onOpened(CameraDevice device) {
                    camera = device;
                    startSession();
                }
                @Override public void onDisconnected(CameraDevice device) {
                    device.close();
                    camera = null;
                }
                @Override public void onError(CameraDevice device, int error) {
                    device.close();
                    camera = null;
                    fail("Camera error " + error);
                }
            }, handler);
        } catch (CameraAccessException | SecurityException e) {
            fail("Can't open the camera: " + e.getMessage());
        }
    }

    private void startSession() {
        try {
            SurfaceTexture texture = preview.getSurfaceTexture();
            texture.setDefaultBufferSize(previewSize.getWidth(), previewSize.getHeight());
            Surface screen = new Surface(texture);
            Surface frames = reader.getSurface();
            CaptureRequest.Builder request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            request.addTarget(screen);
            request.addTarget(frames);
            request.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
            runOnUiThread(this::fitPreview);
            camera.createCaptureSession(Arrays.asList(screen, frames), new CameraCaptureSession.StateCallback() {
                @Override public void onConfigured(CameraCaptureSession s) {
                    if (camera == null) return;
                    session = s;
                    try {
                        s.setRepeatingRequest(request.build(), null, handler);
                    } catch (CameraAccessException | IllegalStateException e) {
                        fail("Camera preview failed: " + e.getMessage());
                    }
                }
                @Override public void onConfigureFailed(CameraCaptureSession s) {
                    fail("Camera preview failed");
                }
            }, handler);
        } catch (CameraAccessException | IllegalStateException e) {
            fail("Camera preview failed: " + e.getMessage());
        }
    }

    /** Decodes the luminance plane of each frame; the first QR code found ends the activity. */
    private void onFrame(ImageReader r) {
        Image image = r.acquireLatestImage();
        if (image == null) return;
        try {
            if (done.get()) return;
            int w = image.getWidth(), h = image.getHeight();
            Image.Plane y = image.getPlanes()[0];
            ByteBuffer buf = y.getBuffer();
            int rowStride = y.getRowStride();
            byte[] lum = new byte[w * h];
            if (rowStride == w) {
                buf.get(lum, 0, w * h);
            } else {
                for (int row = 0; row < h; row++) {
                    buf.position(row * rowStride);
                    buf.get(lum, row * w, w);
                }
            }
            BinaryBitmap bitmap = new BinaryBitmap(new HybridBinarizer(
                    new PlanarYUVLuminanceSource(lum, w, h, 0, 0, w, h, false)));
            Result result = qr.decode(bitmap, hints);
            if (result != null && done.compareAndSet(false, true)) {
                String text = result.getText();
                runOnUiThread(() -> {
                    setResult(RESULT_OK, new Intent().putExtra(EXTRA_TEXT, text));
                    finish();
                });
            }
        } catch (ReaderException e) {
            // No QR code in this frame.
        } catch (RuntimeException e) {
            Log.w(TAG, "decode failed", e);
        } finally {
            qr.reset();
            image.close();
        }
    }

    /** Centre-crops the (portrait-rotated) camera image into the view instead of stretching it. */
    private void fitPreview() {
        if (previewSize == null || preview.getWidth() == 0) return;
        float vw = preview.getWidth(), vh = preview.getHeight();
        boolean portrait = vh > vw;
        float cw = portrait ? previewSize.getHeight() : previewSize.getWidth();
        float ch = portrait ? previewSize.getWidth() : previewSize.getHeight();
        float scale = Math.max(vw / cw, vh / ch);
        Matrix m = new Matrix();
        m.setScale(cw * scale / vw, ch * scale / vh, vw / 2, vh / 2);
        preview.setTransform(m);
    }

    private void closeCamera() {
        if (session != null) { session.close(); session = null; }
        if (camera != null) { camera.close(); camera = null; }
        if (reader != null) { reader.close(); reader = null; }
    }

    private void fail(String message) {
        Log.w(TAG, message);
        runOnUiThread(() -> {
            setResult(RESULT_CANCELED, new Intent().putExtra("error", message));
            finish();
        });
    }

    private static String backCamera(CameraManager manager) throws CameraAccessException {
        String fallback = null;
        for (String id : manager.getCameraIdList()) {
            Integer facing = manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING);
            if (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) return id;
            if (fallback == null) fallback = id;
        }
        return fallback;
    }

    /** The output size closest in area to 1280x720 (enough for a phone-held QR code, cheap to decode). */
    private static Size closest(Size[] sizes) {
        Size best = sizes[0];
        long target = (long) TARGET_W * TARGET_H;
        for (Size s : sizes) {
            long d = Math.abs((long) s.getWidth() * s.getHeight() - target);
            long bd = Math.abs((long) best.getWidth() * best.getHeight() - target);
            boolean wide = s.getWidth() * 9 == s.getHeight() * 16;
            boolean bestWide = best.getWidth() * 9 == best.getHeight() * 16;
            if ((wide && !bestWide) || (wide == bestWide && d < bd)) best = s;
        }
        return best;
    }

    /** Dims everything except a centred square and draws its outline. */
    private static final class Viewfinder extends View {
        private final Paint dim = new Paint();
        private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF box = new RectF();

        Viewfinder(Context context) {
            super(context);
            dim.setColor(0x99000000);
            edge.setColor(0xFFEFB743);
            edge.setStyle(Paint.Style.STROKE);
            edge.setStrokeWidth(4 * context.getResources().getDisplayMetrics().density);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight(), side = Math.min(w, h) * 0.7f;
            float r = side * 0.06f;
            box.set((w - side) / 2, (h - side) / 2, (w + side) / 2, (h + side) / 2);
            path.reset();
            path.setFillType(Path.FillType.EVEN_ODD);
            path.addRect(0, 0, w, h, Path.Direction.CW);
            path.addRoundRect(box, r, r, Path.Direction.CW);
            canvas.drawPath(path, dim);
            canvas.drawRoundRect(box, r, r, edge);
        }
    }
}
