package com.otgprint.m4030;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;

/**
 * 다른 앱(한컴오피스·Word·Excel 등)에서 안드로이드 기본 인쇄로 이 프린터를 쓰는 방법 (반복)
 * 1) ⋮ 메뉴 열기  2) [인쇄]  3) 프린터 목록에서 'Samsung M4030ND (OTG)'  4) 인쇄 버튼 → 출력
 */
public class OfficePrintGuideView extends GuideView {
    private static final String[][] CAPTIONS = {
            {"문서 앱에서 ︙ 메뉴 열기", "한컴오피스 · Word · Excel · PPT 등 어떤 앱이든 괜찮아요"},
            {"메뉴에서 [인쇄] 누르기", "앱에 따라 [공유] 또는 [내보내기] 안에 있을 수 있어요"},
            {"프린터 고르기", "목록에서 'Samsung M4030ND (OTG)'를 선택해요"},
            {"인쇄 버튼 누르기", "용지·양면·부수를 고른 뒤 누르면 바로 출력돼요"},
    };
    private static final float PH_L = 8, PH_T = 3, PH_R = 44, PH_B = 73;
    private static final float PR_L = 60, PR_T = 46, PR_R = 90, PR_B = 70, PR_D = 6;

    private final Paint dash = new Paint(Paint.ANTI_ALIAS_FLAG);
    /** 인쇄 버튼 위치 (종이비행기 출발점) */
    private static final float PX0 = 39.6f, PY0 = 10.3f;

    public OfficePrintGuideView(Context c) {
        super(c);
        dash.setStyle(Paint.Style.STROKE);
    }

    @Override protected int steps() { return 4; }
    @Override protected long stepMs() { return 3400; }
    @Override protected float heightRatio() { return 0.98f; }
    @Override protected String[] caption(int step) { return CAPTIONS[step]; }

    @Override
    protected void drawScene(Canvas c, int step, float prog, long now) {
        float pulse = (float) (0.5 + 0.5 * Math.sin(now / 170.0));
        boolean printing = step == 3 && prog > 0.42f;

        // USB 연결 표시 (휴대폰 ↔ 프린터)
        dash.setStrokeWidth(0.5f * u);
        dash.setColor(0x661565C0);
        dash.setPathEffect(new DashPathEffect(new float[]{1.2f * u, 1f * u}, (now / 40f) % (2.2f * u)));
        path.reset();
        path.moveTo(47 * u, 66 * u);
        path.cubicTo(52 * u, 74 * u, 58 * u, 73 * u, 63 * u, 66 * u);
        c.drawPath(path, dash);
        solid(0xFFFFFFFF);
        rrect(c, 49.5f, 71.2f, 60.5f, 75.2f, 2);
        strokeRect(c, 49.5f, 71.2f, 60.5f, 75.2f, 2, 0x331565C0, 0.25f);
        text(c, "USB OTG", 55, 73.9f, 2.0f, 0xFF1565C0, true, Paint.Align.CENTER);

        printer(c, PR_L, PR_T, PR_R, PR_B, PR_D, step == 3 ? seg(prog, 0.55f, 0.95f) : 0, printing, pulse);

        float[] s = phone(c, PH_L, PH_T, PH_R, PH_B);
        c.save();
        r.set(s[0] * u, s[1] * u, s[2] * u, s[3] * u);
        c.clipRect(r);
        if (step <= 1) drawDocApp(c, s, step, prog);
        else drawPrintScreen(c, s, step, prog);
        c.restore();
        phoneGlass(c, s);

        // 종이비행기: 휴대폰 → 프린터
        if (step == 3) {
            float k = seg(prog, 0.3f, 0.62f);
            if (k > 0 && k < 1) {
                float e = ease(k);
                float x = lerp(PX0, 74, e), y = lerp(PY0, 34, e) - (float) Math.sin(Math.PI * e) * 12;
                for (int i = 1; i <= 6; i++) {          // 지나간 자리 점선
                    float ke = ease(Math.max(0, k - i * 0.03f));
                    float tx2 = lerp(PX0, 74, ke), ty2 = lerp(PY0, 34, ke) - (float) Math.sin(Math.PI * ke) * 12;
                    solid(alpha(0x66FF8A00, 1 - i / 7f));
                    circle(c, tx2, ty2, 0.45f);
                }
                plane(c, x, y, (float) Math.toDegrees(Math.atan2(
                        (lerp(PY0, 34, ease(Math.min(1, k + 0.02f))) - (float) Math.sin(Math.PI * ease(Math.min(1, k + 0.02f))) * 12) - y,
                        lerp(PX0, 74, ease(Math.min(1, k + 0.02f))) - x)), 1 - seg(k, 0.85f, 1));
            }
            if (prog > 0.6f) burstAt(c, 74, 34, seg(prog, 0.6f, 0.8f));
        }
    }

