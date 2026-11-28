package com.otgprint.m4030;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;

/**
 * 연결 방법 애니메이션 (반복)
 * 1) 프린터 케이블(USB-A) 끝에 OTG 젠더 끼우기
 * 2) 젠더의 USB-C 쪽을 휴대폰에 꽂기
 * 3) USB 연결 허용 → 연결됨 → 인쇄
 * 오른쪽 위 돋보기에서 꽂히는 부분을 확대해서 보여 준다.
 */
public class ConnectGuideView extends GuideView {
    private static final String[][] CAPTIONS = {
            {"케이블 끝에 OTG 젠더 끼우기", "프린터에 연결된 USB 케이블의 네모난 단자에 젠더를 끼워요"},
            {"휴대폰에 꽂기", "젠더의 작은 단자(USB-C)를 휴대폰 충전 단자에 꽂아요"},
            {"USB 연결 허용", "'USB 연결 허용' 창에서 확인을 누르면 준비 끝!"},
    };

    // 휴대폰
    private static final float PH_L = 9, PH_T = 4, PH_R = 35, PH_B = 52;
    private static final float PH_D = (PH_R - PH_L) * 0.08f;
    private static final float PORT_X = (PH_L + PH_R) / 2 + PH_D / 2;
    private static final float PHONE_BODY_T = PH_B + PH_D * 0.55f;
    // 젠더 / USB-A
    private static final float C_W = 3.2f, C_H = 2.8f, BODY_W = 7.4f, BODY_H = 8f;
    private static final float SHELL_W = 5.6f, SHELL_H = 5f, GRIP_W = 6.8f, GRIP_H = 7.5f, INSERT = 4.2f;
    private static final float REST_X = 45, REST_SHELL_T = 57;
    // 프린터
    private static final float PR_L = 56, PR_T = 41, PR_R = 88, PR_B = 67, PR_D = 6;
    // 돋보기
    private static final float MG_X = 79, MG_Y = 17, MG_R = 12.5f, MG_K = 2.4f;

    private final Paint dash = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clip = new Path();

    public ConnectGuideView(Context c) {
        super(c);
        dash.setStyle(Paint.Style.STROKE);
    }

    @Override protected int steps() { return 3; }
    @Override protected long stepMs() { return 3600; }
    @Override protected float heightRatio() { return 0.98f; }
    @Override protected String[] caption(int step) { return CAPTIONS[step]; }

    /** 단계별 위치 */
    private static final class Pose {
        float ax, bodyT, shellT, genderY, genderA, wobble, insertFlash, flashX, flashY;
        int status;   // 0 미연결, 1 권한 필요, 2 연결됨
    }

    private Pose pose(int step, float prog) {
        Pose o = new Pose();
        float restBodyT = REST_SHELL_T + INSERT - BODY_H;
        float m = ease(seg(prog, 0.1f, 0.62f));
        if (step == 0) {
            o.ax = REST_X;
            o.shellT = REST_SHELL_T;
            o.bodyT = lerp(restBodyT - 13, restBodyT, easeOut(seg(prog, 0.12f, 0.6f)));
            o.genderY = o.bodyT;
            o.genderA = seg(prog, 0.05f, 0.25f);
            o.insertFlash = seg(prog, 0.6f, 0.85f);
            o.flashX = REST_X;
            o.flashY = REST_SHELL_T + 0.5f;
            o.status = 0;
        } else if (step == 1) {
            float a = ease(seg(m, 0, 0.62f)), b = easeOut(seg(m, 0.62f, 1));
            o.ax = lerp(REST_X, PORT_X, a);
            float lineUp = PHONE_BODY_T + 4.5f;
            o.bodyT = b > 0 ? lerp(lineUp, PHONE_BODY_T, b) : lerp(restBodyT, lineUp, a) - (float) Math.sin(Math.PI * a) * 2.5f;
            o.shellT = o.bodyT + BODY_H - INSERT;
            o.genderY = o.bodyT;
            o.genderA = 1;
            o.wobble = (float) Math.sin(Math.PI * a) * 3f;
            o.insertFlash = seg(prog, 0.62f, 0.85f);
            o.flashX = PORT_X;
            o.flashY = PHONE_BODY_T;
            o.status = prog > 0.66f ? 1 : 0;
        } else {
            o.ax = PORT_X;
            o.bodyT = PHONE_BODY_T;
            o.shellT = o.bodyT + BODY_H - INSERT;
            o.genderY = o.bodyT;
            o.genderA = 1;
            o.status = prog > 0.42f ? 2 : 1;
        }
        return o;
    }

