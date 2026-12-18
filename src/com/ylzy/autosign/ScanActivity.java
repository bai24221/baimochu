package com.ylzy.autosign;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.hardware.Camera;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.Result;
import com.google.zxing.common.HybridBinarizer;

/**
 * 扫码页：相机实时预览 + ZXing 逐帧解码。
 * 识别到内容后把字符串塞进 Intent 返回。
 */
public class ScanActivity extends Activity implements SurfaceHolder.Callback, Camera.PreviewCallback {

    public static final String EXTRA_RESULT = "scan_result";

    private Camera camera;
    private SurfaceView preview;
    private FrameLayout root;
    private TextView tip;
    private boolean decoding = false;
    private long lastDecodeAt = 0;
    private boolean done = false;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final MultiFormatReader reader = new MultiFormatReader();

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);

        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        preview = new SurfaceView(this);
        preview.getHolder().addCallback(this);
        root.addView(preview, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 取景框提示
        TextView frame = new TextView(this);
        frame.setText("将二维码放入框内");
        frame.setTextColor(0xCCFFFFFF);
        frame.setTextSize(13);
        frame.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        flp.gravity = Gravity.CENTER;
        root.addView(frame, flp);

        tip = new TextView(this);
        tip.setText("点按屏幕返回");
        tip.setTextColor(0x99FFFFFF);
        tip.setTextSize(12);
        tip.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.gravity = Gravity.BOTTOM;
        tlp.bottomMargin = 80;
        root.addView(tip, tlp);

        // 相册识别按钮
        TextView album = new TextView(this);
        album.setText("从相册选");
        album.setTextSize(14);
        album.setTextColor(0xFFFFFFFF);
        album.setGravity(Gravity.CENTER);
        album.setBackgroundColor(0x66000000);
        album.setPadding(40, 24, 40, 24);
        FrameLayout.LayoutParams alp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        alp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        alp.bottomMargin = 150;
        album.setLayoutParams(alp);
        album.setOnClickListener(v -> pickFromAlbum());
        root.addView(album);

        root.setOnClickListener(v -> finish());
        setContentView(root);
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        try {
            camera = Camera.open();
            // 竖屏相机必须转 90 度，否则画面是横的
            camera.setDisplayOrientation(90);

            Camera.Parameters p = camera.getParameters();
            // 选一个 4:3 左右的预览尺寸（避免拉伸）
            Camera.Size best = null;
            double target = 4.0 / 3.0;
            for (Camera.Size sz : p.getSupportedPreviewSizes()) {
                if (best == null) { best = sz; continue; }
                double d1 = Math.abs(sz.width * 1.0 / sz.height - target);
                double d2 = Math.abs(best.width * 1.0 / best.height - target);
                if (d1 < d2) best = sz;
            }
            if (best != null) p.setPreviewSize(best.width, best.height);

            try { p.setFocusMode(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE); } catch (Exception ignored) {}
            camera.setParameters(p);
            camera.setPreviewDisplay(holder);
            camera.setPreviewCallback(this);
            camera.startPreview();
        } catch (Exception e) {
            tip.setText("相机打开失败：" + e.getMessage());
        }
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int w, int h) {
        if (camera != null) {
            try { camera.stopPreview(); camera.startPreview(); } catch (Exception ignored) {}
        }
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        releaseCamera();
    }

    private void releaseCamera() {
        if (camera != null) {
            try {
                camera.setPreviewCallback(null);
                camera.stopPreview();
                camera.release();
            } catch (Exception ignored) {}
            camera = null;
        }
    }

    @Override
    public void onPreviewFrame(byte[] data, Camera cam) {
        if (done || data == null || cam == null) return;

        // 节流：每 400ms 才解一次，避免堵住预览线程
        long now = System.currentTimeMillis();
        if (decoding || now - lastDecodeAt < 400) return;
        lastDecodeAt = now;
        decoding = true;

        Camera.Size sz = cam.getParameters().getPreviewSize();
        final int w = sz.width, h = sz.height;
        final byte[] copy = data.clone();

        new Thread(() -> {
            String text = null;
            try {
                // 只解中间 80% 区域，速度更快
                int mx = w / 10, my = h / 10;
                PlanarYUVLuminanceSource src = new PlanarYUVLuminanceSource(
                        copy, w, h, mx, my, w - mx * 2, h - my * 2, false);
                BinaryBitmap bmp = new BinaryBitmap(new HybridBinarizer(src));
                Result r = reader.decodeWithState(bmp);
                if (r != null) text = r.getText();
            } catch (Throwable ignored) {
            } finally {
                try { reader.reset(); } catch (Exception ignored) {}
            }

            final String out = text;
            ui.post(() -> {
                decoding = false;          // 无论成败都复位，否则预览会冻住
                if (out != null && !out.isEmpty() && !done) {
                    done = true;
                    Intent i = new Intent();
                    i.putExtra(EXTRA_RESULT, out);
                    setResult(RESULT_OK, i);
                    finish();
                }
            });
        }).start();
    }

    private static final int REQ_ALBUM = 4001;

    /** 从相册选图识别 */
    private void pickFromAlbum() {
        // 选图前先把相机停掉，否则两个解码线程抢 CPU 会卡死
        decoding = true;
        releaseCamera();
        tip.setText("选择图片中…");
        try {
            Intent i = new Intent(Intent.ACTION_GET_CONTENT);
            i.setType("image/*");
            i.addCategory(Intent.CATEGORY_OPENABLE);
            startActivityForResult(Intent.createChooser(i, "选择二维码图片"), REQ_ALBUM);
        } catch (Exception e) {
            tip.setText("打不开相册：" + e.getMessage());
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_ALBUM || res != RESULT_OK || data == null || data.getData() == null) return;

        final android.net.Uri uri = data.getData();
        tip.setText("正在识别图片…");
        new Thread(() -> {
            String text = null;
            try {
                java.io.InputStream in = getContentResolver().openInputStream(uri);
                android.graphics.Bitmap bm = android.graphics.BitmapFactory.decodeStream(in);
                if (in != null) in.close();
                if (bm != null) {
                    // ① 先试原图
                    text = decodeBitmap(bm);
                    // ② 原图失败，缩放后再试
                    if (text == null) {
                        int w = bm.getWidth(), h = bm.getHeight();
                        int maxSide = 1400;
                        if (Math.max(w, h) > maxSide) {
                            float k = maxSide * 1.0f / Math.max(w, h);
                            android.graphics.Bitmap small =
                                    android.graphics.Bitmap.createScaledBitmap(bm,
                                            Math.max(1, (int) (w * k)),
                                            Math.max(1, (int) (h * k)), true);
                            text = decodeBitmap(small);
                            small.recycle();
                        }
                    }
                    // ③ 还失败，放大 2 倍再试一次（小二维码常见）
                    if (text == null) {
                        int w = bm.getWidth(), h = bm.getHeight();
                        if (Math.max(w, h) < 1200) {
                            android.graphics.Bitmap big =
                                    android.graphics.Bitmap.createScaledBitmap(bm, w * 2, h * 2, true);
                            text = decodeBitmap(big);
                            big.recycle();
                        }
                    }
                    bm.recycle();
                }
            } catch (Throwable ignored) {}

            final String out = text;
            ui.post(() -> {
                if (out != null && !out.isEmpty()) {
                    releaseCamera();
                    Intent i = new Intent();
                    i.putExtra(EXTRA_RESULT, out);
                    setResult(RESULT_OK, i);
                    finish();
                } else {
                    tip.setText("这张图里没识别到二维码，换一张试试");
                    decoding = false;
                    // 恢复相机预览，可以继续扫
                    try {
                        if (camera == null && preview != null) {
                            camera = Camera.open();
                            camera.setDisplayOrientation(90);
                            Camera.Parameters p = camera.getParameters();
                            Camera.Size best = null;
                            double target = 4.0 / 3.0;
                            for (Camera.Size sz : p.getSupportedPreviewSizes()) {
                                if (best == null) { best = sz; continue; }
                                double d1 = Math.abs(sz.width * 1.0 / sz.height - target);
                                double d2 = Math.abs(best.width * 1.0 / best.height - target);
                                if (d1 < d2) best = sz;
                            }
                            if (best != null) p.setPreviewSize(best.width, best.height);
                            try { p.setFocusMode(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE); } catch (Exception ignored) {}
                            camera.setParameters(p);
                            camera.setPreviewDisplay(preview.getHolder());
                            camera.setPreviewCallback(ScanActivity.this);
                            camera.startPreview();
                        }
                    } catch (Exception ignored) {}
                }
            });
        }).start();
    }

    /** 解码一张位图（QR 专用 reader + TRY_HARDER） */
    private String decodeBitmap(android.graphics.Bitmap bm) {
        if (bm == null) return null;
        try {
            int w = bm.getWidth(), h = bm.getHeight();
            int[] pixels = new int[w * h];
            bm.getPixels(pixels, 0, w, 0, 0, w, h);

            com.google.zxing.RGBLuminanceSource src =
                    new com.google.zxing.RGBLuminanceSource(w, h, pixels);
            com.google.zxing.BinaryBitmap bmp =
                    new com.google.zxing.BinaryBitmap(new com.google.zxing.common.HybridBinarizer(src));

            java.util.Map<com.google.zxing.DecodeHintType, Object> hints =
                    new java.util.EnumMap<>(com.google.zxing.DecodeHintType.class);
            hints.put(com.google.zxing.DecodeHintType.TRY_HARDER, Boolean.TRUE);
            hints.put(com.google.zxing.DecodeHintType.CHARACTER_SET, "UTF-8");

            // 先用 QR 专用 reader（对二维码更宽松）
            try {
                com.google.zxing.qrcode.QRCodeReader qr = new com.google.zxing.qrcode.QRCodeReader();
                com.google.zxing.Result r = qr.decode(bmp, hints);
                if (r != null && r.getText() != null) return r.getText();
            } catch (Throwable ignored) {}

            // 再用通用 reader
            try {
                MultiFormatReader gen = new MultiFormatReader();
                gen.setHints(hints);
                com.google.zxing.Result r = gen.decodeWithState(bmp);
                if (r != null && r.getText() != null) return r.getText();
            } catch (Throwable ignored) {}

        } catch (Throwable ignored) {}
        return null;
    }

    @Override
    protected void onPause() {
        super.onPause();
        releaseCamera();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        releaseCamera();
    }
}
