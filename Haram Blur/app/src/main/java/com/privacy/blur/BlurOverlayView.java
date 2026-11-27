package com.privacy.blur;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.view.View;

public class BlurOverlayView extends View {
    private Bitmap bmp;
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);

    public BlurOverlayView(Context c) {
        super(c);
    }

    public void setBitmap(Bitmap b) {
        Bitmap old = bmp;
        bmp = b;
        invalidate();
        if (old != null && old != b) old.recycle();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (bmp != null && !bmp.isRecycled()) {
            canvas.drawBitmap(bmp, null, new Rect(0, 0, getWidth(), getHeight()), paint);
        }
    }
}