    @Override
    protected void drawScene(Canvas c, int step, float prog, long now) {
        float pulse = (float) (0.5 + 0.5 * Math.sin(now / 170.0));
        Pose o = pose(step, prog);

        shadow(c, o.ax + 1, o.shellT + SHELL_H + GRIP_H + 4, 6, 1, 50);
        drawCable(c, o.ax, o.shellT + SHELL_H + GRIP_H + 2.5f, o.wobble);
        printer(c, PR_L, PR_T, PR_R, PR_B, PR_D, step == 2 ? seg(prog, 0.55f, 0.95f) : 0, step == 2 && prog > 0.45f, pulse);

        // 목표 위치 안내
        float restBodyT = REST_SHELL_T + INSERT - BODY_H;
        if (step == 0 && prog < 0.58f) {
            ghost(c, REST_X, restBodyT, pulse);
            ring(c, REST_X, REST_SHELL_T + 0.5f, pulse);
        } else if (step == 1 && prog < 0.6f) {
            ghost(c, PORT_X, PHONE_BODY_T, pulse);
            ring(c, PORT_X, PH_B + PH_D * 0.3f, pulse);
        }

        drawParts(c, o, step, prog, now);
        burst(c, o.flashX, o.flashY, o.insertFlash);

        // 이름표
        if (step == 0 && prog > 0.15f) {
            tag(c, "OTG 젠더", o.ax + 12, o.genderY + 3.5f, o.ax + BODY_W / 2 + 0.6f);
            tag(c, "프린터 케이블", o.ax + 13.5f, o.shellT + SHELL_H + 4, o.ax + GRIP_W / 2 + 0.6f);
        } else if (step == 1 && prog > 0.66f) {
            tag(c, "딸깍!", PORT_X + 10, PHONE_BODY_T + 2.5f, PORT_X + BODY_W / 2 + 0.8f);
        }

        magnifier(c, o, step, prog, now);
    }

    /** 케이블·플러그·젠더·휴대폰 (돋보기 안에서도 다시 그림) */
    private void drawParts(Canvas c, Pose o, int step, float prog, long now) {
        drawUsbA(c, o.ax, o.shellT);
        drawAdapter(c, o.ax, o.genderY, o.genderA);
        float[] s = phone(c, PH_L, PH_T, PH_R, PH_B);
        drawPhoneScreen(c, s, o, step, prog);
        phoneGlass(c, s);
        solid(0xFF000000);
        rrect(c, PORT_X - 2, PH_B + 0.15f, PORT_X + 2, PH_B + PH_D * 0.55f - 0.1f, 0.5f);
    }

    // ---------------- 휴대폰 화면: 이 앱의 모습 ----------------

