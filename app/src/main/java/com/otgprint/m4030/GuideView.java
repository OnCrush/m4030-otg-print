package com.otgprint.m4030;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewParent;

/**
 * 안내 애니메이션 공통 도구.
 * 모든 좌표는 가로 100 단위 기준 (u = 가로/100). 단계(step)마다 STEP_MS 동안 재생 후 반복.
 */
public abstract class GuideView extends View {
    protected final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    protected final Paint st = new Paint(Paint.ANTI_ALIAS_FLAG);
    protected final Paint tx = new Paint(Paint.ANTI_ALIAS_FLAG);
    protected final Path path = new Path();
    protected final RectF r = new RectF();
    /** 재생 기준 시각: 스와이프로 단계를 바꾸면 이 값을 옮겨서 그 단계부터 이어서 재생 */
    private long base = SystemClock.uptimeMillis();
    protected float u;
    // 손으로 넘기기
    private boolean touching, dragging, paused;
    private long frozenT, pausedT;
    private float downX, downY;
    private int slop = 16;

    protected GuideView(Context c) {
        super(c);
        st.setStyle(Paint.Style.STROKE);
        st.setStrokeCap(Paint.Cap.ROUND);
        st.setStrokeJoin(Paint.Join.ROUND);
        tx.setTextAlign(Paint.Align.CENTER);
        try { slop = ViewConfiguration.get(c).getScaledTouchSlop(); } catch (Exception ignored) { }
        setContentDescription("안내 애니메이션. 좌우로 밀거나 양쪽을 눌러 단계를 넘기고, 가운데를 누르면 멈춥니다.");
    }

    private long cycle() { return stepMs() * steps(); }

    private long currentT(long now) {
        if (touching) return frozenT;
        if (paused) return pausedT;
        return ((now - base) % cycle() + cycle()) % cycle();
    }

    /** 특정 단계 처음으로 이동 */
    private void goStep(int step, long now) {
        int n = steps();
        step = ((step % n) + n) % n;
        long t = step * stepMs();
        base = now - t;
        if (paused) pausedT = t;
    }

    /** 넘기는 중인 위치(px): 음수 = 다음 단계가 오른쪽에서 들어오는 중, 양수 = 이전 단계가 왼쪽에서 */
    private float offset;
    private android.animation.ValueAnimator slide;
    private android.view.VelocityTracker vt;