    // ---------------- 1~2단계: 문서 앱 ----------------

    private void drawDocApp(Canvas c, float[] s, int step, float prog) {
        float l = s[0], t = s[1], rr = s[2], b = s[3], cx = (l + rr) / 2;
        solid(0xFFF1F3F6);
        rrect(c, l, t, rr, b, 3);
        // 상태 표시줄 + 앱 바
        solid(0xFF00796B);
        rrect(c, l, t, rr, t + 10, 0);
        text(c, "12:30", l + 2, t + 2.4f, 1.5f, 0xCCFFFFFF, true, Paint.Align.LEFT);
        text(c, "보고서.hwp", l + 2.2f, t + 7.6f, 2.3f, Color.WHITE, true, Paint.Align.LEFT);
        float mx = rr - 2.6f, my = t + 6.8f;
        for (int i = -1; i <= 1; i++) { solid(Color.WHITE); circle(c, mx, my + i * 1.1f, 0.4f); }
        // 공유 아이콘
        solid(0xDDFFFFFF);
        circle(c, rr - 7.4f, t + 5.8f, 0.5f);
        circle(c, rr - 9.2f, t + 6.8f, 0.5f);
        circle(c, rr - 7.4f, t + 7.8f, 0.5f);
        line(c, rr - 7.4f, t + 5.8f, rr - 9.2f, t + 6.8f, 0xDDFFFFFF, 0.25f);
        line(c, rr - 7.4f, t + 7.8f, rr - 9.2f, t + 6.8f, 0xDDFFFFFF, 0.25f);
        // 문서
        float dl = l + 2.5f, dr = rr - 2.5f, dt = t + 12.5f, db = b - 3;
        solid(0x18000000);
        rrect(c, dl + 0.4f, dt + 0.6f, dr + 0.4f, db + 0.6f, 0.5f);
        solid(0xFFFFFFFF);
        rrect(c, dl, dt, dr, db, 0.5f);
        text(c, "2026 업무 보고서", cx, dt + 4.6f, 2.2f, 0xFF1C1F24, true, Paint.Align.CENTER);
        line(c, dl + 3, dt + 6.4f, dr - 3, dt + 6.4f, 0xFF00796B, 0.3f);
        for (int i = 0; i < 5; i++) {
            solid(0xFFD5DAE1);
            rrect(c, dl + 2.5f, dt + 9 + i * 2.4f, dr - 2.5f - (i % 2) * 5, dt + 9.8f + i * 2.4f, 0.3f);
        }
        // 막대 그래프 + 표
        float gy = dt + 23;
        int[] hs = {6, 9, 5, 11, 8};
        for (int i = 0; i < hs.length; i++) {
            solid(i == 3 ? 0xFF00796B : 0xFF80CBC4);
            rrect(c, dl + 4 + i * 4.5f, gy + 12 - hs[i], dl + 7 + i * 4.5f, gy + 12, 0.4f);
        }
        line(c, dl + 3, gy + 12.2f, dr - 3, gy + 12.2f, 0xFFB0BEC5, 0.25f);
        float ty = gy + 15;
        for (int i = 0; i < 4; i++) line(c, dl + 2.5f, ty + i * 2.6f, dr - 2.5f, ty + i * 2.6f, 0xFFCFD8DC, 0.25f);
        for (int i = 0; i < 3; i++) line(c, dl + 2.5f + i * (dr - dl - 5) / 2, ty, dl + 2.5f + i * (dr - dl - 5) / 2, ty + 7.8f, 0xFFCFD8DC, 0.25f);

        if (step == 0) {
            // 손가락 → ⋮ 탭
            float fa = seg(prog, 0.08f, 0.18f) * (1 - seg(prog, 0.85f, 0.95f));
            float mv = ease(seg(prog, 0.12f, 0.36f));
            float fx = lerp(cx, mx + 0.2f, mv), fy = lerp(b - 12, my + 0.5f, mv);
            if (prog > 0.36f && prog < 0.6f) {
                solid(alpha(0x33FFFFFF, 1 - seg(prog, 0.36f, 0.6f)));
                circle(c, mx, my, 2.5f + 2 * seg(prog, 0.36f, 0.6f));
            }
            finger(c, fx, fy, seg(prog, 0.38f, 0.56f), fa);
            if (prog > 0.6f) menu(c, s, ease(seg(prog, 0.6f, 0.8f)), -1, 0);
        } else {
            float hl = seg(prog, 0.45f, 0.55f);
            menu(c, s, 1, 2, hl);
            float fa = 1 - seg(prog, 0.8f, 0.9f);
            float mv = ease(seg(prog, 0.05f, 0.38f));
            float fx = lerp(mx + 0.2f, rr - 10, mv), fy = lerp(my + 0.5f, t + 9 + 2 * 4.6f + 2.4f, mv);
            finger(c, fx, fy, seg(prog, 0.42f, 0.6f), fa);
            // 다음 화면으로 넘어가는 흰 페이드
            float fade = seg(prog, 0.82f, 1);
            if (fade > 0) { solid(alpha(0xFFFFFFFF, fade)); rrect(c, l, t, rr, b, 3); }
        }
    }

