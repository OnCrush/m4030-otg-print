package com.otgprint.m4030;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.View;

/**
 * 연결 방법 입체 애니메이션 (반복 재생)
 * 1) 프린터 케이블(USB-A) 끝에 OTG 젠더를 끼운다
 * 2) 젠더의 USB-C 쪽을 휴대폰 충전 단자에 꽂는다
 * 3) USB 연결 허용 → 인쇄
 * 모든 좌표는 가로 100 단위 기준 (u = 가로/100).
 */
public class ConnectGuideView extends View {
    private static final long STEP_MS = 3400;
    private static final int STEPS = 3;
    private static final float H_RATIO = 0.96f;
    private static final String[][] CAPTIONS = {
            {"케이블 끝에 OTG 젠더 끼우기", "프린터에 연결된 USB 케이블의 네모난 단자에 젠더를 끼워요"},
            {"휴대폰에 꽂기", "젠더의 작은 단자(USB-C)를 휴대폰 충전 단자에 꽂아요"},
            {"권한 허용 후 인쇄", "'USB 연결 허용' 창에서 확인을 누르면 준비 끝!"},
    };

    // 휴대폰
    private static final float PH_L = 12, PH_T = 3, PH_R = 36, PH_B = 49, PH_DX = 2.2f, PH_DY = 1.2f;
    private static final float PORT_X = (PH_L + PH_R) / 2 + PH_DX / 2;
    // 젠더 (USB-C 플러그 + 본체)
    private static final float C_W = 3.2f, C_H = 2.8f, BODY_W = 7.4f, BODY_H = 8f;
    // USB-A 플러그
    private static final float SHELL_W = 5.6f, SHELL_H = 5f, GRIP_W = 6.8f, GRIP_H = 7.5f, INSERT = 4.2f;
    // 위치
    private static final float REST_X = 47, REST_SHELL_T = 56;
    private static final float PHONE_BODY_T = PH_B + PH_DY;   // 젠더가 꽂혔을 때 본체 윗면

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint st = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tx = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF r = new RectF();
    private final long start = SystemClock.uptimeMillis();
    private float u;

    public ConnectGuideView(Context c) {
        super(c);
        st.setStyle(Paint.Style.STROKE);
        st.setStrokeCap(Paint.Cap.ROUND);
        st.setStrokeJoin(Paint.Join.ROUND);
        tx.setTextAlign(Paint.Align.CENTER);
        tx.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
    }

    @Override
    protected void onMeasure(int ws, int hs) {
        int w = MeasureSpec.getSize(ws);
        setMeasuredDimension(w, (int) (w * H_RATIO));
    }

    private static float ease(float t) { return t < 0.5f ? 4 * t * t * t : 1 - (float) Math.pow(-2 * t + 2, 3) / 2; }
    private static float lerp(float a, float b, float t) { return a + (b - a) * t; }
    private static float clamp01(float t) { return Math.max(0, Math.min(1, t)); }

    // ---------------- 그리기 도우미 ----------------

    private void solid(int color) { p.setShader(null); p.setColor(color); }

    private void hgrad(float l, float rr, int[] colors, float[] pos) {
        p.setShader(new LinearGradient(l * u, 0, rr * u, 0, colors, pos, Shader.TileMode.CLAMP));
    }

    private void vgrad(float t, float b, int[] colors, float[] pos) {
        p.setShader(new LinearGradient(0, t * u, 0, b * u, colors, pos, Shader.TileMode.CLAMP));
    }

    private void rrect(Canvas c, float l, float t, float rr, float b, float rad) {
        r.set(l * u, t * u, rr * u, b * u);
        c.drawRoundRect(r, rad * u, rad * u, p);
    }

    private void poly(Canvas c, float... xy) {
        path.reset();
        path.moveTo(xy[0] * u, xy[1] * u);
        for (int i = 2; i < xy.length; i += 2) path.lineTo(xy[i] * u, xy[i + 1] * u);
        path.close();
        c.drawPath(path, p);
    }

