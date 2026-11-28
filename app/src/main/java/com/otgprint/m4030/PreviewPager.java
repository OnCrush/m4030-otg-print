package com.otgprint.m4030;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewParent;
import android.view.animation.DecelerateInterpolator;

/** 인쇄 면을 좌우로 넘겨보는 미리보기 (스와이프 / 양쪽 탭 / 가운데 탭 = 크게 보기) */
public class PreviewPager extends View {
    public interface Listener {
        void onPageChanged(int index);
        void onTap(int index);
        void onEmptyTap();
    }

    private final PreviewEngine engine;
    private Listener listener;
    private int index = 0;
    private float offset = 0;
    private ValueAnimator anim;
    private VelocityTracker vt;
    private float downX, downY;
    private boolean dragging;
    private final int slop;
    private final float density;
    private boolean dark;
    private String emptyTitle = "", emptySub = "";

    // 위아래 스크롤 모드
    private boolean vertical;
    private float vScroll = 0;
    private final android.widget.OverScroller scroller;
    private final android.view.GestureDetector vGestures;

    // 확대 (두 손가락 / 두 번 탭)
    private static final float MAX_ZOOM = 4f;
    private float zoom = 1f, panX = 0, panY = 0;
    private final android.view.ScaleGestureDetector scaler;