    /** 앱 메뉴 (오른쪽 위에서 펼쳐짐). hi = 강조할 항목 */
    private void menu(Canvas c, float[] s, float open, int hi, float hlA) {
        float rr = s[2], t = s[1];
        String[] items = {"공유", "PDF로 저장", "인쇄", "문서 정보"};
        float w = 18, ih = 4.6f, top = t + 9, left = rr - 1.5f - w;
        float h = ih * items.length + 1.6f;
        c.save();
        c.scale(0.6f + 0.4f * open, 0.4f + 0.6f * open, (rr - 1.5f) * u, top * u);
        solid(alpha(0x33000000, open));
        rrect(c, left + 0.5f, top + 0.8f, rr - 1, top + h + 0.8f, 1.2f);
        solid(alpha(0xFFFFFFFF, open));
        rrect(c, left, top, rr - 1.5f, top + h, 1.2f);
        for (int i = 0; i < items.length; i++) {
            float y = top + 0.8f + i * ih;
            if (i == hi && hlA > 0) {
                solid(alpha(0xFFE0F2F1, hlA * open));
                rrect(c, left + 0.4f, y, rr - 1.9f, y + ih, 0.8f);
            }
            boolean pr = i == 2;
            if (pr) {   // 작은 프린터 아이콘
                solid(alpha(0xFF00796B, open));
                rrect(c, left + 2, y + 1.6f, left + 4.6f, y + 3.2f, 0.3f);
                solid(alpha(0xFFFFFFFF, open));
                rrect(c, left + 2.6f, y + 2.6f, left + 4f, y + 3.6f, 0.1f);
            }
            text(c, items[i], left + 6, y + 3.1f, 2.0f, alpha(pr ? 0xFF00796B : 0xFF1C1F24, open), pr, Paint.Align.LEFT);
        }
        c.restore();
    }

    // ---------------- 3~4단계: 안드로이드 인쇄 화면 ----------------