    private void shadow(Canvas c, float cx, float cy, float rx, float ry, int alpha) {
        p.setShader(new RadialGradient(cx * u, cy * u, rx * u, new int[]{Color.argb(alpha, 20, 30, 50), 0}, null, Shader.TileMode.CLAMP));
        c.save();
        c.scale(1, ry / rx, cx * u, cy * u);
        c.drawCircle(cx * u, cy * u, rx * u, p);
        c.restore();
    }

    private void text(Canvas c, String s, float x, float y, float size, int color, boolean bold) {
        tx.setTextSize(size * u);
        tx.setColor(color);
        tx.setFakeBoldText(false);
        tx.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        c.drawText(s, x * u, y * u, tx);
    }

    // ---------------- 메인 ----------------

    @Override
    protected void onDraw(Canvas c) {
        u = getWidth() / 100f;
        if (u <= 0) return;
        long now = SystemClock.uptimeMillis();
        long t = (now - start) % (STEP_MS * STEPS);
        int step = (int) (t / STEP_MS);
        float prog = (t % STEP_MS) / (float) STEP_MS;          // 0~1 단계 진행
        float m = ease(clamp01((prog - 0.12f) / 0.55f));       // 움직임 구간
        float pulse = (float) (0.5 + 0.5 * Math.sin(now / 170.0));

        // 배경
        vgrad(0, 96, new int[]{0xFFF7F9FC, 0xFFE8EDF4}, null);
        rrect(c, 0, 0, 100, 96, 4);

        // 젠더·플러그 위치 계산
        float ax, bodyT, shellT;             // 젠더 x, 젠더 본체 윗면, USB-A 금속부 윗면
        float restBodyT = REST_SHELL_T + INSERT - BODY_H;
        if (step == 0) {
            ax = REST_X;
            shellT = REST_SHELL_T;
            bodyT = lerp(restBodyT - 14, restBodyT, m);
        } else if (step == 1) {
            float a = ease(clamp01(m / 0.62f)), b = ease(clamp01((m - 0.62f) / 0.38f));
            ax = lerp(REST_X, PORT_X, a);
            float lineUp = PHONE_BODY_T + 4.5f;            // 휴대폰 바로 아래에서 줄 맞춤
            bodyT = b > 0 ? lerp(lineUp, PHONE_BODY_T, b) : lerp(restBodyT, lineUp, a) - (float) Math.sin(Math.PI * a) * 2;
            shellT = bodyT + BODY_H - INSERT;
        } else {
            ax = PORT_X;
            bodyT = PHONE_BODY_T;
            shellT = bodyT + BODY_H - INSERT;
        }

        // 그림자
        shadow(c, 26, 52.5f, 15, 1.8f, 70);
        shadow(c, 75, 64.5f, 26, 3.2f, 80);
        shadow(c, ax + 1, shellT + SHELL_H + GRIP_H + 4, 6, 1, 50);

        // 케이블 (프린터 뒤로 들어감 → 프린터를 나중에 그림)
        drawCable(c, ax, shellT + SHELL_H + GRIP_H + 2.5f);
        drawPrinter(c, step == 2 ? clamp01((prog - 0.35f) / 0.5f) : 0, step == 2, pulse);

        // 목표 위치 안내 (점선 윤곽 + 맥박 원)
        if (step == 0 && m < 1) {
            ghost(c, REST_X, restBodyT, pulse);
            ring(c, REST_X, REST_SHELL_T + 0.5f, pulse);
        } else if (step == 1 && m < 1) {
            ghost(c, PORT_X, PHONE_BODY_T, pulse);
            ring(c, PORT_X, PH_B + PH_DY / 2, pulse);
        }

        // USB-A 플러그 → 젠더 순서 (젠더가 금속부를 덮음)
        drawUsbA(c, ax, shellT);
        drawAdapter(c, ax, bodyT, step == 0 ? clamp01(m * 3) : 1);
        // 휴대폰을 마지막에 그려야 USB-C 끝이 단자 안으로 숨음
        drawPhone(c, step, prog);

        // 이름표
        if (step == 0) {
            tag(c, "OTG 젠더", ax + 12, bodyT + 3.5f, ax + BODY_W / 2 + 0.6f, bodyT + 3.5f);
            tag(c, "프린터 케이블", ax + 13.5f, shellT + SHELL_H + 4, ax + GRIP_W / 2 + 0.6f, shellT + SHELL_H + 4);
        } else if (step == 1 && m > 0.95f) {
            tag(c, "딸깍!", PORT_X + 11, PHONE_BODY_T + 2, PORT_X + BODY_W / 2 + 0.8f, PHONE_BODY_T + 1);
        }

        // 설명
        float cy = 84.5f;
        String num = String.valueOf(step + 1);
        tx.setTextSize(4.6f * u);
        tx.setTypeface(Typeface.DEFAULT_BOLD);
        float tw = tx.measureText(CAPTIONS[step][0]) / u;
        float bx = 50 - (tw + 7) / 2;
        solid(0xFF1565C0);
        c.drawCircle((bx + 2.6f) * u, (cy - 1.6f) * u, 2.6f * u, p);
        text(c, num, bx + 2.6f, cy, 3.4f, Color.WHITE, true);
        tx.setTextAlign(Paint.Align.LEFT);
        text(c, CAPTIONS[step][0], bx + 7, cy, 4.6f, 0xFF1C1F24, true);
        tx.setTextAlign(Paint.Align.CENTER);
        text(c, CAPTIONS[step][1], 50, cy + 5.6f, 3.3f, 0xFF5B6270, false);
        // 단계 표시
        for (int i = 0; i < STEPS; i++) {
            float w = i == step ? 7 : 2.2f;
            float x0 = 50 - 8 + i * 5.4f + (i > step ? 4.8f : 0);
            solid(i == step ? 0xFF1565C0 : 0xFFC5CDD8);
            rrect(c, x0, 92.6f, x0 + w, 94f, 0.7f);
        }

        if (isShown()) postInvalidateOnAnimation();
    }

