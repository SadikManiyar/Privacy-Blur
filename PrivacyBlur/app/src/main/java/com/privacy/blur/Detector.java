package com.privacy.blur;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;

import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.segmentation.Segmentation;
import com.google.mlkit.vision.segmentation.SegmentationMask;
import com.google.mlkit.vision.segmentation.Segmenter;
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class Detector {
    private static final int S = 320;
    private final OrtEnvironment env;
    private final OrtSession session;
    private final String inName;
    private final Segmenter seg;

    public Detector(Context ctx) throws Exception {
        InputStream is = ctx.getAssets().open("320n.onnx");
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        int n;
        while ((n = is.read(buf)) > 0) bo.write(buf, 0, n);
        is.close();
        env = OrtEnvironment.getEnvironment();
        session = env.createSession(bo.toByteArray(), new OrtSession.SessionOptions());
        inName = session.getInputNames().iterator().next();
        seg = Segmentation.getClient(new SelfieSegmenterOptions.Builder()
                .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE).build());
    }

    // हर डिटेक्शन: {क्लास, स्कोर, x1, y1, x2, y2}
    private List<float[]> detect(Bitmap f, float thr) throws Exception {
        int w = f.getWidth(), h = f.getHeight();
        float sc = S / (float) Math.max(w, h);
        int nw = Math.round(w * sc), nh = Math.round(h * sc);
        Bitmap lb = Bitmap.createBitmap(S, S, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(lb);
        c.drawColor(0xFF000000);
        c.drawBitmap(f, null, new Rect(0, 0, nw, nh), new Paint(Paint.FILTER_BITMAP_FLAG));
        int[] pix = new int[S * S];
        lb.getPixels(pix, 0, S, 0, 0, S, S);
        lb.recycle();
        float[] d = new float[3 * S * S];
        for (int i = 0; i < S * S; i++) {
            int v = pix[i];
            d[i] = ((v >> 16) & 255) / 255f;
            d[S * S + i] = ((v >> 8) & 255) / 255f;
            d[2 * S * S + i] = (v & 255) / 255f;
        }
        List<float[]> cand = new ArrayList<>();
        OnnxTensor t = OnnxTensor.createTensor(env, FloatBuffer.wrap(d), new long[]{1, 3, S, S});
        try (OrtSession.Result r = session.run(Collections.singletonMap(inName, t))) {
            float[][] o = ((float[][][]) r.get(0).getValue())[0]; // [22][2100]
            int cnt = o[0].length;
            for (int i = 0; i < cnt; i++) {
                int bc = -1;
                float bs = thr;
                for (int k = 4; k < o.length; k++) {
                    if (o[k][i] > bs) {
                        bs = o[k][i];
                        bc = k - 4;
                    }
                }
                if (bc < 0) continue;
                float cx = o[0][i], cy = o[1][i], bw = o[2][i], bh = o[3][i];
                cand.add(new float[]{bc, bs, (cx - bw / 2) / sc, (cy - bh / 2) / sc,
                        (cx + bw / 2) / sc, (cy + bh / 2) / sc});
            }
        } finally {
            t.close();
        }
        Collections.sort(cand, (a, b) -> Float.compare(b[1], a[1]));
        List<float[]> out = new ArrayList<>();
        for (float[] a : cand) {
            boolean keep = true;
            for (float[] b : out) {
                if (b[0] == a[0] && iou(a, b) > 0.45f) {
                    keep = false;
                    break;
                }
            }
            if (keep) out.add(a);
        }
        return out;
    }

    private static float iou(float[] a, float[] b) {
        float x1 = Math.max(a[2], b[2]), y1 = Math.max(a[3], b[3]);
        float x2 = Math.min(a[4], b[4]), y2 = Math.min(a[5], b[5]);
        float i = Math.max(0, x2 - x1) * Math.max(0, y2 - y1);
        float u = (a[4] - a[2]) * (a[5] - a[3]) + (b[4] - b[2]) * (b[5] - b[3]) - i;
        return u <= 0 ? 0 : i / u;
    }

    private static float[] expand(float[] d, float f) {
        float cx = (d[2] + d[4]) / 2, cy = (d[3] + d[5]) / 2;
        float hw = (d[4] - d[2]) * f / 2, hh = (d[5] - d[3]) * f / 2;
        return new float[]{cx - hw, cy - hh, cx + hw, cy + hh};
    }

    private static void fillRect(byte[] m, int w, int h, float[] r) {
        int x1 = Math.max(0, (int) r[0]), y1 = Math.max(0, (int) r[1]);
        int x2 = Math.min(w - 1, (int) r[2]), y2 = Math.min(h - 1, (int) r[3]);
        for (int y = y1; y <= y2; y++) for (int x = x1; x <= x2; x++) m[y * w + x] = 1;
    }

    private static void fillEllipse(byte[] m, int w, int h, float[] r) {
        float cx = (r[0] + r[2]) / 2, cy = (r[1] + r[3]) / 2;
        float rx = Math.max(1, (r[2] - r[0]) / 2), ry = Math.max(1, (r[3] - r[1]) / 2);
        int x1 = Math.max(0, (int) r[0]), y1 = Math.max(0, (int) r[1]);
        int x2 = Math.min(w - 1, (int) r[2]), y2 = Math.min(h - 1, (int) r[3]);
        for (int y = y1; y <= y2; y++) {
            for (int x = x1; x <= x2; x++) {
                float dx = (x - cx) / rx, dy = (y - cy) / ry;
                if (dx * dx + dy * dy <= 1f) m[y * w + x] = 1;
            }
        }
    }

    private static int push(float[] cf, int mw, int mh, boolean[] vis, int[] st, int sp,
                            int w, int h, int x, int y) {
        int j = y * w + x;
        if (!vis[j] && cf[(y * mh / h) * mw + x * mw / w] > 0.5f) {
            vis[j] = true;
            st[sp++] = j;
        }
        return sp;
    }

    // इंसान की आकृति (मास्क) में सीड से जुड़ा पूरा हिस्सा भरता है
    private static int flood(float[] cf, int mw, int mh, byte[] hide, boolean[] vis, int[] st,
                             int w, int h, int sx, int sy) {
        int sp = 0, cnt = 0;
        st[sp++] = sy * w + sx;
        vis[sy * w + sx] = true;
        while (sp > 0) {
            int i = st[--sp];
            hide[i] = 1;
            cnt++;
            int x = i % w, y = i / w;
            if (x > 0) sp = push(cf, mw, mh, vis, st, sp, w, h, x - 1, y);
            if (x < w - 1) sp = push(cf, mw, mh, vis, st, sp, w, h, x + 1, y);
            if (y > 0) sp = push(cf, mw, mh, vis, st, sp, w, h, x, y - 1);
            if (y < h - 1) sp = push(cf, mw, mh, vis, st, sp, w, h, x, y + 1);
        }
        return cnt;
    }

    private static void dilate(byte[] m, int w, int h, int r) {
        byte[] t = new byte[m.length];
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++)
                if (m[y * w + x] != 0)
                    for (int dx = -r; dx <= r; dx++) {
                        int xx = x + dx;
                        if (xx >= 0 && xx < w) t[y * w + xx] = 1;
                    }
        Arrays.fill(m, (byte) 0);
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++)
                if (t[y * w + x] != 0)
                    for (int dy = -r; dy <= r; dy++) {
                        int yy = y + dy;
                        if (yy >= 0 && yy < h) m[yy * w + x] = 1;
                    }
    }

    /** ढकने वाली परत बनाकर देता है। कुछ ढकना न हो तो null। */
    public Bitmap process(Bitmap f, int sens, boolean man, boolean woman, boolean parts,
                          int style, int blk) throws Exception {
        int w = f.getWidth(), h = f.getHeight();
        float thr = 0.75f - sens * 0.0055f;
        List<float[]> dets = detect(f, thr);
        byte[] hide = new byte[w * h];
        boolean any = false;
        List<float[]> seeds = new ArrayList<>();

        for (float[] d : dets) {
            int c = (int) d[0];
            boolean female = c == 0 || c == 1 || c == 3 || c == 4 || c == 16;
            boolean male = c == 12;
            boolean part = c == 2 || c == 3 || c == 4 || c == 6 || c == 14;
            if (female && woman) seeds.add(d);
            if (male && man) {
                fillEllipse(hide, w, h, expand(d, 1.3f));
                any = true;
            }
            if (part && parts) {
                fillRect(hide, w, h, expand(d, 1.25f));
                any = true;
            }
        }

        if (!seeds.isEmpty()) {
            any = true;
            SegmentationMask m = Tasks.await(seg.process(InputImage.fromBitmap(f, 0)));
            int mw = m.getWidth(), mh = m.getHeight();
            ByteBuffer bb = m.getBuffer();
            float[] cf = new float[mw * mh];
            for (int i = 0; i < cf.length; i++) cf[i] = bb.getFloat();
            boolean[] vis = new boolean[w * h];
            int[] st = new int[w * h];
            for (float[] d : seeds) {
                int x1 = (int) d[2], y1 = (int) d[3], x2 = (int) d[4], y2 = (int) d[5];
                int cx = (x1 + x2) / 2, cy = (y1 + y2) / 2;
                int bh = Math.max(1, y2 - y1);
                int[][] pts = {{cx, cy}, {cx, y2 + bh / 2}, {cx, y2 + bh * 2}};
                int cnt = 0;
                for (int[] p : pts) {
                    int px = Math.max(0, Math.min(w - 1, p[0]));
                    int py = Math.max(0, Math.min(h - 1, p[1]));
                    if (vis[py * w + px]) {
                        cnt = Integer.MAX_VALUE;
                        break;
                    }
                    if (cf[(py * mh / h) * mw + px * mw / w] > 0.5f) {
                        cnt = flood(cf, mw, mh, hide, vis, st, w, h, px, py);
                        break;
                    }
                }
                float area = Math.max(1, (x2 - x1)) * (float) bh;
                if (cnt < area * 4) {
                    // मास्क नहीं मिला तो अंदाज़े का डब्बा
                    if ((int) d[0] == 1) {
                        float bw = x2 - x1;
                        fillRect(hide, w, h, new float[]{x1 - bw * 1.2f, y1 - bh * 0.3f,
                                x2 + bw * 1.2f, y2 + bh * 6f});
                    } else {
                        fillRect(hide, w, h, expand(d, 2.5f));
                    }
                }
            }
        }

        if (!any) return null;
        dilate(hide, w, h, 3);

        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(out);
        if (style == 0) {
            Bitmap sm = Bitmap.createScaledBitmap(f, Math.max(2, w / blk), Math.max(2, h / blk), true);
            cv.drawBitmap(sm, null, new Rect(0, 0, w, h), new Paint(Paint.FILTER_BITMAP_FLAG));
            sm.recycle();
        } else {
            cv.drawColor(style == 1 ? 0xFF787878 : 0xFF000000);
        }
        int[] px = new int[w * h];
        for (int i = 0; i < px.length; i++) px[i] = hide[i] != 0 ? 0xFF000000 : 0;
        Bitmap mk = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
        Paint pp = new Paint();
        pp.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
        cv.drawBitmap(mk, 0, 0, pp);
        mk.recycle();
        return out;
    }
}