    /** offset 을 target 까지 부드럽게 옮기고, 한 화면 넘어가면 그 단계로 바꿈 */
    private void slideTo(float target, final int step) {
        if (slide != null) slide.cancel();
        final float W = getWidth();
        long dur = (long) (180 + 160 * Math.abs(target - offset) / Math.max(1, W));
        slide = android.animation.ValueAnimator.ofFloat(offset, target);
        slide.setDuration(dur);
        slide.setInterpolator(new android.view.animation.DecelerateInterpolator(1.8f));
        slide.addUpdateListener(a -> { offset = (float) a.getAnimatedValue(); invalidate(); });
        slide.addListener(new android.animation.AnimatorListenerAdapter() {
            boolean done;
            @Override public void onAnimationEnd(android.animation.Animator a) {
                if (done) return;
                done = true;
                long now = SystemClock.uptimeMillis();
                if (target < 0) goStep(step + 1, now);
                else if (target > 0) goStep(step - 1, now);
                else base = now - frozenT;
                offset = 0;
                touching = false;
                invalidate();
            }
        });
        slide.start();
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        long now = SystemClock.uptimeMillis();
        float W = getWidth();
        if (vt == null) vt = android.view.VelocityTracker.obtain();
        vt.addMovement(e);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                boolean wasSliding = slide != null && slide.isRunning();
                if (wasSliding) slide.cancel();            // 넘어가는 중에 다시 잡으면 그 자리에서 이어서
                if (!wasSliding || !touching) frozenT = currentT(now);
                touching = true;
                dragging = wasSliding;
                downX = e.getX() - offset;
                downY = e.getY();
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                float dx = e.getX() - downX, dy = e.getY() - downY;
                if (!dragging && Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy)) {
                    dragging = true;
                    downX += dx > 0 ? slop : -slop;        // 잡는 순간 튀지 않게
                    ViewParent pr = getParent();
                    if (pr != null) pr.requestDisallowInterceptTouchEvent(true);
                }
                if (dragging) { offset = Math.max(-W, Math.min(W, e.getX() - downX)); invalidate(); }
                return true;
            }
            case MotionEvent.ACTION_UP: {
                vt.computeCurrentVelocity(1000);
                float vx = vt.getXVelocity();
                vt.recycle(); vt = null;
                int step = (int) (frozenT / stepMs());
                float fast = 600 * getResources().getDisplayMetrics().density;
                if (dragging) {
                    if (offset < -W * 0.25f || (vx < -fast && offset < 0)) slideTo(-W, step);
                    else if (offset > W * 0.25f || (vx > fast && offset > 0)) slideTo(W, step);
                    else slideTo(0, step);
                } else {
                    float x = e.getX();
                    if (x < W * 0.25f) slideTo(W, step);
                    else if (x > W * 0.75f) slideTo(-W, step);
                    else {                       // 가운데 탭: 멈춤 / 다시 재생
                        touching = false;
                        if (paused) { paused = false; base = now - pausedT; }
                        else { paused = true; pausedT = frozenT; base = now - frozenT; }
                    }
                }
                dragging = false;
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                if (vt != null) { vt.recycle(); vt = null; }
                dragging = false;
                slideTo(0, (int) (frozenT / stepMs()));
                return true;
        }
        return super.onTouchEvent(e);
    }

    // ---- 하위 클래스가 정함 ----
    protected abstract int steps();
    protected abstract long stepMs();
    protected abstract float heightRatio();
    protected abstract String[] caption(int step);       // {제목, 설명}
    /** 장면 그리기. prog = 단계 안 진행(0~1), now = 시계(ms) */
    protected abstract void drawScene(Canvas c, int step, float prog, long now);

    @Override
    protected void onMeasure(int ws, int hs) {
        int w = MeasureSpec.getSize(ws);
        setMeasuredDimension(w, (int) (w * heightRatio()));
    }

    @Override
    protected void onDraw(Canvas c) {
        u = getWidth() / 100f;
        if (u <= 0) return;
        long now = SystemClock.uptimeMillis();
        long t = currentT(now);
        int step = (int) (t / stepMs());
        float prog = (t % stepMs()) / (float) stepMs();
        float H = heightRatio() * 100;

        // 배경 (부드러운 빛)
        vgrad(0, H, new int[]{0xFFF8FAFD, 0xFFE6ECF4}, null);
        rrect(c, 0, 0, 100, H, 4);
        p.setShader(new RadialGradient(30 * u, 20 * u, 60 * u, 0x66FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
        rrect(c, 0, 0, 100, H, 4);

        float W = getWidth();
        if (offset == 0) {
            drawScene(c, step, prog, now);
            drawCaptionText(c, step, H);
        } else {
            // 지금 단계와 옆 단계를 나란히 그려서 함께 밀려가게 (옆 단계는 그 단계의 첫 장면)
            int n = steps();
            int other = offset < 0 ? (step + 1) % n : (step - 1 + n) % n;
            drawPanel(c, step, prog, now, H, offset, W);
            drawPanel(c, other, 0f, now, H, offset < 0 ? offset + W : offset - W, W);
        }
        drawProgress(c, step, prog, H);
        drawControls(c, H);
        if (isShown()) postInvalidateOnAnimation();
    }

    private void drawPanel(Canvas c, int step, float prog, long now, float H, float dx, float W) {
        if (dx <= -W || dx >= W) return;
        c.save();
        c.clipRect(Math.max(0, dx), 0, Math.min(W, dx + W), getHeight());
        c.translate(dx, 0);
        drawScene(c, step, prog, now);
        drawCaptionText(c, step, H);
        c.restore();
    }

    /** 양옆 넘김 표시 + 멈춤 표시 */
    private void drawControls(Canvas c, float H) {
        float cy = (H - 16) * 0.45f;
        for (int k = 0; k < 2; k++) {
            float x = k == 0 ? 3.2f : 96.8f;
            solid(0x99FFFFFF);
            circle(c, x, cy, 2.6f);
            st.setColor(0x995B6270);
            st.setStrokeWidth(0.45f * u);
            path.reset();
            float d = k == 0 ? -1 : 1;
            path.moveTo((x - d * 0.6f) * u, (cy - 1.2f) * u);
            path.lineTo((x + d * 0.6f) * u, cy * u);
            path.lineTo((x - d * 0.6f) * u, (cy + 1.2f) * u);
            c.drawPath(path, st);
        }
        if (paused) {
            float w = textW("일시정지 · 누르면 재생", 2.4f, true) + 6;
            solid(0xCC1C1F24);
            rrect(c, 50 - w / 2, 2, 50 + w / 2, 6.6f, 2.3f);
            solid(0xFFFFFFFF);
            rrect(c, 50 - w / 2 + 2, 3.2f, 50 - w / 2 + 2.6f, 5.4f, 0.2f);
            rrect(c, 50 - w / 2 + 3.2f, 3.2f, 50 - w / 2 + 3.8f, 5.4f, 0.2f);
            text(c, "일시정지 · 누르면 재생", 50 + 1.2f, 5.2f, 2.4f, 0xFFFFFFFF, true, Paint.Align.CENTER);
        }
    }

    /** 아래쪽 설명 (장면과 함께 밀려감) */
    private void drawCaptionText(Canvas c, int step, float H) {
        String[] cap = caption(step);
        float cy = H - 11.5f;
        tx.setTextSize(4.4f * u);
        tx.setTypeface(Typeface.DEFAULT_BOLD);
        float tw = tx.measureText(cap[0]) / u;
        float bx = 50 - (tw + 7) / 2;
        solid(0xFF1565C0);
        c.drawCircle((bx + 2.5f) * u, (cy - 1.5f) * u, 2.5f * u, p);
        text(c, String.valueOf(step + 1), bx + 2.5f, cy - 0.2f, 3.2f, Color.WHITE, true, Paint.Align.CENTER);
        text(c, cap[0], bx + 7, cy, 4.4f, 0xFF1C1F24, true, Paint.Align.LEFT);
        text(c, cap[1], 50, cy + 5.2f, 3.1f, 0xFF5B6270, false, Paint.Align.CENTER);
    }

    /** 단계 진행 막대 (제자리에 고정, 단계 수만큼, 현재 단계는 시간에 따라 채워짐) */
    private void drawProgress(Canvas c, int step, float prog, float H) {
        int n = steps();
        float total = 30, gap = 1.6f, w = (total - gap * (n - 1)) / n, x = 50 - total / 2, y = H - 3.2f;
        for (int i = 0; i < n; i++) {
            solid(0xFFD3DAE4);
            rrect(c, x, y, x + w, y + 1.1f, 0.55f);
            float f = i < step ? 1 : i == step ? prog : 0;
            if (f > 0) {
                solid(0xFF1565C0);
                rrect(c, x, y, x + w * f, y + 1.1f, 0.55f);
            }
            x += w + gap;
        }
    }

    // ---------------- 기본 도구 ----------------

    protected static float ease(float t) { return t < 0.5f ? 4 * t * t * t : 1 - (float) Math.pow(-2 * t + 2, 3) / 2; }
    protected static float easeOut(float t) { return 1 - (float) Math.pow(1 - t, 3); }
    protected static float easeBack(float t) {   // 살짝 지나쳤다 돌아오는 느낌
        float c1 = 1.70158f, c3 = c1 + 1;
        return 1 + c3 * (float) Math.pow(t - 1, 3) + c1 * (float) Math.pow(t - 1, 2);
    }
    protected static float lerp(float a, float b, float t) { return a + (b - a) * t; }
    protected static float clamp01(float t) { return Math.max(0, Math.min(1, t)); }
    /** prog 가 [a, b] 구간에서 0→1 */
    protected static float seg(float prog, float a, float b) { return clamp01((prog - a) / (b - a)); }
    protected static int alpha(int color, float a) { return (Math.round(((color >>> 24) & 0xFF) * clamp01(a)) << 24) | (color & 0xFFFFFF); }

    protected void solid(int color) { p.setShader(null); p.setColor(color); }

    protected void hgrad(float l, float rr, int[] colors, float[] pos) {
        p.setShader(new LinearGradient(l * u, 0, rr * u, 0, colors, pos, Shader.TileMode.CLAMP));
    }

    protected void vgrad(float t, float b, int[] colors, float[] pos) {
        p.setShader(new LinearGradient(0, t * u, 0, b * u, colors, pos, Shader.TileMode.CLAMP));
    }

    protected void rrect(Canvas c, float l, float t, float rr, float b, float rad) {
        r.set(l * u, t * u, rr * u, b * u);
        c.drawRoundRect(r, rad * u, rad * u, p);
    }

    protected void strokeRect(Canvas c, float l, float t, float rr, float b, float rad, int color, float w) {
        st.setColor(color);
        st.setStrokeWidth(w * u);
        r.set(l * u, t * u, rr * u, b * u);
        c.drawRoundRect(r, rad * u, rad * u, st);
    }

    protected void poly(Canvas c, float... xy) {
        path.reset();
        path.moveTo(xy[0] * u, xy[1] * u);
        for (int i = 2; i < xy.length; i += 2) path.lineTo(xy[i] * u, xy[i + 1] * u);
        path.close();
        c.drawPath(path, p);
    }

    protected void circle(Canvas c, float x, float y, float rad) { c.drawCircle(x * u, y * u, rad * u, p); }

    protected void line(Canvas c, float x1, float y1, float x2, float y2, int color, float w) {
        st.setColor(color);
        st.setStrokeWidth(w * u);
        c.drawLine(x1 * u, y1 * u, x2 * u, y2 * u, st);
    }

    protected void shadow(Canvas c, float cx, float cy, float rx, float ry, int alpha) {
        p.setShader(new RadialGradient(cx * u, cy * u, rx * u, new int[]{Color.argb(alpha, 20, 30, 50), 0}, null, Shader.TileMode.CLAMP));
        c.save();
        c.scale(1, ry / rx, cx * u, cy * u);
        c.drawCircle(cx * u, cy * u, rx * u, p);
        c.restore();
    }

    protected void glow(Canvas c, float x, float y, float rad, int color) {
        p.setShader(new RadialGradient(x * u, y * u, rad * u, color, color & 0x00FFFFFF, Shader.TileMode.CLAMP));
        c.drawCircle(x * u, y * u, rad * u, p);
    }

    protected void text(Canvas c, String s, float x, float y, float size, int color, boolean bold, Paint.Align align) {
        tx.setTextSize(size * u);
        tx.setColor(color);
        tx.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        tx.setTextAlign(align);
        c.drawText(s, x * u, y * u, tx);
        tx.setTextAlign(Paint.Align.CENTER);
    }

    protected float textW(String s, float size, boolean bold) {
        tx.setTextSize(size * u);
        tx.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        return tx.measureText(s) / u;
    }

    // ---------------- 공통 소품 ----------------

    /** 휴대폰 본체(두께·반사 포함). 화면 영역을 돌려줌 {l,t,r,b} */
    protected float[] phone(Canvas c, float l, float t, float rr, float b) {
        float rad = (rr - l) * 0.16f, d = (rr - l) * 0.08f;
        shadow(c, (l + rr) / 2 + d, b + d + 1.5f, (rr - l) * 0.62f, 1.8f, 70);
        solid(0xFF0C0E11);
        rrect(c, l + d, t + d * 0.55f, rr + d, b + d * 0.55f, rad);
        p.setShader(new LinearGradient(l * u, t * u, rr * u, b * u,
                new int[]{0xFF4A505A, 0xFF22262C, 0xFF16181C}, new float[]{0, 0.45f, 1}, Shader.TileMode.CLAMP));
        rrect(c, l, t, rr, b, rad);
        float sl = l + (rr - l) * 0.055f, stp = t + (rr - l) * 0.065f, sr = rr - (rr - l) * 0.055f, sb = b - (rr - l) * 0.065f;
        solid(0xFFFFFFFF);
        rrect(c, sl, stp, sr, sb, rad * 0.7f);
        solid(0xFF2A2E34);
        rrect(c, rr + d - 0.25f, t + (b - t) * 0.22f, rr + d + 0.45f, t + (b - t) * 0.34f, 0.3f);
        return new float[]{sl, stp, sr, sb};
    }

    /** 휴대폰 화면 위 유리 반사 + 카메라 (화면 내용을 그린 뒤 호출) */
    protected void phoneGlass(Canvas c, float[] s) {
        solid(0x14FFFFFF);
        poly(c, s[0], s[1], s[0] + (s[2] - s[0]) * 0.55f, s[1], s[0], s[1] + (s[3] - s[1]) * 0.38f);
        solid(0xFF0A0A0A);
        circle(c, (s[0] + s[2]) / 2, s[1] + 1.6f, 0.7f);
    }

    /** 앞에서 비스듬히 본 레이저 프린터 */
    protected void printer(Canvas c, float L, float T, float R, float B, float D, float paperOut, boolean on, float pulse) {
        shadow(c, (L + R) / 2 + D / 2, B + 1.5f, (R - L) * 0.7f, 3, 80);
        p.setShader(new LinearGradient(R * u, 0, (R + D) * u, 0, 0xFFB4BCC6, 0xFF98A1AD, Shader.TileMode.CLAMP));
        poly(c, R, T, R + D, T - D, R + D, B - D, R, B);
        p.setShader(new LinearGradient(0, (T - D) * u, 0, T * u, 0xFFE6EAF0, 0xFFFAFBFD, Shader.TileMode.CLAMP));
        poly(c, L, T, L + D, T - D, R + D, T - D, R, T);
        float w = R - L;
        p.setShader(new LinearGradient(0, (T - D + 1.5f) * u, 0, (T - 1) * u, 0xFF2C3036, 0xFF50565F, Shader.TileMode.CLAMP));
        float il = L + w * 0.16f, ir = R - w * 0.13f, k = D * 0.66f;
        poly(c, il, T - 1.2f, il + k, T - 1.2f - k, ir + k, T - 1.2f - k, ir, T - 1.2f);
        if (paperOut > 0) {
            float e = ease(paperOut);
            float back = k, front = lerp(k * 0.95f, 0.8f, e);
            float pl = il + 2, pr = ir - 1;
            solid(0xFFFFFFFF);
            poly(c, pl + front, T - 0.8f - front, pl + back, T - 1.2f - k, pr + back, T - 1.2f - k, pr + front, T - 0.8f - front);
            for (int i = 0; i < 3; i++) {
                float kk = 0.25f + i * 0.2f;
                if (kk > e * 0.9f) break;
                float yy = T - 1.2f - k + (k - front) * kk + 0.6f;
                float off = back - (back - front) * kk;
                line(c, pl + off + 2, yy, pr + off - 5 - i * 3, yy, 0xFFB8BEC6, 0.25f);
            }
        }
        vgrad(T, B, new int[]{0xFFF5F7FA, 0xFFDCE1E7, 0xFFCDD3DB}, new float[]{0, 0.6f, 1});
        poly(c, L, T, R, T, R, B, L, B);
        line(c, L, T, R, T, 0xFF9AA3AE, 0.25f);
        line(c, R, T, R + D, T - D, 0xFF9AA3AE, 0.25f);
        line(c, R, T, R, B, 0xFF9AA3AE, 0.25f);
        float h = B - T;
        line(c, L + 1, T + h * 0.4f, R - 1, T + h * 0.4f, 0xFFB3BBC5, 0.25f);
        line(c, L + 1, B - h * 0.25f, R - 1, B - h * 0.25f, 0xFFB3BBC5, 0.25f);
        solid(0xFFAEB6C0);
        rrect(c, (L + R) / 2 - w * 0.17f, B - h * 0.16f, (L + R) / 2 + w * 0.17f, B - h * 0.1f, 0.9f);
        solid(0xFF2B3036);
        rrect(c, R - w * 0.35f, T + h * 0.08f, R - w * 0.06f, T + h * 0.27f, 1);
        solid(on ? 0xFF7FD36B : 0xFF55606B);
        rrect(c, R - w * 0.32f, T + h * 0.11f, R - w * 0.16f, T + h * 0.2f, 0.4f);
        boolean lit = on && pulse > 0.35f;
        solid(lit ? 0xFF35D36B : 0xFF6B7682);
        circle(c, R - w * 0.1f, T + h * 0.15f, 0.8f);
        if (lit) glow(c, R - w * 0.1f, T + h * 0.15f, 2.6f, 0x6635D36B);
        text(c, "M4030ND", L + w * 0.2f, T + h * 0.19f, 1.9f, 0xFF7A8490, true, Paint.Align.CENTER);
    }

    /** 손가락(터치 표시): press 0~1 이면 눌림 원이 퍼짐 */
    protected void finger(Canvas c, float x, float y, float press, float alpha) {
        if (alpha <= 0) return;
        if (press > 0) {
            st.setColor(alpha(0x991565C0, (1 - press) * alpha));
            st.setStrokeWidth(0.5f * u);
            c.drawCircle(x * u, y * u, (1.5f + press * 4.5f) * u, st);
        }
        float s = 1 - 0.12f * (press > 0 ? (float) Math.sin(Math.PI * Math.min(1, press * 2)) : 0);
        solid(alpha(0x33000000, alpha));
        circle(c, x + 0.6f, y + 0.8f, 2.6f * s);
        p.setShader(new RadialGradient((x - 0.6f) * u, (y - 0.6f) * u, 2.8f * u,
                alpha(0xFFFFE0CC, alpha), alpha(0xFFF4B896, alpha), Shader.TileMode.CLAMP));
        circle(c, x, y, 2.5f * s);
        st.setColor(alpha(0x66C98B6B, alpha));
        st.setStrokeWidth(0.25f * u);
        c.drawCircle(x * u, y * u, 2.5f * s * u, st);
    }

    /** 말풍선 이름표 + 지시선 */
    protected void tag(Canvas c, String s, float x, float py, float px) {
        line(c, px, py, x - 1, py, 0xFF5B6270, 0.25f);
        float w = textW(s, 2.6f, true) + 3;
        solid(0xFFFFFFFF);
        rrect(c, x - 1, py - 2.2f, x - 1 + w, py + 2.2f, 2.2f);
        strokeRect(c, x - 1, py - 2.2f, x - 1 + w, py + 2.2f, 2.2f, 0xFFD3D9E1, 0.25f);
        text(c, s, x + 0.5f, py + 0.9f, 2.6f, 0xFF1C1F24, true, Paint.Align.LEFT);
    }
}