    // ---------------- 부품 ----------------

    private void drawPhone(Canvas c, int step, float prog) {
        // 옆면 두께
        solid(0xFF0C0E11);
        rrect(c, PH_L + PH_DX, PH_T + PH_DY, PH_R + PH_DX, PH_B + PH_DY, 4);
        // 앞면
        p.setShader(new LinearGradient(PH_L * u, PH_T * u, PH_R * u, PH_B * u,
                new int[]{0xFF4A505A, 0xFF22262C, 0xFF16181C}, new float[]{0, 0.45f, 1}, Shader.TileMode.CLAMP));
        rrect(c, PH_L, PH_T, PH_R, PH_B, 4);
        // 화면
        float sl = PH_L + 1.3f, stp = PH_T + 1.5f, sr = PH_R - 1.3f, sb = PH_B - 1.5f;
        p.setShader(new LinearGradient(sl * u, stp * u, sr * u, sb * u,
                new int[]{0xFF5B8DEF, 0xFF6E6AF0, 0xFF9A5CE6}, null, Shader.TileMode.CLAMP));
        rrect(c, sl, stp, sr, sb, 2.8f);
        // 화면 내용
        if (step == 2) {
            float k = clamp01((prog - 0.05f) / 0.15f);
            if (prog < 0.42f) {
                // USB 허용 창
                solid(Color.argb((int) (235 * k), 255, 255, 255));
                rrect(c, sl + 1.6f, 19, sr - 1.6f, 33, 1.6f);
                text(c, "USB 연결 허용?", (sl + sr) / 2, 23.5f, 2.1f, 0xFF1C1F24, true);
                text(c, "M4030 OTG 인쇄", (sl + sr) / 2, 26.6f, 1.7f, 0xFF5B6270, false);
                boolean press = prog > 0.3f;
                solid(press ? 0xFF0D47A1 : 0xFF1565C0);
                rrect(c, (sl + sr) / 2 - 4.5f, 28.2f, (sl + sr) / 2 + 4.5f, 31.4f, 1.6f);
                text(c, "확인", (sl + sr) / 2, 30.5f, 1.9f, Color.WHITE, true);
                if (prog > 0.22f) {   // 손가락 탭 표시
                    float tk = clamp01((prog - 0.22f) / 0.1f);
                    solid(Color.argb((int) (120 * tk), 255, 255, 255));
                    c.drawCircle(((sl + sr) / 2 + 2) * u, 31.2f * u, (2.6f - tk * 0.8f) * u, p);
                }
            } else {
                float k2 = ease(clamp01((prog - 0.42f) / 0.18f));
                solid(0xFF2E7D32);
                c.drawCircle((sl + sr) / 2 * u, 24 * u, 4.2f * k2 * u, p);
                st.setColor(Color.WHITE);
                st.setStrokeWidth(0.9f * u);
                if (k2 > 0.5f) {
                    path.reset();
                    float cx = (sl + sr) / 2;
                    path.moveTo((cx - 1.8f) * u, 24 * u);
                    path.lineTo((cx - 0.5f) * u, 25.4f * u);
                    path.lineTo((cx + 2) * u, 22.4f * u);
                    c.drawPath(path, st);
                }
                text(c, "연결됨", (sl + sr) / 2, 32, 2.4f * k2 + 0.01f, Color.WHITE, true);
            }
        } else {
            // 잠금화면 시계
            text(c, "09:41", (sl + sr) / 2, 15, 4.2f, 0xE6FFFFFF, true);
        }
        // 유리 반사
        solid(0x1FFFFFFF);
        poly(c, sl, stp, sl + 11, stp, sl, stp + 19);
        // 카메라
        solid(0xFF0A0A0A);
        c.drawCircle((PH_L + PH_R) / 2 * u, (PH_T + 3) * u, 0.75f * u, p);
        // 측면 버튼
        solid(0xFF2A2E34);
        rrect(c, PH_R + PH_DX - 0.2f, 13, PH_R + PH_DX + 0.5f, 19, 0.3f);
        // 아래쪽 충전 단자 (USB-C)
        solid(0xFF000000);
        rrect(c, PORT_X - 2, PH_B + 0.15f, PORT_X + 2, PH_B + PH_DY - 0.1f, 0.5f);
    }

