package com.otgprint.m4030;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.View;

/** 휴대폰 → OTG 젠더 → USB 케이블 → 프린터 연결 과정을 반복 재생하는 애니메이션 */
public class ConnectGuideView extends View {
    private static final long STEP_MS = 2600;
    private static final String[][] CAPTIONS = {
            {"1. OTG 젠더를", "휴대폰 충전 단자에 꽂으세요"},
            {"2. 프린터 USB 케이블을", "OTG 젠더에 연결하세요"},
            {"3. 케이블 반대쪽을", "프린터 뒷면 USB 포트에 꽂으세요"},
            {"4. USB 권한을 허용하고", "파일 선택 후 [인쇄]를 누르세요"},
    };

    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path cable = new Path();
    private final Path seg = new Path();
    private PathMeasure pm;
    private final long start = SystemClock.uptimeMillis();
    private float lastW = -1;

    public ConnectGuideView(Context c) {
        super(c);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        fill.setStyle(Paint.Style.FILL);
        text.setTextAlign(Paint.Align.CENTER);
    }

    @Override
    protected void onMeasure(int ws, int hs) {
        int w = MeasureSpec.getSize(ws);
        setMeasuredDimension(w, (int) (w * 0.94f));
    }

    private static float ease(float p) { return p < 0.5f ? 2 * p * p : 1 - (float) Math.pow(-2 * p + 2, 2) / 2; }
    private static float lerp(float a, float b, float p) { return a + (b - a) * p; }

