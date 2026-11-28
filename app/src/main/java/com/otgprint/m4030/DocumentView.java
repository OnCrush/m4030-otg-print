package com.otgprint.m4030;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.widget.OverScroller;

import java.util.ArrayList;
import java.util.List;

/** 세로로 이어지는 문서 보기 (스크롤 · 플링 · 두 손가락 확대 · 두 번 탭 확대) */
public class DocumentView extends View {
    public interface Listener {
        void onScrolled(float dy, float scrollY);
        void onPageChanged(int page, int count);
    }

    private static final float MAX_ZOOM = 3f;

    private final ViewerEngine engine;
    private List<Float> aspects = new ArrayList<>();
    private Listener listener;
    private final OverScroller scroller;
    private final GestureDetector gestures;
    private final ScaleGestureDetector scaler;
    private final float density;
    private float sx = 0, sy = 0, zoom = 1f;
    private float topInset = 0, bottomInset = 0;
    private int lastPage = -1;

    private final Paint bmpPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint white = new Paint();
    private final Paint shadow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();

    public DocumentView(Context c, ViewerEngine engine) {
        super(c);
        this.engine = engine;
        density = getResources().getDisplayMetrics().density;
        scroller = new OverScroller(c);
        white.setColor(0xFFFFFFFF);
        shadow.setColor(0x14000000);
        text.setTextAlign(Paint.Align.CENTER);
        text.setColor(0xFF8A919C);
        text.setTextSize(14 * density);
        setContentDescription("문서 보기. 위아래로 스크롤, 두 손가락으로 확대");

        gestures = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) {
                scroller.forceFinished(true);
                return true;
            }
            @Override public boolean onScroll(MotionEvent e1, MotionEvent e2, float dx, float dy) {
                scrollByPx(dx, dy);
                return true;
            }
            @Override public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
                scroller.fling((int) sx, (int) sy, (int) -vx, (int) -vy, 0, (int) maxX(), 0, (int) maxY());
                postInvalidateOnAnimation();
                return true;
            }
            @Override public boolean onDoubleTap(MotionEvent e) {
                zoomAround(zoom > 1.05f ? 1f : 2f, e.getX(), e.getY());
                return true;
            }
        });
        scaler = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector d) {
                zoomAround(zoom * d.getScaleFactor(), d.getFocusX(), d.getFocusY());
                return true;
            }
        });
    }

    public void setListener(Listener l) { listener = l; }

    public void setPages(List<Float> aspects) {
        this.aspects = new ArrayList<>(aspects);
        sx = sy = 0;
        zoom = 1;
        lastPage = -1;
        invalidate();
    }

    public void setInsets(float top, float bottom) { topInset = top; bottomInset = bottom; invalidate(); }

    private float dp(float v) { return v * density; }
    private float margin() { return dp(getWidth() >= dp(720) ? 28 : 12); }
    private float gap() { return dp(12); }
    private float baseW() { return Math.min(getWidth() - 2 * margin(), dp(900)); }
    private float pageW() { return baseW() * zoom; }

    private float contentH() {
        float h = topInset + bottomInset + 2 * margin();
        for (float a : aspects) h += pageW() * a + gap();
        return h;
    }

    private float contentW() { return Math.max(getWidth(), pageW() + 2 * margin()); }
    private float maxX() { return Math.max(0, contentW() - getWidth()); }
    private float maxY() { return Math.max(0, contentH() - getHeight()); }

    private void scrollByPx(float dx, float dy) {
        float oldY = sy;
        sx = Math.max(0, Math.min(maxX(), sx + dx));
        sy = Math.max(0, Math.min(maxY(), sy + dy));
        if (listener != null && sy != oldY) listener.onScrolled(sy - oldY, sy);
        invalidate();
    }

    private void zoomAround(float z, float fx, float fy) {
        z = Math.max(1f, Math.min(MAX_ZOOM, z));
        float k = z / zoom;
        if (Math.abs(k - 1) < 0.001f) return;
        float docY = sy + fy - topInset - margin();
        float docX = sx + fx;
        zoom = z;
        sy = Math.max(0, Math.min(maxY(), docY * k + topInset + margin() - fy));
        sx = Math.max(0, Math.min(maxX(), docX * k - fx));
        invalidate();
    }

    @Override
    public void computeScroll() {
        if (scroller.computeScrollOffset()) {
            float oldY = sy;
            sx = scroller.getCurrX();
            sy = scroller.getCurrY();
            if (listener != null && sy != oldY) listener.onScrolled(sy - oldY, sy);
            postInvalidateOnAnimation();
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        scaler.onTouchEvent(e);
        if (!scaler.isInProgress()) gestures.onTouchEvent(e);
        return true;
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        engine.setWidth((int) Math.min(w - 2 * margin(), dp(900)));
        sy = Math.min(sy, maxY());
        sx = Math.min(sx, maxX());
    }

    @Override
    protected void onDraw(Canvas c) {
        int n = aspects.size();
        if (n == 0) return;
        float W = getWidth(), H = getHeight();
        float pw = pageW();
        float left = (contentW() - pw) / 2 - sx;
        float y = topInset + margin() - sy;
        int first = -1, last = -1, center = 0;
        float mid = H * 0.4f;
        for (int i = 0; i < n; i++) {
            float ph = pw * aspects.get(i);
            if (y + ph >= 0 && y <= H) {
                if (first < 0) first = i;
                last = i;
                if (y <= mid) center = i;
            }
            y += ph + gap();
        }
        if (first < 0) { first = last = 0; }
        if (y - gap() < mid) center = last;
        engine.setVisible(first, last);

        y = topInset + margin() - sy;
        for (int i = 0; i < n; i++) {
            float ph = pw * aspects.get(i);
            if (y + ph >= 0 && y <= H) {
                for (int k = 3; k >= 1; k--) {
                    r.set(left - k * 0.5f * density, y + k * 0.6f * density, left + pw + k * 0.5f * density, y + ph + k * 1.4f * density);
                    c.drawRoundRect(r, dp(2), dp(2), shadow);
                }
                r.set(left, y, left + pw, y + ph);
                c.drawRect(r, white);
                Bitmap b = engine.get(i);
                if (b != null) c.drawBitmap(b, null, r, bmpPaint);
                else {
                    c.drawText(engine.isFailed(i) ? "이 페이지를 표시할 수 없어요" : "불러오는 중…", left + pw / 2, y + Math.min(ph / 2, H / 2), text);
                    engine.request(i);
                }
            }
            y += ph + gap();
        }
        // 다음 페이지 미리 그리기
        engine.request(last + 1);
        if (center != lastPage) {
            lastPage = center;
            if (listener != null) listener.onPageChanged(center, n);
        }
    }
}