    /** OTG 젠더: 위쪽 USB-C 수 단자 + 아래쪽 USB-A 암 단자 본체 */
    private void drawAdapter(Canvas c, float x, float bodyT, float alpha) {
        int a = (int) (255 * alpha);
        c.saveLayerAlpha(0, 0, getWidth(), getHeight(), a);
        // USB-C 단자 (금속)
        hgrad(x - C_W / 2, x + C_W / 2, new int[]{0xFF7D848C, 0xFFF4F6F8, 0xFFB2B9C1, 0xFF6B727A}, new float[]{0, 0.4f, 0.7f, 1});
        rrect(c, x - C_W / 2, bodyT - C_H, x + C_W / 2, bodyT + 0.5f, 1.0f);
        // 본체 옆면 (두께)
        solid(0xFF262D36);
        rrect(c, x - BODY_W / 2 + 1.0f, bodyT + 0.6f, x + BODY_W / 2 + 1.0f, bodyT + BODY_H + 0.6f, 1.5f);
        // 본체 (알루미늄)
        hgrad(x - BODY_W / 2, x + BODY_W / 2, new int[]{0xFF3C4654, 0xFF8E9BAD, 0xFF5D6979, 0xFF333B46},
                new float[]{0, 0.32f, 0.7f, 1});
        rrect(c, x - BODY_W / 2, bodyT, x + BODY_W / 2, bodyT + BODY_H, 1.5f);
        // 윗면 하이라이트
        solid(0x40FFFFFF);
        rrect(c, x - BODY_W / 2 + 0.6f, bodyT + 0.4f, x + BODY_W / 2 - 0.6f, bodyT + 1.0f, 0.3f);
        // 각인
        text(c, "OTG", x, bodyT + 4.3f, 2.0f, 0xCCDCE4EE, true);
        solid(0x99DCE4EE);
        c.drawCircle(x * u, (bodyT + 5.9f) * u, 0.35f * u, p);
        // 아래 USB-A 구멍 (금속 테두리 + 검은 내부 + 파란 혀)
        hgrad(x - 3.1f, x + 3.1f, new int[]{0xFF8A9199, 0xFFE9ECEF, 0xFF8A9199}, null);
        rrect(c, x - 3.1f, bodyT + BODY_H - 1.7f, x + 3.1f, bodyT + BODY_H, 0.3f);
        solid(0xFF0B0D10);
        rrect(c, x - 2.7f, bodyT + BODY_H - 1.4f, x + 2.7f, bodyT + BODY_H - 0.25f, 0.2f);
        solid(0xFF1E63D6);
        rrect(c, x - 2.1f, bodyT + BODY_H - 1.25f, x + 2.1f, bodyT + BODY_H - 0.8f, 0.15f);
        c.restore();
    }