    private void drawPhoneScreen(Canvas c, float[] s, Pose o, int step, float prog) {
        float l = s[0], t = s[1], rr = s[2], b = s[3], w = rr - l, cx = (l + rr) / 2;
        solid(0xFFF3F5F8);
        rrect(c, l, t, rr, b, 2.6f);
        solid(0xFFFFFFFF);
        rrect(c, l, t, rr, t + 11, 2.6f);
        text(c, "OTG 인쇄", l + 2, t + 5.2f, 2.3f, 0xFF1C1F24, true, Paint.Align.LEFT);
        int col = o.status == 0 ? 0xFFC62828 : o.status == 1 ? 0xFFB26A00 : 0xFF2E7D32;
        int bg = o.status == 0 ? 0xFFFDECEC : o.status == 1 ? 0xFFFFF4E0 : 0xFFE8F5E9;
        String st = o.status == 0 ? "미연결" : o.status == 1 ? "권한 필요" : "연결됨";
        float cw = textW(st, 1.7f, true) + 4.6f;
        solid(bg);
        rrect(c, l + 2, t + 6.8f, l + 2 + cw, t + 9.6f, 1.4f);
        solid(col);
        circle(c, l + 3.4f, t + 8.2f, 0.55f);
        text(c, st, l + 4.4f, t + 8.85f, 1.7f, col, true, Paint.Align.LEFT);
        solid(0xFF1565C0);
        rrect(c, rr - 8.2f, t + 6.8f, rr - 1.6f, t + 9.6f, 1.4f);
        text(c, "옵션", rr - 4.9f, t + 8.85f, 1.6f, Color.WHITE, true, Paint.Align.CENTER);
        float dl = l + 3, dr = rr - 3, dt = t + 13.5f, db = b - 4;
        solid(0x14000000);
        rrect(c, dl + 0.4f, dt + 0.6f, dr + 0.4f, db + 0.6f, 0.6f);
        solid(0xFFFFFFFF);
        rrect(c, dl, dt, dr, db, 0.6f);
        solid(0xFF1C1F24);
        rrect(c, dl + 2, dt + 2.2f, dl + (dr - dl) * 0.55f, dt + 3.4f, 0.3f);
        for (int i = 0; i < 9; i++) {
            float yy = dt + 5.6f + i * 2.6f;
            if (yy > db - 2) break;
            solid(0xFFD5DAE1);
            rrect(c, dl + 2, yy, dr - 2 - (i % 3) * 3, yy + 0.8f, 0.3f);
        }
        if (step != 2) return;
        // 3단계: USB 허용 창 → 확인 탭 → 연결됨 알림
        float k = seg(prog, 0.04f, 0.14f), gone = seg(prog, 0.4f, 0.48f);
        float a = k * (1 - gone);
        if (a > 0) {
            solid(alpha(0x66000000, a));
            rrect(c, l, t, rr, b, 2.6f);
            float pop = 0.9f + 0.1f * easeBack(k);
            float dw = w * 0.86f * pop, dh = 15 * pop, my = (t + b) / 2;
            solid(alpha(0xFFFFFFFF, a));
            rrect(c, cx - dw / 2, my - dh / 2, cx + dw / 2, my + dh / 2, 1.8f);
            text(c, "USB 연결 허용?", cx, my - dh / 2 + 4.2f, 2.1f, alpha(0xFF1C1F24, a), true, Paint.Align.CENTER);
            text(c, "OTG 인쇄가 프린터에", cx, my - dh / 2 + 7.2f, 1.6f, alpha(0xFF5B6270, a), false, Paint.Align.CENTER);
            text(c, "접근하도록 허용할까요?", cx, my - dh / 2 + 9.2f, 1.6f, alpha(0xFF5B6270, a), false, Paint.Align.CENTER);
            boolean press = prog > 0.3f;
            solid(alpha(press ? 0xFF0D47A1 : 0xFF1565C0, a));
            rrect(c, cx + 0.5f, my + dh / 2 - 4.2f, cx + dw / 2 - 1.6f, my + dh / 2 - 1.4f, 1.4f);
            text(c, "확인", cx + (dw / 2 - 1.1f) / 2 + 0.5f, my + dh / 2 - 2.2f, 1.7f, alpha(Color.WHITE, a), true, Paint.Align.CENTER);
            text(c, "취소", cx - dw / 4, my + dh / 2 - 2.2f, 1.7f, alpha(0xFF5B6270, a), true, Paint.Align.CENTER);
            float fa = seg(prog, 0.14f, 0.2f) * (1 - seg(prog, 0.42f, 0.48f));
            float mv = ease(seg(prog, 0.14f, 0.27f));
            finger(c, lerp(cx + 9, cx + dw / 4 + 1, mv), lerp(b + 4, my + dh / 2 - 2.6f, mv), seg(prog, 0.28f, 0.42f), fa);
        }
        float tk = seg(prog, 0.46f, 0.56f) * (1 - seg(prog, 0.9f, 0.98f));
        if (tk > 0) {
            float y0 = lerp(b + 2, b - 7.5f, easeBack(seg(prog, 0.46f, 0.56f)));
            solid(alpha(0xEE1C1F24, tk));
            rrect(c, l + 2, y0, rr - 2, y0 + 4.6f, 2.3f);
            solid(alpha(0xFF35D36B, tk));
            circle(c, l + 4.4f, y0 + 2.3f, 1.1f);
            text(c, "✓", l + 4.4f, y0 + 3.0f, 1.6f, alpha(Color.WHITE, tk), true, Paint.Align.CENTER);
            text(c, "프린터 연결됨", l + 6.4f, y0 + 3.0f, 1.8f, alpha(Color.WHITE, tk), true, Paint.Align.LEFT);
        }
    }

