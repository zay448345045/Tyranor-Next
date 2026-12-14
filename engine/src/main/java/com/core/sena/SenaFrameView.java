package com.core.sena;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.util.Log;
import android.view.View;
import java.nio.ByteBuffer;

/** RGBA presentation with fit or integer scaling and bilinear filtering. */
final class SenaFrameView extends View {
    private static final String TAG = "SenaFrameView";
    private static final int MAX_FRAME_PIXELS = 4096 * 4096;
    private final Paint paint = new Paint();
    private final Rect src = new Rect();
    private final Rect dst = new Rect();

    private Bitmap frame;
    private ByteBuffer buffer;
    private boolean integerScale;
    private long rejectedSize;
    private Runnable firstFrameDrawnListener;

    SenaFrameView(Context context) {
        super(context);
        paint.setAntiAlias(false);
        paint.setDither(false);
        paint.setFilterBitmap(true);
        setBackgroundColor(0xFF000000);
    }

    void setIntegerScale(boolean integerScale) {
        this.integerScale = integerScale;
        invalidate();
    }

    void setFirstFrameDrawnListener(Runnable listener) {
        firstFrameDrawnListener = listener;
    }

    boolean copyAndDraw(long handle) {
        int width = NativeSena.nativeFrameWidth(handle);
        int height = NativeSena.nativeFrameHeight(handle);
        boolean sizeChanged = frame == null || frame.getWidth() != width || frame.getHeight() != height;
        if (sizeChanged) {
            long size = ((long) width << 32) | (height & 0xffffffffL);
            if (size == rejectedSize) return false;
            long pixels = (long) width * height;
            if (width <= 0 || height <= 0 || pixels > MAX_FRAME_PIXELS) {
                Log.w(TAG, "Invalid frame size " + width + "x" + height);
                rejectedSize = size;
                return false;
            }
            Bitmap nextFrame = null;
            try {
                nextFrame = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
                ByteBuffer nextBuffer = ByteBuffer.allocateDirect(nextFrame.getByteCount());
                if (!NativeSena.nativeCopyFrame(handle, nextBuffer)) {
                    nextFrame.recycle();
                    return false;
                }
                nextFrame.copyPixelsFromBuffer(nextBuffer);
                // Feed touch coordinates in logical frame pixels. The engine's input
                // remapper must use the same bounds as this view's inverse transform.
                NativeSena.nativeResize(handle, width, height);
                frame = nextFrame;
                buffer = nextBuffer;
                rejectedSize = 0L;
            } catch (IllegalArgumentException | OutOfMemoryError failure) {
                if (nextFrame != null) nextFrame.recycle();
                Log.w(TAG, "Unable to allocate frame " + width + "x" + height, failure);
                rejectedSize = size;
                return false;
            }
            invalidate();
            return true;
        }
        if (!NativeSena.nativeCopyFrame(handle, buffer)) return false;
        buffer.rewind();
        frame.copyPixelsFromBuffer(buffer);
        invalidate();
        return true;
    }

    /** Maps view coordinates to frame pixels; null when the point is in the letterbox. */
    float[] toFrame(float x, float y) {
        if (frame == null) return null;
        layoutFrame();
        if (x < dst.left || x >= dst.right || y < dst.top || y >= dst.bottom) return null;
        float fx = (x - dst.left) * frame.getWidth() / (float) Math.max(1, dst.width());
        float fy = (y - dst.top) * frame.getHeight() / (float) Math.max(1, dst.height());
        return new float[] {
                Math.max(0f, Math.min(frame.getWidth() - 1f, fx)),
                Math.max(0f, Math.min(frame.getHeight() - 1f, fy)),
        };
    }

    private void layoutFrame() {
        int vw = getWidth();
        int vh = getHeight();
        if (frame == null || vw <= 0 || vh <= 0) {
            dst.set(0, 0, Math.max(0, vw), Math.max(0, vh));
            return;
        }
        int fw = frame.getWidth();
        int fh = frame.getHeight();
        src.set(0, 0, fw, fh);
        float scale = Math.min(vw / (float) fw, vh / (float) fh);
        if (integerScale) {
            scale = Math.max(1f, (float) Math.floor(scale));
        }
        int w = Math.round(fw * scale);
        int h = Math.round(fh * scale);
        int left = (vw - w) / 2;
        int top = (vh - h) / 2;
        dst.set(left, top, left + w, top + h);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        canvas.drawColor(0xFF000000);
        if (frame == null) return;
        layoutFrame();
        canvas.drawBitmap(frame, src, dst, paint);
        Runnable listener = firstFrameDrawnListener;
        if (listener != null && !dst.isEmpty()) {
            firstFrameDrawnListener = null;
            post(listener);
        }
    }
}