    /** 프린터 케이블 끝의 USB-A 수 단자 */
    private void drawUsbA(Canvas c, float x, float shellT) {
        // 금속부
        hgrad(x - SHELL_W / 2, x + SHELL_W / 2, new int[]{0xFF80878F, 0xFFF1F3F5, 0xFFA8AFB7, 0xFF70777F}, new float[]{0, 0.38f, 0.72f, 1});
        rrect(c, x - SHELL_W / 2, shellT, x + SHELL_W / 2, shellT + SHELL_H + 0.5f, 0.35f);
        solid(0xFF3A3F45);
        rrect(c, x - 1.9f, shellT + 1.2f, x - 0.8f, shellT + 2.1f, 0.15f);
        rrect(c, x + 0.8f, shellT + 1.2f, x + 1.9f, shellT + 2.1f, 0.15f);
        // 손잡이 옆면
        float gT = shellT + SHELL_H;
        solid(0xFF0A0A0A);
        rrect(c, x - GRIP_W / 2 + 0.9f, gT + 0.5f, x + GRIP_W / 2 + 0.9f, gT + GRIP_H + 0.5f, 1.6f);
        // 손잡이 (검은 플라스틱)
        hgrad(x - GRIP_W / 2, x + GRIP_W / 2, new int[]{0xFF161616, 0xFF474747, 0xFF262626, 0xFF121212}, new float[]{0, 0.35f, 0.7f, 1});
        rrect(c, x - GRIP_W / 2, gT, x + GRIP_W / 2, gT + GRIP_H, 1.6f);
        // USB 로고 + 미끄럼 방지 홈
        st.setColor(0xFF6B6B6B);
        st.setStrokeWidth(0.3f * u);
        c.drawLine(x * u, (gT + 1.4f) * u, x * u, (gT + 3.4f) * u, st);
        c.drawLine((x - 0.9f) * u, (gT + 2.2f) * u, (x + 0.9f) * u, (gT + 2.2f) * u, st);
        for (int i = 0; i < 3; i++) {
            float yy = gT + 4.6f + i * 0.9f;
            c.drawLine((x - 2.2f) * u, yy * u, (x + 2.2f) * u, yy * u, st);
        }
        // 케이블 보호 꼬리
        solid(0xFF202020);
        poly(c, x - 1.7f, gT + GRIP_H - 0.2f, x + 1.7f, gT + GRIP_H - 0.2f, x + 1.1f, gT + GRIP_H + 2.6f, x - 1.1f, gT + GRIP_H + 2.6f);
    }