    private void drawPrintScreen(Canvas c, float[] s, int step, float prog) {
        float l = s[0], t = s[1], rr = s[2], b = s[3], cx = (l + rr) / 2;
        float in = step == 2 ? ease(seg(prog, 0, 0.12f)) : 1;
        solid(0xFFE8EAED);
        rrect(c, l, t, rr, b, 3);
        // 머리 영역
        solid(0xFFFFFFFF);
        rrect(c, l, t, rr, t + 21, 0);
        text(c, "12:30", l + 2, t + 2.4f, 1.5f, 0x991C1F24, true, Paint.Align.LEFT);

        boolean chosen = step == 3 || prog > 0.72f;
        boolean listOpen = step == 2 && prog > 0.3f && prog < 0.74f;
        float dl = l + 2, dr = rr - 2, dt = t + 4.5f, dh = 5.2f;
        // 프린터 선택 드롭다운
        solid(0xFFF5F7FA);
        rrect(c, dl, dt, dr - (step == 3 ? 7 : 0), dt + dh, 1.2f);
        strokeRect(c, dl, dt, dr - (step == 3 ? 7 : 0), dt + dh, 1.2f, chosen ? 0xFF1565C0 : 0xFFCBD2DC, 0.3f);
        if (chosen) {
            solid(0xFF2E7D32);
            circle(c, dl + 2, dt + dh / 2, 0.6f);
            text(c, "M4030ND (OTG)", dl + 3.4f, dt + 3.4f, 1.85f, 0xFF1C1F24, true, Paint.Align.LEFT);
        } else {
            text(c, "PDF로 저장", dl + 1.8f, dt + 3.4f, 1.9f, 0xFF1C1F24, true, Paint.Align.LEFT);
        }
        if (step == 2 && !chosen) { solid(0xFF5B6270); poly(c, dr - 3, dt + 2.1f, dr - 1.2f, dt + 2.1f, dr - 2.1f, dt + 3.3f); }
        // 설정 줄
        text(c, "부수  1", dl + 0.5f, t + 14, 1.8f, 0xFF5B6270, false, Paint.Align.LEFT);
        text(c, "용지  A4", dl + 10, t + 14, 1.8f, 0xFF5B6270, false, Paint.Align.LEFT);
        text(c, "양면  끔", dl + 0.5f, t + 17.6f, 1.8f, 0xFF5B6270, false, Paint.Align.LEFT);
        solid(0xFF9AA3AE);
        poly(c, cx - 1, t + 19.2f, cx + 1, t + 19.2f, cx, t + 20.3f);
        // 미리보기 페이지
        float pw = (rr - l) * 0.6f, ph = pw * 1.414f, pl = cx - pw / 2, pt = t + 26;
        if (pt + ph > b - 3) { ph = b - 3 - pt; pw = ph / 1.414f; pl = cx - pw / 2; }
        solid(0x22000000);
        rrect(c, pl + 0.5f, pt + 0.7f, pl + pw + 0.5f, pt + ph + 0.7f, 0.4f);
        solid(0xFFFFFFFF);
        rrect(c, pl, pt, pl + pw, pt + ph, 0.4f);
        text(c, "2026 업무 보고서", cx, pt + 3.6f, 1.6f, 0xFF1C1F24, true, Paint.Align.CENTER);
        for (int i = 0; i < 5; i++) {
            solid(0xFFDDE2E8);
            rrect(c, pl + 2, pt + 6 + i * 1.9f, pl + pw - 2 - (i % 2) * 4, pt + 6.6f + i * 1.9f, 0.2f);
        }
        int[] hs = {4, 6, 3, 7, 5};
        for (int i = 0; i < hs.length; i++) {
            solid(0xFF9E9E9E);
            rrect(c, pl + 3 + i * 3.1f, pt + 23 - hs[i], pl + 5 + i * 3.1f, pt + 23, 0.2f);
        }
        text(c, "1/1", cx, pt + ph - 1.4f, 1.4f, 0xFF9AA3AE, false, Paint.Align.CENTER);

        if (in < 1) { solid(alpha(0xFFFFFFFF, 1 - in)); rrect(c, l, t, rr, b, 3); }

        if (step == 2) {
            // 드롭다운 탭 → 목록 → 프린터 선택
            float fa = seg(prog, 0.08f, 0.14f) * (1 - seg(prog, 0.78f, 0.86f));
            float mv1 = ease(seg(prog, 0.1f, 0.22f)), mv2 = ease(seg(prog, 0.42f, 0.56f));
            float fx = lerp(cx + 6, dr - 3, mv1), fy = lerp(b - 14, dt + 3, mv1);
            float itemY = dt + dh + 1.2f + 1 * 5.2f + 2.6f;
            fx = lerp(fx, cx + 2, mv2);
            fy = lerp(fy, itemY, mv2);
            if (listOpen) printerList(c, dl, dr, dt + dh + 0.6f, ease(seg(prog, 0.3f, 0.42f)), seg(prog, 0.58f, 0.66f));
            finger(c, fx, fy, prog < 0.4f ? seg(prog, 0.22f, 0.32f) : seg(prog, 0.56f, 0.7f), fa);
        } else {
            // 인쇄 버튼
            float pop = easeBack(seg(prog, 0.02f, 0.16f));
            float bx = dr - 3, by = dt + dh / 2, br = 3.4f * pop;
            if (br > 0) {
                shadow(c, bx + 0.3f, by + 0.8f, br + 0.6f, br + 0.6f, 70);
                solid(prog > 0.3f && prog < 0.42f ? 0xFF0D47A1 : 0xFF1565C0);
                circle(c, bx, by, br);
                if (pop > 0.6f) {   // 프린터 모양 글리프
                    solid(Color.WHITE);
                    rrect(c, bx - 1.5f, by - 0.6f, bx + 1.5f, by + 0.9f, 0.3f);
                    rrect(c, bx - 0.9f, by - 1.7f, bx + 0.9f, by - 0.8f, 0.1f);
                    solid(0xFF1565C0);
                    rrect(c, bx - 0.8f, by + 0.3f, bx + 0.8f, by + 0.6f, 0.05f);
                    solid(Color.WHITE);
                    rrect(c, bx - 0.8f, by + 0.6f, bx + 0.8f, by + 1.7f, 0.1f);
                }
            }
            float fa = seg(prog, 0.06f, 0.12f) * (1 - seg(prog, 0.45f, 0.55f));
            float mv = ease(seg(prog, 0.08f, 0.24f));
            finger(c, lerp(cx, bx + 0.3f, mv), lerp(b - 12, by + 0.4f, mv), seg(prog, 0.26f, 0.42f), fa);
            // 인쇄 중 알림
            float tk = seg(prog, 0.42f, 0.5f);
            if (tk > 0) {
                float y0 = lerp(b + 2, b - 9, easeBack(tk));
                solid(0xEE1C1F24);
                rrect(c, l + 2, y0, rr - 2, y0 + 6.4f, 2);
                boolean done = prog > 0.9f;
                text(c, done ? "✓ 인쇄 완료" : "인쇄 중…", l + 3.8f, y0 + 2.9f, 1.8f, Color.WHITE, true, Paint.Align.LEFT);
                solid(0x44FFFFFF);
                rrect(c, l + 3.8f, y0 + 4.2f, rr - 3.8f, y0 + 4.9f, 0.35f);
                solid(done ? 0xFF35D36B : 0xFF64B5F6);
                rrect(c, l + 3.8f, y0 + 4.2f, lerp(l + 3.8f, rr - 3.8f, seg(prog, 0.45f, 0.9f)), y0 + 4.9f, 0.35f);
            }
        }
    }