    // ---------------- 부품 ----------------

    private void drawAdapter(Canvas c, float x, float bodyT, float alpha) {
        if (alpha <= 0) return;
        c.saveLayerAlpha(0, 0, getWidth(), getHeight(), (int) (255 * alpha));
        hgrad(x - C_W / 2, x + C_W / 2, new int[]{0xFF7D848C, 0xFFF4F6F8, 0xFFB2B9C1, 0xFF6B727A}, new float[]{0, 0.4f, 0.7f, 1});
        rrect(c, x - C_W / 2, bodyT - C_H, x + C_W / 2, bodyT + 0.5f, 1.0f);
        line(c, x - C_W / 2 + 0.5f, bodyT - C_H + 0.9f, x + C_W / 2 - 0.5f, bodyT - C_H + 0.9f, 0x55000000, 0.18f);
        solid(0xFF262D36);
        rrect(c, x - BODY_W / 2 + 1.0f, bodyT + 0.6f, x + BODY_W / 2 + 1.0f, bodyT + BODY_H + 0.6f, 1.5f);
        hgrad(x - BODY_W / 2, x + BODY_W / 2, new int[]{0xFF3C4654, 0xFF8E9BAD, 0xFF5D6979, 0xFF333B46}, new float[]{0, 0.32f, 0.7f, 1});
        rrect(c, x - BODY_W / 2, bodyT, x + BODY_W / 2, bodyT + BODY_H, 1.5f);
        solid(0x40FFFFFF);
        rrect(c, x - BODY_W / 2 + 0.6f, bodyT + 0.4f, x + BODY_W / 2 - 0.6f, bodyT + 1.0f, 0.3f);
        text(c, "OTG", x, bodyT + 4.3f, 2.0f, 0xCCDCE4EE, true, Paint.Align.CENTER);
        solid(0x99DCE4EE);
        circle(c, x, bodyT + 5.9f, 0.35f);
        hgrad(x - 3.1f, x + 3.1f, new int[]{0xFF8A9199, 0xFFE9ECEF, 0xFF8A9199}, null);
        rrect(c, x - 3.1f, bodyT + BODY_H - 1.7f, x + 3.1f, bodyT + BODY_H, 0.3f);
        solid(0xFF0B0D10);
        rrect(c, x - 2.7f, bodyT + BODY_H - 1.4f, x + 2.7f, bodyT + BODY_H - 0.25f, 0.2f);
        solid(0xFF1E63D6);
        rrect(c, x - 2.1f, bodyT + BODY_H - 1.25f, x + 2.1f, bodyT + BODY_H - 0.8f, 0.15f);
        c.restore();
    }