    private void drawCable(Canvas c, float x, float y) {
        path.reset();
        path.moveTo(x * u, y * u);
        path.cubicTo(x * u, 79 * u, 50 * u, 80 * u, 60 * u, 58 * u);   // 바닥을 지나 프린터 뒤쪽으로
        st.setColor(0xFF242424);
        st.setStrokeWidth(2.1f * u);
        c.drawPath(path, st);
        st.setColor(0xFF555555);
        st.setStrokeWidth(0.5f * u);
        c.save();
        c.translate(-0.45f * u, -0.45f * u);
        c.drawPath(path, st);
        c.restore();
    }

    /** 앞에서 비스듬히 본 레이저 프린터 */
    private void drawPrinter(Canvas c, float paperOut, boolean on, float pulse) {
        float L = 54, T = 30, R = 88, B = 62, D = 7;   // D = 안쪽 깊이 (오른쪽 위로)
        // 오른쪽 옆면
        p.setShader(new LinearGradient(R * u, 0, (R + D) * u, 0, 0xFFB4BCC6, 0xFF98A1AD, Shader.TileMode.CLAMP));
        poly(c, R, T, R + D, T - D, R + D, B - D, R, B);
        // 윗면
        p.setShader(new LinearGradient(0, (T - D) * u, 0, T * u, 0xFFE6EAF0, 0xFFFAFBFD, Shader.TileMode.CLAMP));
        poly(c, L, T, L + D, T - D, R + D, T - D, R, T);
        // 출력 받침 홈
        p.setShader(new LinearGradient(0, (T - D + 1.5f) * u, 0, (T - 1) * u, 0xFF2C3036, 0xFF50565F, Shader.TileMode.CLAMP));
        poly(c, L + 5.5f, T - 1.2f, L + 5.5f + 4.6f, T - 5.8f, R - 4.5f + 4.6f, T - 5.8f, R - 4.5f, T - 1.2f);
        // 나오는 종이
        if (paperOut > 0) {
            float e = ease(paperOut);
            float back = 4.6f, front = lerp(4.4f, 0.8f, e);
            float pl = L + 7.5f, pr = R - 6.5f;
            solid(0xFFFFFFFF);
            poly(c, pl + front, T - 1.2f - front + 0.4f, pl + back, T - 5.8f, pr + back, T - 5.8f, pr + front, T - 1.2f - front + 0.4f);
            st.setColor(0xFFB8BEC6);
            st.setStrokeWidth(0.25f * u);
            for (int i = 0; i < 3; i++) {
                float k = 0.25f + i * 0.2f;
                if (k > e * 0.9f) break;
                float yy = T - 5.8f + (4.6f - front) * k + 0.6f;
                float off = back - (back - front) * k;
                c.drawLine((pl + off + 2) * u, yy * u, (pr + off - 5 - i * 3) * u, yy * u, st);
            }
        }
        // 앞면
        vgrad(T, B, new int[]{0xFFF5F7FA, 0xFFDCE1E7, 0xFFCDD3DB}, new float[]{0, 0.6f, 1});
        poly(c, L, T, R, T, R, B, L, B);
        // 모서리선
        st.setColor(0xFF9AA3AE);
        st.setStrokeWidth(0.25f * u);
        c.drawLine(L * u, T * u, R * u, T * u, st);
        c.drawLine(R * u, T * u, (R + D) * u, (T - D) * u, st);
        c.drawLine(R * u, T * u, R * u, B * u, st);
        // 앞 덮개 이음선, 용지함
        st.setColor(0xFFB3BBC5);
        c.drawLine((L + 1) * u, (T + 13) * u, (R - 1) * u, (T + 13) * u, st);
        c.drawLine((L + 1) * u, (B - 8) * u, (R - 1) * u, (B - 8) * u, st);
        solid(0xFFAEB6C0);
        rrect(c, (L + R) / 2 - 6, B - 5.2f, (L + R) / 2 + 6, B - 3.4f, 0.9f);
        // 조작부
        solid(0xFF2B3036);
        rrect(c, R - 12, T + 2.5f, R - 2, T + 8.5f, 1);
        solid(on ? 0xFF7FD36B : 0xFF55606B);
        rrect(c, R - 11, T + 3.5f, R - 5.5f, T + 6.2f, 0.4f);
        if (on) {
            st.setColor(0xFF2E5A24);
            st.setStrokeWidth(0.3f * u);
            c.drawLine((R - 10.4f) * u, (T + 4.4f) * u, (R - 6.3f) * u, (T + 4.4f) * u, st);
            c.drawLine((R - 10.4f) * u, (T + 5.3f) * u, (R - 7.8f) * u, (T + 5.3f) * u, st);
        }
        solid(on && pulse > 0.35f ? 0xFF35D36B : 0xFF6B7682);
        c.drawCircle((R - 3.5f) * u, (T + 4.8f) * u, 0.8f * u, p);
        if (on && pulse > 0.35f) {
            p.setShader(new RadialGradient((R - 3.5f) * u, (T + 4.8f) * u, 2.4f * u, 0x6635D36B, 0, Shader.TileMode.CLAMP));
            c.drawCircle((R - 3.5f) * u, (T + 4.8f) * u, 2.4f * u, p);
        }
        // 이름
        text(c, "M4030ND", L + 7.5f, T + 5.6f, 2.0f, 0xFF7A8490, true);
    }