    private void printerList(Canvas c, float dl, float dr, float top, float open, float pick) {
        String[] names = {"PDF로 저장", "Samsung M4030ND (OTG)", "모든 프린터…"};
        float ih = 5.2f, h = ih * names.length + 1.2f;
        c.save();
        c.scale(1, 0.3f + 0.7f * open, dl * u, top * u);
        solid(alpha(0x33000000, open));
        rrect(c, dl + 0.4f, top + 0.7f, dr + 0.4f, top + h + 0.7f, 1.2f);
        solid(alpha(0xFFFFFFFF, open));
        rrect(c, dl, top, dr, top + h, 1.2f);
        for (int i = 0; i < names.length; i++) {
            float y = top + 0.6f + i * ih;
            if (i == 1) {
                solid(alpha(0xFFE3F2FD, open * (0.5f + 0.5f * pick)));
                rrect(c, dl + 0.4f, y, dr - 0.4f, y + ih, 0.8f);
                solid(alpha(0xFF2E7D32, open));
                circle(c, dl + 2, y + ih / 2, 0.6f);
            }
            text(c, names[i], dl + (i == 1 ? 3.4f : 1.8f), y + 3.3f, 1.85f,
                    alpha(i == 1 ? 0xFF1565C0 : 0xFF1C1F24, open), i == 1, Paint.Align.LEFT);
        }
        c.restore();
    }

    // ---------------- 소품 ----------------

    private void plane(Canvas c, float x, float y, float deg, float a) {
        c.save();
        c.rotate(deg, x * u, y * u);
        solid(alpha(0xFFFF8A00, a));
        poly(c, x + 3, y, x - 2.4f, y - 2.2f, x - 1.2f, y, x - 2.4f, y + 2.2f);
        solid(alpha(0xFFE65100, a));
        poly(c, x + 3, y, x - 1.2f, y, x - 2.4f, y + 2.2f);
        c.restore();
    }

    private void burstAt(Canvas c, float x, float y, float k) {
        if (k <= 0 || k >= 1) return;
        float e = easeOut(k), a = 1 - k;
        glow(c, x, y, 3 + 5 * e, alpha(0x66FFD54F, a));
        for (int i = 0; i < 6; i++) {
            double ang = Math.PI * 2 * i / 6;
            float r1 = 2 + 3 * e, r2 = r1 + 1.8f;
            line(c, x + (float) Math.cos(ang) * r1, y + (float) Math.sin(ang) * r1,
                    x + (float) Math.cos(ang) * r2, y + (float) Math.sin(ang) * r2, alpha(0xFFFFB300, a), 0.4f);
        }
    }
}