    private void drawUsbA(Canvas c, float x, float shellT) {
        hgrad(x - SHELL_W / 2, x + SHELL_W / 2, new int[]{0xFF80878F, 0xFFF1F3F5, 0xFFA8AFB7, 0xFF70777F}, new float[]{0, 0.38f, 0.72f, 1});
        rrect(c, x - SHELL_W / 2, shellT, x + SHELL_W / 2, shellT + SHELL_H + 0.5f, 0.35f);
        solid(0xFF3A3F45);
        rrect(c, x - 1.9f, shellT + 1.2f, x - 0.8f, shellT + 2.1f, 0.15f);
        rrect(c, x + 0.8f, shellT + 1.2f, x + 1.9f, shellT + 2.1f, 0.15f);
        float gT = shellT + SHELL_H;
        solid(0xFF0A0A0A);
        rrect(c, x - GRIP_W / 2 + 0.9f, gT + 0.5f, x + GRIP_W / 2 + 0.9f, gT + GRIP_H + 0.5f, 1.6f);
        hgrad(x - GRIP_W / 2, x + GRIP_W / 2, new int[]{0xFF161616, 0xFF474747, 0xFF262626, 0xFF121212}, new float[]{0, 0.35f, 0.7f, 1});
        rrect(c, x - GRIP_W / 2, gT, x + GRIP_W / 2, gT + GRIP_H, 1.6f);
        line(c, x, gT + 1.4f, x, gT + 3.4f, 0xFF6B6B6B, 0.3f);
        line(c, x - 0.9f, gT + 2.2f, x + 0.9f, gT + 2.2f, 0xFF6B6B6B, 0.3f);
        for (int i = 0; i < 3; i++) line(c, x - 2.2f, gT + 4.6f + i * 0.9f, x + 2.2f, gT + 4.6f + i * 0.9f, 0xFF4A4A4A, 0.3f);
        solid(0xFF202020);
        poly(c, x - 1.7f, gT + GRIP_H - 0.2f, x + 1.7f, gT + GRIP_H - 0.2f, x + 1.1f, gT + GRIP_H + 2.6f, x - 1.1f, gT + GRIP_H + 2.6f);
    }

    private void drawCable(Canvas c, float x, float y, float wobble) {
        path.reset();
        path.moveTo(x * u, y * u);
        path.cubicTo(x * u, (78 + wobble) * u, (50 - wobble) * u, (80 + wobble * 0.5f) * u, 61 * u, 60 * u);
        st.setColor(0xFF242424);
        st.setStrokeWidth(2.1f * u);
        c.drawPath(path, st);
        st.setColor(0xFF5A5A5A);
        st.setStrokeWidth(0.5f * u);
        c.save();
        c.translate(-0.45f * u, -0.45f * u);
        c.drawPath(path, st);
        c.restore();
    }

    private void ghost(Canvas c, float x, float bodyT, float pulse) {
        dash.setStrokeWidth(0.35f * u);
        dash.setColor(Color.argb((int) (110 + 80 * pulse), 21, 101, 192));
        dash.setPathEffect(new DashPathEffect(new float[]{1.0f * u, 0.8f * u}, 0));
        r.set((x - BODY_W / 2) * u, bodyT * u, (x + BODY_W / 2) * u, (bodyT + BODY_H) * u);
        c.drawRoundRect(r, 1.5f * u, 1.5f * u, dash);
    }

    private void ring(Canvas c, float x, float y, float pulse) {
        st.setColor(Color.argb((int) (80 + 140 * (1 - pulse)), 229, 81, 0));
        st.setStrokeWidth(0.6f * u);
        c.drawCircle(x * u, y * u, (3 + 2.2f * pulse) * u, st);
    }

    /** 꽂히는 순간 반짝임 */
    private void burst(Canvas c, float x, float y, float k) {
        if (k <= 0 || k >= 1) return;
        float e = easeOut(k), a = 1 - k;
        glow(c, x, y, 3 + 6 * e, alpha(0x88FFD54F, a));
        for (int i = 0; i < 8; i++) {
            double ang = Math.PI * 2 * i / 8 + 0.3;
            float r1 = 2.5f + 3 * e, r2 = r1 + 2.2f * (1 - e * 0.5f);
            line(c, x + (float) Math.cos(ang) * r1, y + (float) Math.sin(ang) * r1,
                    x + (float) Math.cos(ang) * r2, y + (float) Math.sin(ang) * r2, alpha(0xFFFFB300, a), 0.45f);
        }
    }

