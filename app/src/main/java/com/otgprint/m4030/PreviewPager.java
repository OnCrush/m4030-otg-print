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
        chevron.setStyle(Paint.Style.STROKE);
        chevron.setStrokeWidth(3 * density);
        chevron.setStrokeCap(Paint.Cap.ROUND);
        chevron.setStrokeJoin(Paint.Join.ROUND);
        setContentDescription("인쇄 미리보기. 좌우로 밀어 페이지를 넘깁니다.");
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
        // 현재 면을 먼저 요청해야 먼저 그려짐
        for (int i : new int[]{index, index + 1, index - 1}) {
            if (i < 0 || i >= n) continue;
            drawSheet(c, i, (i - index) * W + offset, W, H);
        }
        // 위치 표시
        String label = (index + 1) + " / " + n;
        text.setTextSize(dp(13));
        text.setFakeBoldText(true);
        float tw = text.measureText(label) + dp(24);
        rect.set(W / 2 - tw / 2, H - dp(30), W / 2 + tw / 2, H - dp(6));
        pill.setColor(dark ? 0x66FFFFFF : 0xCC1C1F24);
        c.drawRoundRect(rect, dp(12), dp(12), pill);
        text.setColor(dark ? Color.BLACK : Color.WHITE);
        c.drawText(label, W / 2, H - dp(13.5f), text);
        // 넘김 화살표
        chevron.setColor(dark ? 0xCCFFFFFF : 0x991C1F24);
        float cy = (H - dp(36)) / 2;
        if (index > 0 && offset == 0) drawChevron(c, dp(16), cy, -1);
        if (index < n - 1 && offset == 0) drawChevron(c, W - dp(16), cy, 1);
    }

    private void drawChevron(Canvas c, float x, float y, int dir) {
        Path p = new Path();
        p.moveTo(x - dir * dp(5), y - dp(10));
        p.lineTo(x + dir * dp(5), y);
        p.lineTo(x - dir * dp(5), y + dp(10));
        c.drawPath(p, chevron);
    }

    private void drawSheet(Canvas c, int i, float dx, float W, float H) {
        float pad = dp(36), top = dp(10), bottom = dp(40);
        float aw = W - 2 * pad, ah = H - top - bottom;
        float asp = engine.aspect();
        float pw = Math.min(aw, ah / asp), ph = pw * asp;
        float left = dx + (W - pw) / 2, t = top + (ah - ph) / 2;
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
                engine.setFocus(index);
                invalidate();
                if (changed && listener != null) listener.onPageChanged(index);
            }
        });
        anim.start();
    }
}