    /** 목표 위치를 점선으로 표시 */
    private void ghost(Canvas c, float x, float bodyT, float pulse) {
        Paint d = new Paint(Paint.ANTI_ALIAS_FLAG);
        d.setStyle(Paint.Style.STROKE);
        d.setStrokeWidth(0.35f * u);
        d.setColor(Color.argb((int) (110 + 80 * pulse), 21, 101, 192));
        d.setPathEffect(new DashPathEffect(new float[]{1.0f * u, 0.8f * u}, 0));
        r.set((x - BODY_W / 2) * u, bodyT * u, (x + BODY_W / 2) * u, (bodyT + BODY_H) * u);
        c.drawRoundRect(r, 1.5f * u, 1.5f * u, d);
    }

    private void ring(Canvas c, float x, float y, float pulse) {
        st.setColor(Color.argb((int) (80 + 140 * (1 - pulse)), 229, 81, 0));
        st.setStrokeWidth(0.6f * u);
        c.drawCircle(x * u, y * u, (3 + 2.2f * pulse) * u, st);
    }

    /** 말풍선 이름표 + 지시선 */
    private void tag(Canvas c, String s, float x, float y, float px, float py) {
        st.setColor(0xFF5B6270);
        st.setStrokeWidth(0.25f * u);
        c.drawLine(px * u, py * u, (x - 1) * u, py * u, st);
        tx.setTextSize(2.6f * u);
        tx.setTypeface(Typeface.DEFAULT_BOLD);
        float w = tx.measureText(s) / u + 3;
        solid(0xFFFFFFFF);
        rrect(c, x - 1, py - 2.2f, x - 1 + w, py + 2.2f, 2.2f);
        st.setColor(0xFFD3D9E1);
        r.set((x - 1) * u, (py - 2.2f) * u, (x - 1 + w) * u, (py + 2.2f) * u);
        c.drawRoundRect(r, 2.2f * u, 2.2f * u, st);
        tx.setTextAlign(Paint.Align.LEFT);
        text(c, s, x + 0.5f, py + 0.9f, 2.6f, 0xFF1C1F24, true);
        tx.setTextAlign(Paint.Align.CENTER);
    }
}