    /** 오른쪽 위 돋보기: 꽂히는 곳을 크게 */
    private void magnifier(Canvas c, Pose o, int step, float prog, long now) {
        float fx, fy;
        if (step == 0) { fx = REST_X; fy = REST_SHELL_T + 1.6f; }
        else if (step == 1) { fx = o.ax; fy = o.bodyT - 0.5f; }
        else { fx = PORT_X; fy = PHONE_BODY_T - 0.3f; }
        float appear = step == 2 ? 1 - seg(prog, 0.05f, 0.2f) : (step == 1 ? 1 : seg(prog, 0.02f, 0.14f));
        if (appear <= 0) return;
        float R = MG_R * (0.85f + 0.15f * easeBack(appear));

        dash.setStrokeWidth(0.3f * u);
        dash.setColor(alpha(0x991565C0, appear));
        dash.setPathEffect(new DashPathEffect(new float[]{0.8f * u, 0.7f * u}, 0));
        double ang = Math.atan2(fy - MG_Y, fx - MG_X);
        c.drawLine(fx * u, fy * u, (MG_X + (float) Math.cos(ang) * R) * u, (MG_Y + (float) Math.sin(ang) * R) * u, dash);
        st.setColor(alpha(0xFF1565C0, appear));
        st.setStrokeWidth(0.4f * u);
        c.drawCircle(fx * u, fy * u, (MG_R / MG_K) * u, st);

        shadow(c, MG_X + 0.6f, MG_Y + 1.2f, R + 1.2f, R + 1.2f, (int) (60 * appear));
        c.saveLayerAlpha(0, 0, getWidth(), getHeight(), (int) (255 * appear));
        clip.reset();
        clip.addCircle(MG_X * u, MG_Y * u, R * u, Path.Direction.CW);
        c.save();
        c.clipPath(clip);
        p.setShader(new LinearGradient(0, (MG_Y - R) * u, 0, (MG_Y + R) * u, 0xFFFDFEFF, 0xFFE3E9F2, Shader.TileMode.CLAMP));
        circle(c, MG_X, MG_Y, R);
        c.translate(MG_X * u, MG_Y * u);
        c.scale(MG_K, MG_K);
        c.translate(-fx * u, -fy * u);
        drawCable(c, o.ax, o.shellT + SHELL_H + GRIP_H + 2.5f, o.wobble);
        drawParts(c, o, step, prog, now);
        burst(c, o.flashX, o.flashY, o.insertFlash);
        c.restore();
        st.setColor(0xFFFFFFFF);
        st.setStrokeWidth(1.4f * u);
        c.drawCircle(MG_X * u, MG_Y * u, R * u, st);
        st.setColor(0xFF1565C0);
        st.setStrokeWidth(0.45f * u);
        c.drawCircle(MG_X * u, MG_Y * u, (R + 0.7f) * u, st);
        st.setColor(0x66FFFFFF);
        st.setStrokeWidth(0.8f * u);
        r.set((MG_X - R + 2) * u, (MG_Y - R + 2) * u, (MG_X + R - 2) * u, (MG_Y + R - 2) * u);
        c.drawArc(r, 200, 60, false, st);
        float lw = textW("확대", 2.1f, true) + 3;
        solid(0xFF1565C0);
        rrect(c, MG_X - lw / 2, MG_Y + R - 1.2f, MG_X + lw / 2, MG_Y + R + 2.4f, 1.8f);
        text(c, "확대", MG_X, MG_Y + R + 1.6f, 2.1f, Color.WHITE, true, Paint.Align.CENTER);
        c.restore();
    }
}
