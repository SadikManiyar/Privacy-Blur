package com.privacy.blur;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Toast;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class BlurService extends Service {

    static BlurService instance;

    private MediaProjection proj;
    private VirtualDisplay vd;
    private ImageReader reader;
    private BlurOverlayView ov;
    private View btn;
    private WindowManager wm;
    private WindowManager.LayoutParams blp;
    private Detector det;
    private SharedPreferences sp;
    private final ExecutorService ex = Executors.newSingleThreadExecutor();
    private final Handler h = new Handler(Looper.getMainLooper());
    private volatile boolean on = true;
    private boolean busy = false, running = true;
    private int W, H, sw, sh;

    static void setOn(boolean v) {
        if (instance != null) {
            instance.on = v;
            instance.h.post(instance::styleButton);
        }
    }

    static void refresh() {
        if (instance != null) instance.h.post(instance::styleButton);
    }

    @Override
    public int onStartCommand(Intent in, int flags, int startId) {
        if (instance != null || in == null) return START_NOT_STICKY;
        instance = this;
        sp = getSharedPreferences("p", MODE_PRIVATE);

        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("b", "Privacy Blur",
                NotificationManager.IMPORTANCE_LOW));
        Notification n = new Notification.Builder(this, "b")
                .setContentTitle("Privacy Blur चालू है")
                .setSmallIcon(android.R.drawable.ic_menu_view).build();
        startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);

        Intent data = in.getParcelableExtra("data");
        MediaProjectionManager mpm =
                (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        proj = mpm.getMediaProjection(in.getIntExtra("code", 0), data);
        proj.registerCallback(new MediaProjection.Callback() {
            @Override
            public void onStop() {
                stopSelf();
            }
        }, h);

        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        DisplayMetrics dm = new DisplayMetrics();
        wm.getDefaultDisplay().getRealMetrics(dm);
        W = dm.widthPixels;
        H = dm.heightPixels;
        float sc = 640f / Math.max(W, H);
        sw = Math.round(W * sc);
        sh = Math.round(H * sc);

        ov = new BlurOverlayView(this);
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lp.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        wm.addView(ov, lp);

        addButton();

        reader = ImageReader.newInstance(W, H, PixelFormat.RGBA_8888, 2);
        vd = proj.createVirtualDisplay("blur", W, H, dm.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.getSurface(), null, h);

        ex.execute(() -> {
            try {
                det = new Detector(this);
            } catch (Throwable e) {
                h.post(() -> Toast.makeText(this, "मॉडल लोड नहीं हुआ: " + e, Toast.LENGTH_LONG).show());
            }
        });
        h.postDelayed(this::tick, 1500);
        return START_NOT_STICKY;
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private void addButton() {
        btn = new View(this);
        int size = dp(sp.getInt("bsize", 36));
        blp = new WindowManager.LayoutParams(size, size,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        blp.gravity = Gravity.TOP | Gravity.START;
        blp.x = sp.getInt("bx", 20);
        blp.y = sp.getInt("by", 300);
        btn.setOnTouchListener(new View.OnTouchListener() {
            float dx, dy;
            int sx, sy;
            long t0;
            boolean moved;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        dx = e.getRawX();
                        dy = e.getRawY();
                        sx = blp.x;
                        sy = blp.y;
                        t0 = System.currentTimeMillis();
                        moved = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float mx = e.getRawX() - dx, my = e.getRawY() - dy;
                        if (Math.abs(mx) > 12 || Math.abs(my) > 12) moved = true;
                        if (moved) {
                            blp.x = sx + (int) mx;
                            blp.y = sy + (int) my;
                            wm.updateViewLayout(btn, blp);
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (moved) {
                            sp.edit().putInt("bx", blp.x).putInt("by", blp.y).apply();
                        } else if (System.currentTimeMillis() - t0 > 600) {
                            openApp(null);
                        } else {
                            toggle();
                        }
                        return true;
                }
                return false;
            }
        });
        wm.addView(btn, blp);
        styleButton();
    }

    private void styleButton() {
        if (btn == null) return;
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(on ? 0xFF2E9E4F : 0xFFC0392B);
        g.setStroke(2, 0xFFFFFFFF);
        btn.setBackground(g);
        btn.setAlpha(sp.getInt("balpha", 60) / 100f);
        int size = dp(sp.getInt("bsize", 36));
        blp.width = size;
        blp.height = size;
        try {
            wm.updateViewLayout(btn, blp);
        } catch (Exception ignored) {
        }
    }

    private void toggle() {
        if (on && !sp.getString("pin", "").isEmpty()) {
            openApp("pinoff");
        } else {
            on = !on;
            styleButton();
        }
    }

    private void openApp(String extra) {
        Intent i = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        if (extra != null) i.putExtra(extra, true);
        startActivity(i);
    }

    private void next() {
        if (running) h.postDelayed(this::tick, sp.getInt("gap", 700));
    }

    private void tick() {
        if (!running) return;
        boolean paused = System.currentTimeMillis() < sp.getLong("pauseUntil", 0);
        if (!on || paused) {
            ov.setBitmap(null);
            next();
            return;
        }
        if (busy || det == null) {
            next();
            return;
        }
        busy = true;
        ov.setAlpha(0f);              // एक पल के लिए परत हटाते हैं ताकि नीचे का इंसान दिखे
        h.postDelayed(this::grab, 60);
    }

    private void grab() {
        Image img = null;
        try {
            img = reader.acquireLatestImage();
        } catch (Exception ignored) {
        }
        ov.setAlpha(1f);
        if (img == null) {
            busy = false;
            next();
            return;
        }
        final Bitmap work;
        try {
            Image.Plane pl = img.getPlanes()[0];
            int ps = pl.getPixelStride(), rs = pl.getRowStride();
            Bitmap full = Bitmap.createBitmap(rs / ps, H, Bitmap.Config.ARGB_8888);
            full.copyPixelsFromBuffer(pl.getBuffer());
            Bitmap crop = Bitmap.createBitmap(full, 0, 0, W, H);
            work = Bitmap.createScaledBitmap(crop, sw, sh, true);
            if (crop != full) crop.recycle();
            full.recycle();
        } finally {
            img.close();
        }
        final int sens = sp.getInt("sens", 50);
        final boolean man = sp.getBoolean("man", true);
        final boolean woman = sp.getBoolean("woman", true);
        final boolean parts = sp.getBoolean("parts", true);
        final int style = sp.getInt("style", 0);
        final int blk = sp.getInt("blk", 16);
        ex.execute(() -> {
            Bitmap out = null;
            boolean ok = true;
            try {
                out = det.process(work, sens, man, woman, parts, style, blk);
            } catch (Throwable e) {
                ok = false;
            }
            work.recycle();
            final Bitmap o = out;
            final boolean good = ok;
            h.post(() -> {
                if (good && on) ov.setBitmap(o);
                else if (o != null) o.recycle();
                busy = false;
                next();
            });
        });
    }

    @Override
    public void onDestroy() {
        running = false;
        instance = null;
        h.removeCallbacksAndMessages(null);
        try {
            if (ov != null) wm.removeView(ov);
            if (btn != null) wm.removeView(btn);
        } catch (Exception ignored) {
        }
        if (vd != null) vd.release();
        if (reader != null) reader.close();
        if (proj != null) proj.stop();
        ex.shutdown();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