    /** 면마다 아래에 흐리게 쓸 설명 (예: "1 / 7  ·  1장 앞면") */
    public interface FaceLabel { String of(int index, int count); }
    private FaceLabel faceLabel = (i, n) -> (i + 1) + " / " + n;
    private final Paint faint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Paint paper = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bmpPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint chevron = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    public PreviewPager(Context c, PreviewEngine engine, boolean dark) {
        super(c);
        this.engine = engine;
        this.dark = dark;
        density = getResources().getDisplayMetrics().density;
        slop = ViewConfiguration.get(c).getScaledTouchSlop();
        paper.setColor(Color.WHITE);
        shadow.setColor(0x1A000000);
        text.setTextAlign(Paint.Align.CENTER);
        faint.setTextAlign(Paint.Align.CENTER);
        chevron.setStyle(Paint.Style.STROKE);
        chevron.setStrokeWidth(3 * density);
        chevron.setStrokeCap(Paint.Cap.ROUND);
        chevron.setStrokeJoin(Paint.Join.ROUND);
        setContentDescription("인쇄 미리보기. 좌우로 밀어 페이지를 넘깁니다.");
        scroller = new android.widget.OverScroller(c);
        vGestures = new android.view.GestureDetector(c, new android.view.GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { scroller.forceFinished(true); return true; }
            @Override public boolean onScroll(MotionEvent e1, MotionEvent e2, float dx, float dy) {
                if (!vertical && !zoomed()) return false;          // 넘기기 모드 기본 동작은 아래에서
                ViewParent p = getParent();
                if (p != null) p.requestDisallowInterceptTouchEvent(true);
                panX = clampPX(panX - dx);
                if (vertical) vScroll = clampVz(vScroll + dy / zoom);
                else panY = clampPY(panY - dy);
                invalidate();
                return true;
            }
            @Override public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
                if (!vertical) return false;
                int lo = (int) clampVz(minV()), hi = (int) clampVz(maxVz());
                scroller.fling(0, (int) vScroll, 0, (int) (-vy / zoom), 0, 0, lo, hi);
                postInvalidateOnAnimation();
                return true;
            }
            @Override public boolean onSingleTapConfirmed(MotionEvent e) {
                if (!vertical) return false;
                if (engine.count() == 0 && listener != null) listener.onEmptyTap();
                else if (listener != null) listener.onTap(index);
                return true;
            }
            @Override public boolean onDoubleTap(MotionEvent e) {
                if (engine.count() == 0) return false;
                zoomTo(zoom != 1f ? 1f : 2.5f, e.getX(), e.getY());
                return true;
            }
        });
        scaler = new android.view.ScaleGestureDetector(c, new android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(android.view.ScaleGestureDetector d) {
                ViewParent p = getParent();
                if (p != null) p.requestDisallowInterceptTouchEvent(true);
                zoomTo(zoom * d.getScaleFactor(), d.getFocusX(), d.getFocusY());
                return true;
            }
        });
    }

    /** true = 위아래로 이어서 스크롤, false = 한 장씩 좌우로 넘기기 */
    public void setVertical(boolean v) {
        if (vertical == v) return;
        vertical = v;
        offset = 0;
        setContentDescription(v ? "인쇄 미리보기. 위아래로 스크롤합니다." : "인쇄 미리보기. 좌우로 밀어 페이지를 넘깁니다.");
        zoom = 1; panX = panY = 0;
        if (v) post(() -> { vScroll = clampV(index * (vPageH() + vGap())); invalidate(); });
        invalidate();
    }

    public boolean isVertical() { return vertical; }

    private boolean zoomed() { return zoom > 1.01f; }

    // 화면 x = panX + W/2 + (x - W/2) * zoom  (세로 모드는 y 대신 vScroll 로 이동)
    private float clampPX(float x) { float m = getWidth() / 2f * (zoom - 1); return m <= 0 ? 0 : Math.max(-m, Math.min(m, x)); }
    private float clampPY(float y) { float m = getHeight() / 2f * (zoom - 1); return m <= 0 ? 0 : Math.max(-m, Math.min(m, y)); }
    /** 세로 모드 스크롤 범위 (확대·축소 모두 반영, 내용이 화면보다 작으면 가운데) */
    private float clampVz(float y) {
        float lo = minV(), hi = maxVz();
        return lo > hi ? (lo + hi) / 2 : Math.max(lo, Math.min(hi, y));
    }
    /** 축소 한계: 세로 모드에서 한 면 전체가 화면에 들어오는 크기까지 (넘기기 모드는 이미 한 면이 다 보여서 축소 없음) */
    private float minZoom() {
        if (!vertical || getHeight() == 0) return 1f;
        float fit = getHeight() / (vPageH() + 2 * vGap() + dp(24));
        return Math.max(0.25f, Math.min(1f, fit));
    }
    private float minV() { return -getHeight() / 2f * (1 - 1 / zoom); }
    private float maxVz() { return maxV() + getHeight() / 2f * (1 - 1 / zoom); }

    /** 손가락 위치(fx, fy)를 기준으로 확대 */
    private void zoomTo(float z, float fx, float fy) {
        z = Math.max(minZoom(), Math.min(MAX_ZOOM, z));
        if (Math.abs(z - 1f) < 0.03f) z = 1f;     // 원래 크기 근처는 딱 맞춤
        float W = getWidth(), H = getHeight();
        float cx = W / 2 + (fx - panX - W / 2) / zoom;          // 손가락 아래 내용의 원래 좌표
        if (vertical) {
            float yAbs = H / 2 + (fy - H / 2) / zoom + vScroll;
            zoom = z;
            vScroll = yAbs - H / 2 - (fy - H / 2) / zoom;
            vScroll = clampVz(vScroll);
        } else {
            float cy = H / 2 + (fy - panY - H / 2) / zoom;
            zoom = z;
            panY = clampPY(fy - H / 2 - (cy - H / 2) * zoom);
        }
        panX = clampPX(fx - W / 2 - (cx - W / 2) * zoom);
        if (zoom <= 1f) { panX = panY = 0; if (vertical) vScroll = clampVz(vScroll); }
        invalidate();
    }

    private float vPad() { return dp(20); }
    private float vGap() { return dp(30); }     // 면 사이: 아래 흐린 페이지 표시가 들어갈 자리
    private float vPageW() { return Math.min(getWidth() - 2 * vPad(), dp(720)); }
    private float vPageH() { return vPageW() * engine.aspect(); }
    private float maxV() {
        int n = engine.count();
        return Math.max(0, vGap() + n * (vPageH() + vGap()) + dp(30) - getHeight());
    }
    private float clampV(float y) { return Math.max(0, Math.min(maxV(), y)); }

    @Override
    public void computeScroll() {
        if (vertical && scroller.computeScrollOffset()) {
            vScroll = clampVz(scroller.getCurrY());
            postInvalidateOnAnimation();
        }
    }

    public void setListener(Listener l) { listener = l; }
    public void setEmptyText(String title, String sub) { emptyTitle = title; emptySub = sub; invalidate(); }
    public int getIndex() { return index; }

    public void setIndex(int i) {
        if (anim != null) anim.cancel();
        int n = engine.count();
        index = n == 0 ? 0 : Math.max(0, Math.min(n - 1, i));
        offset = 0;
        engine.setFocus(index);
        if (vertical && getWidth() > 0) {
            vScroll = zoom < 1f ? clampVz(vGap() + index * (vPageH() + vGap()) + vPageH() / 2 - getHeight() / 2f)
                    : clampVz(index * (vPageH() + vGap()));
        }
        invalidate();
    }

    private float dp(float v) { return v * density; }

    @Override
    protected void onDraw(Canvas c) {
        int n = engine.count();
        float W = getWidth(), H = getHeight();
        if (n == 0) {
            drawEmpty(c, W, H);
            return;
        }
        if (index >= n) index = n - 1;
        if (vertical) { drawVertical(c, n, W, H); return; }
        c.save();
        if (zoomed()) { c.translate(panX, panY); c.scale(zoom, zoom, W / 2, H / 2); }
        // 현재 면을 먼저 요청해야 먼저 그려짐
        for (int i : new int[]{index, index + 1, index - 1}) {
            if (i < 0 || i >= n) continue;
            if (zoomed() && i != index) continue;
            drawSheet(c, i, (i - index) * W + offset, W, H);
        }
        c.restore();
        if (zoomed()) drawZoomBadge(c, W);
        // 위치 표시는 각 면 아래 흐린 글씨 (drawSheet)
        // 넘김 화살표
        chevron.setColor(dark ? 0xCCFFFFFF : 0x991C1F24);
        float cy = (H - dp(36)) / 2;
        if (index > 0 && offset == 0 && !zoomed()) drawChevron(c, dp(16), cy, -1);
        if (index < n - 1 && offset == 0 && !zoomed()) drawChevron(c, W - dp(16), cy, 1);
    }

    /** 확대 중 표시 (두 번 탭하면 원래 크기) */
    private void drawZoomBadge(Canvas c, float W) {
        String s = Math.round(zoom * 100) + "%  · 두 번 탭: 원래 크기";
        text.setTextSize(dp(12));
        text.setFakeBoldText(true);
        float tw = text.measureText(s) + dp(20);
        rect.set(dp(10), dp(10), dp(10) + tw, dp(32));
        pill.setColor(dark ? 0x66FFFFFF : 0xCC1C1F24);
        c.drawRoundRect(rect, dp(11), dp(11), pill);
        text.setColor(dark ? Color.BLACK : Color.WHITE);
        c.drawText(s, rect.centerX(), dp(25.5f), text);
    }

    private void drawChevron(Canvas c, float x, float y, int dir) {
        Path p = new Path();
        p.moveTo(x - dir * dp(5), y - dp(10));
        p.lineTo(x + dir * dp(5), y);
        p.lineTo(x - dir * dp(5), y + dp(10));
        c.drawPath(p, chevron);
    }

    /** 위아래 스크롤 모드: 면을 세로로 이어서 그림 */
    private void drawVertical(Canvas c, int n, float W, float H) {
        c.save();
        if (zoom != 1f) { c.translate(panX, 0); c.scale(zoom, zoom, W / 2, H / 2); }
        drawVerticalPages(c, n, W, H);
        c.restore();
        drawVerticalOverlay(c, n, W, H);
        if (zoom != 1f) drawZoomBadge(c, W);
    }

    private void drawVerticalPages(Canvas c, int n, float W, float H) {
        float pw = vPageW(), ph = vPageH(), gap = vGap(), left = (W - pw) / 2;
        int center = 0;
        // 보이는 면 중 가운데 것부터 요청
        // 축소하면 화면에 더 많은 면이 보임: 보이는 범위 = 가운데 ± H/2/zoom
        float top = vScroll + H / 2 - H / 2 / zoom, bot = vScroll + H / 2 + H / 2 / zoom;
        int first = Math.max(0, (int) ((top - gap) / (ph + gap)));
        int last = Math.min(n - 1, (int) (bot / (ph + gap)));
        float mid = vScroll + H / 2;
        center = Math.max(0, Math.min(n - 1, (int) ((mid - gap) / (ph + gap))));
        if (center != index) {
            index = center;
            engine.setFocus(index);
            if (listener != null) listener.onPageChanged(index);
        }
        drawSheetAt(c, center, left, gap + center * (ph + gap) - vScroll, pw, ph);
        for (int i = first; i <= last; i++) {
            if (i == center) continue;
            drawSheetAt(c, i, left, gap + i * (ph + gap) - vScroll, pw, ph);
        }
        for (int i = first; i <= last; i++) drawFaceLabel(c, i, n, W / 2, gap + i * (ph + gap) - vScroll + ph + dp(19));
    }

    private void drawVerticalOverlay(Canvas c, int n, float W, float H) {
        String label = (index + 1) + " / " + n;
        text.setTextSize(dp(13));
        text.setFakeBoldText(true);
        float tw = text.measureText(label) + dp(24);
        rect.set(W - tw - dp(12), dp(10), W - dp(12), dp(34));
        pill.setColor(dark ? 0x66FFFFFF : 0xCC1C1F24);
        c.drawRoundRect(rect, dp(12), dp(12), pill);
        text.setColor(dark ? Color.BLACK : Color.WHITE);
        c.drawText(label, W - tw / 2 - dp(12), dp(26.5f), text);
        // 스크롤 위치 막대
        float lo = minV(), hi = maxVz(), view = H / zoom, total = hi - lo + view;
        if (hi > lo && total > view) {
            float bh = Math.max(dp(30), H * view / total), by = (H - bh) * ((vScroll - lo) / (hi - lo));
            pill.setColor(dark ? 0x55FFFFFF : 0x551C1F24);
            rect.set(W - dp(5), by, W - dp(2), by + bh);
            c.drawRoundRect(rect, dp(2), dp(2), pill);
        }
    }

    private void drawSheet(Canvas c, int i, float dx, float W, float H) {
        float pad = dp(36), top = dp(10), bottom = dp(34);
        float aw = W - 2 * pad, ah = H - top - bottom;
        float asp = engine.aspect();
        float pw = Math.min(aw, ah / asp), ph = pw * asp;
        float t = top + (ah - ph) / 2;
        drawSheetAt(c, i, dx + (W - pw) / 2, t, pw, ph);
        drawFaceLabel(c, i, engine.count(), dx + W / 2, t + ph + dp(19));
    }

    public void setFaceLabel(FaceLabel l) { faceLabel = l; invalidate(); }

    /** 면 아래 작은 회색 글씨: "3 / 7  ·  2장 앞면" */
    private void drawFaceLabel(Canvas c, int i, int n, float cx, float baseline) {
        String s = faceLabel.of(i, n);
        if (s == null || s.isEmpty()) return;
        faint.setTextSize(dp(11.5f));
        faint.setColor(dark ? 0x99FFFFFF : 0xFF9AA1AC);
        c.drawText(s, cx, baseline, faint);
    }

    private void drawSheetAt(Canvas c, int i, float left, float t, float pw, float ph) {
        // 그림자 (여러 겹)
        for (int k = 3; k >= 1; k--) {
            rect.set(left - k * 0.6f * density, t + k * density, left + pw + k * 0.6f * density, t + ph + k * 1.6f * density);
            c.drawRoundRect(rect, dp(2), dp(2), shadow);
        }
        rect.set(left, t, left + pw, t + ph);
        c.drawRect(rect, paper);
        Bitmap b = engine.get(i);
        if (b != null) {
            c.drawBitmap(b, null, rect, bmpPaint);
        } else {
            text.setFakeBoldText(false);
            text.setTextSize(dp(14));
            text.setColor(0xFF8A919C);
            c.drawText(engine.isFailed(i) ? "미리보기를 만들 수 없어요" : "미리보기 준비 중…", left + pw / 2, t + ph / 2, text);
            engine.request(i);
        }
    }

    private void drawEmpty(Canvas c, float W, float H) {
        float pw = Math.min(W * 0.42f, (H - dp(80)) / 1.414f), ph = pw * 1.414f;
        float left = (W - pw) / 2, t = (H - ph) / 2 - dp(24);
        Paint dash = new Paint(Paint.ANTI_ALIAS_FLAG);
        dash.setStyle(Paint.Style.STROKE);
        dash.setStrokeWidth(dp(2));
        dash.setColor(dark ? 0x66FFFFFF : 0xFFB8C0CC);
        dash.setPathEffect(new android.graphics.DashPathEffect(new float[]{dp(8), dp(6)}, 0));
        rect.set(left, t, left + pw, t + ph);
        c.drawRoundRect(rect, dp(6), dp(6), dash);
        text.setColor(dark ? 0xCCFFFFFF : 0xFF1565C0);
        text.setTextSize(dp(34));
        text.setFakeBoldText(true);
        c.drawText("+", W / 2, t + ph / 2 + dp(12), text);
        text.setTextSize(dp(16));
        text.setColor(dark ? Color.WHITE : 0xFF1C1F24);
        c.drawText(emptyTitle, W / 2, t + ph + dp(30), text);
        text.setFakeBoldText(false);
        text.setTextSize(dp(13));
        text.setColor(dark ? 0xB3FFFFFF : 0xFF5B6270);
        c.drawText(emptySub, W / 2, t + ph + dp(50), text);
    }

    // ---------------- 터치 ----------------

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        scaler.onTouchEvent(e);
        if (scaler.isInProgress()) { dragging = false; offset = 0; return true; }
        vGestures.onTouchEvent(e);                 // 두 번 탭 확대, 확대 중 이동, 세로 스크롤
        if (vertical || zoomed()) return true;
        int n = engine.count();
        if (vt == null) vt = VelocityTracker.obtain();
        vt.addMovement(e);
        float W = getWidth();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (anim != null && anim.isRunning()) anim.end();
                downX = e.getX();
                downY = e.getY();
                dragging = false;
                return true;
            case MotionEvent.ACTION_MOVE: {
                float dx = e.getX() - downX, dy = e.getY() - downY;
                if (!dragging && n > 1 && Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy)) {
                    dragging = true;
                    ViewParent p = getParent();
                    if (p != null) p.requestDisallowInterceptTouchEvent(true);
                }
                if (dragging) {
                    boolean edge = (index == 0 && dx > 0) || (index == n - 1 && dx < 0);
                    offset = edge ? dx * 0.3f : dx;
                    invalidate();
                }
                return true;
            }
            case MotionEvent.ACTION_UP: {
                vt.computeCurrentVelocity(1000);
                float vx = vt.getXVelocity();
                recycleVt();
                if (dragging) {
                    int target = index;
                    if ((offset < -W / 4 || vx < -dp(600)) && index < n - 1) target = index + 1;
                    else if ((offset > W / 4 || vx > dp(600)) && index > 0) target = index - 1;
                    settle(target);
                } else if (n == 0) {
                    if (listener != null) listener.onEmptyTap();
                } else {
                    float x = e.getX();
                    if (x < W * 0.2f && index > 0) { offset = 0; settle(index - 1); }
                    else if (x > W * 0.8f && index < n - 1) { offset = 0; settle(index + 1); }
                    else if (listener != null) listener.onTap(index);
                }
                dragging = false;
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                recycleVt();
                if (dragging) settle(index);
                dragging = false;
                return true;
        }
        return super.onTouchEvent(e);
    }

    private void recycleVt() { if (vt != null) { vt.recycle(); vt = null; } }

    private void settle(final int target) {
        final float W = getWidth();
        float end = (index - target) * W;
        anim = ValueAnimator.ofFloat(offset, end);
        anim.setDuration(240);
        anim.setInterpolator(new DecelerateInterpolator(1.6f));
        anim.addUpdateListener(a -> { offset = (float) a.getAnimatedValue(); invalidate(); });
        anim.addListener(new android.animation.AnimatorListenerAdapter() {
            boolean done;
            @Override public void onAnimationEnd(android.animation.Animator a) {
                if (done) return;
                done = true;
                boolean changed = index != target;
                index = target;
                offset = 0;
                if (changed) { zoom = 1; panX = panY = 0; }
                engine.setFocus(index);
                invalidate();
                if (changed && listener != null) listener.onPageChanged(index);
            }
        });
        anim.start();
    }
}