    @Override
    protected void onDraw(Canvas cv) {
        float u = getWidth() / 100f;
        if (u <= 0) return;
        if (u != lastW) buildCable(u);

        long t = (SystemClock.uptimeMillis() - start) % (STEP_MS * 4);
        int step = (int) (t / STEP_MS);
        float p = Math.min(1f, (t % STEP_MS) / (STEP_MS * 0.75f));
        float e = ease(p);
        float pulse = (float) (0.5 + 0.5 * Math.sin(SystemClock.uptimeMillis() / 160.0));

        // 배경 카드
        fill.setColor(Color.rgb(243, 246, 250));
        cv.drawRoundRect(new RectF(0, 0, 100 * u, 94 * u), 4 * u, 4 * u, fill);

        // 휴대폰
        RectF phone = new RectF(8 * u, 8 * u, 28 * u, 60 * u);
        fill.setColor(Color.WHITE);
        cv.drawRoundRect(phone, 3 * u, 3 * u, fill);
        stroke.setColor(Color.rgb(60, 64, 72));
        stroke.setStrokeWidth(1.2f * u);
        cv.drawRoundRect(phone, 3 * u, 3 * u, stroke);
        fill.setColor(Color.rgb(205, 225, 250));
        cv.drawRoundRect(new RectF(10.5f * u, 12 * u, 25.5f * u, 54 * u), 1 * u, 1 * u, fill);
        fill.setColor(Color.rgb(60, 64, 72));
        cv.drawRect(16 * u, 60 * u, 20 * u, 61.5f * u, fill);

        // 프린터
        RectF printer = new RectF(54 * u, 24 * u, 94 * u, 58 * u);
        float paperOut = step == 3 ? e * 16 * u : 0;
        if (paperOut > 0) {   // 나오는 종이
            RectF paper = new RectF(62 * u, 30 * u - paperOut, 86 * u, 30 * u);
            fill.setColor(Color.WHITE);
            cv.drawRect(paper, fill);
            stroke.setStrokeWidth(0.6f * u);
            stroke.setColor(Color.rgb(150, 150, 150));
            cv.drawRect(paper, stroke);
            for (float ly = paper.top + 3 * u; ly < paper.bottom - 1 * u; ly += 2.5f * u)
                cv.drawLine(65 * u, ly, 83 * u, ly, stroke);
        }
        fill.setColor(Color.rgb(222, 226, 232));
        cv.drawRoundRect(printer, 2.5f * u, 2.5f * u, fill);
        stroke.setColor(Color.rgb(60, 64, 72));
        stroke.setStrokeWidth(1.2f * u);
        cv.drawRoundRect(printer, 2.5f * u, 2.5f * u, stroke);
        cv.drawLine(60 * u, 30 * u, 88 * u, 30 * u, stroke);          // 출력 슬롯
        fill.setColor(Color.rgb(60, 64, 72));
        cv.drawRect(64 * u, 58 * u, 68 * u, 59.5f * u, fill);          // USB 포트
        fill.setColor(step == 3 && pulse > 0.4f ? Color.rgb(40, 190, 90) : Color.rgb(170, 170, 170));
        cv.drawCircle(89 * u, 36 * u, 1.6f * u, fill);                  // 상태 LED

        // OTG 젠더
        float gy = step == 0 ? lerp(76 * u, 61.5f * u, e) : 61.5f * u;
        fill.setColor(Color.rgb(70, 110, 200));
        cv.drawRoundRect(new RectF(15 * u, gy, 21 * u, gy + 7 * u), 1 * u, 1 * u, fill);

        // 케이블
        float frac = step == 0 ? 0 : step == 1 ? lerp(0, 0.5f, e) : step == 2 ? lerp(0.5f, 1f, e) : 1f;
        if (frac > 0) {
            seg.reset();
            pm.getSegment(0, pm.getLength() * frac, seg, true);
            stroke.setColor(Color.rgb(40, 40, 40));
            stroke.setStrokeWidth(1.6f * u);
            cv.drawPath(seg, stroke);
            float[] pos = new float[2], tan = new float[2];
            pm.getPosTan(pm.getLength() * frac, pos, tan);
            fill.setColor(Color.rgb(90, 90, 90));
            cv.drawRect(pos[0] - 1.8f * u, pos[1] - 1.8f * u, pos[0] + 1.8f * u, pos[1] + 1.8f * u, fill);
        }

        // 다음 동작 위치 강조
        float hx = -1, hy = 0;
        if (step == 0) { hx = 18 * u; hy = 61 * u; }
        else if (step == 1 && p < 0.25f) { hx = 18 * u; hy = 68.5f * u; }
        else if (step == 2) { hx = 66 * u; hy = 59 * u; }
        if (hx > 0) {
            stroke.setColor(Color.argb((int) (90 + 120 * pulse), 230, 70, 60));
            stroke.setStrokeWidth(0.8f * u);
            cv.drawCircle(hx, hy, (4 + 2 * pulse) * u, stroke);
        }

        // 이름표
        text.setColor(Color.rgb(90, 96, 106));
        text.setFakeBoldText(false);
        text.setTextSize(3.4f * u);
        cv.drawText("휴대폰", 18 * u, 5.5f * u, text);
        cv.drawText("프린터", 74 * u, 50 * u, text);
        cv.drawText("OTG", 28 * u, 68 * u, text);

        // 설명
        text.setColor(Color.rgb(30, 34, 40));
        text.setFakeBoldText(true);
        text.setTextSize(4.6f * u);
        cv.drawText(CAPTIONS[step][0], 50 * u, 80 * u, text);
        cv.drawText(CAPTIONS[step][1], 50 * u, 86 * u, text);

        // 단계 점
        for (int i = 0; i < 4; i++) {
            fill.setColor(i == step ? Color.rgb(70, 110, 200) : Color.rgb(200, 205, 212));
            cv.drawCircle((44 + i * 4) * u, 90.5f * u, 1 * u, fill);
        }

        if (isShown()) postInvalidateOnAnimation();
    }

    private void buildCable(float u) {
        lastW = u;
        cable.reset();
        cable.moveTo(18 * u, 68.5f * u);          // 젠더 아래
        cable.quadTo(18 * u, 72 * u, 24 * u, 72 * u);
        cable.lineTo(60 * u, 72 * u);
        cable.quadTo(66 * u, 72 * u, 66 * u, 66 * u);
        cable.lineTo(66 * u, 61 * u);             // 프린터 USB 포트
        pm = new PathMeasure(cable, false);
    }
}
