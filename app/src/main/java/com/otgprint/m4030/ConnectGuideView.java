package com.otgprint.m4030;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.View;

/**
 * 연결 방법 애니메이션 (반복 재생)
 * 1) 프린터에 달린 USB 케이블 끝에 OTG 젠더를 꽂는다
 * 2) 젠더를 휴대폰 충전 단자에 꽂는다
 * 3) USB 권한 허용 후 인쇄
 */
public class ConnectGuideView extends View {
    private static final long STEP_MS = 2800;
    private static final int STEPS = 3;
    private static final String[][] CAPTIONS = {
            {"1. 프린터에 연결된 USB 케이블 끝에", "OTG 젠더를 꽂으세요"},
            {"2. 젠더를 끼운 케이블을", "휴대폰 충전 단자에 꽂으세요"},
            {"3. USB 권한을 허용하고", "파일 선택 후 [인쇄]를 누르세요"},
    };

    // 케이블 끝(플러그) 위치: 1단계 대기 위치 → 휴대폰 단자 위치
    private static final float REST_X = 36f, REST_GY = 56f;
    private static final float PHONE_X = 18f, PHONE_GY = 53.5f;

    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path cable = new Path();
    private final long start = SystemClock.uptimeMillis();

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

        long now = SystemClock.uptimeMillis();
        long t = (now - start) % (STEP_MS * STEPS);
        int step = (int) (t / STEP_MS);
        float p = Math.min(1f, (t % STEP_MS) / (STEP_MS * 0.7f));
        float e = ease(p);
        float pulse = (float) (0.5 + 0.5 * Math.sin(now / 160.0));

        // 배경
        fill.setColor(Color.rgb(243, 246, 250));
        cv.drawRoundRect(new RectF(0, 0, 100 * u, 94 * u), 4 * u, 4 * u, fill);

        // 휴대폰
        RectF phone = new RectF(8 * u, 8 * u, 28 * u, 52 * u);
        fill.setColor(Color.WHITE);
        cv.drawRoundRect(phone, 3 * u, 3 * u, fill);
        stroke.setColor(Color.rgb(60, 64, 72));
        stroke.setStrokeWidth(1.2f * u);
        cv.drawRoundRect(phone, 3 * u, 3 * u, stroke);
        fill.setColor(Color.rgb(205, 225, 250));
        cv.drawRoundRect(new RectF(10.5f * u, 12 * u, 25.5f * u, 46 * u), 1 * u, 1 * u, fill);
        fill.setColor(Color.rgb(60, 64, 72));
        cv.drawRect(16 * u, 52 * u, 20 * u, 53.5f * u, fill);   // 충전 단자

        // 프린터 (종이 → 본체 순서로 그림)
        if (step == 2) {
            float out = e * 14 * u;
            RectF paper = new RectF(62 * u, 28 * u - out, 86 * u, 28 * u);
            fill.setColor(Color.WHITE);
            cv.drawRect(paper, fill);
            stroke.setStrokeWidth(0.6f * u);
            stroke.setColor(Color.rgb(150, 150, 150));
            cv.drawRect(paper, stroke);
            for (float ly = paper.top + 3 * u; ly < paper.bottom - 1 * u; ly += 2.5f * u)
                cv.drawLine(65 * u, ly, 83 * u, ly, stroke);
        }
        RectF printer = new RectF(54 * u, 22 * u, 94 * u, 56 * u);
        fill.setColor(Color.rgb(222, 226, 232));
        cv.drawRoundRect(printer, 2.5f * u, 2.5f * u, fill);
        stroke.setColor(Color.rgb(60, 64, 72));
        stroke.setStrokeWidth(1.2f * u);
        cv.drawRoundRect(printer, 2.5f * u, 2.5f * u, stroke);
        cv.drawLine(60 * u, 28 * u, 88 * u, 28 * u, stroke);    // 출력 슬롯
        fill.setColor(step == 2 && pulse > 0.4f ? Color.rgb(40, 190, 90) : Color.rgb(170, 170, 170));
        cv.drawCircle(89 * u, 34 * u, 1.6f * u, fill);          // 상태 LED

        // 케이블 끝 + 젠더 위치
        float x = step == 0 ? REST_X : step == 1 ? lerp(REST_X, PHONE_X, e) : PHONE_X;
        float gy = step == 0 ? REST_GY : step == 1 ? lerp(REST_GY, PHONE_GY, e) : PHONE_GY;
        // 1단계: 젠더가 위에서 내려와 케이블 플러그에 꽂힘
        float genderY = step == 0 ? lerp(REST_GY - 14, REST_GY, e) : gy;

        // 케이블 (프린터에 고정, 끝은 플러그 아래에서 시작)
        float cy = gy + 10;
        cable.reset();
        cable.moveTo(x * u, cy * u);
        cable.quadTo(x * u, 70 * u, (x + 6) * u, 70 * u);
        cable.lineTo(60 * u, 70 * u);
        cable.quadTo(66 * u, 70 * u, 66 * u, 64 * u);
        cable.lineTo(66 * u, 56 * u);
        stroke.setColor(Color.rgb(40, 40, 40));
        stroke.setStrokeWidth(1.6f * u);
        cv.drawPath(cable, stroke);
        fill.setColor(Color.rgb(60, 64, 72));
        cv.drawRect(64 * u, 55 * u, 68 * u, 57.5f * u, fill);   // 프린터 쪽 커넥터

        // 케이블 플러그 (USB-A)
        fill.setColor(Color.rgb(90, 90, 90));
        cv.drawRect((x - 2) * u, (gy + 7) * u, (x + 2) * u, (gy + 10) * u, fill);
        // OTG 젠더
        fill.setColor(Color.rgb(70, 110, 200));
        cv.drawRoundRect(new RectF((x - 3) * u, genderY * u, (x + 3) * u, (genderY + 7) * u), 1 * u, 1 * u, fill);

        // 강조 표시
        float hx = -1, hy = 0;
        if (step == 0) { hx = REST_X; hy = REST_GY + 7; }
        else if (step == 1) { hx = PHONE_X; hy = 53; }
        if (hx > 0) {
            stroke.setColor(Color.argb((int) (90 + 120 * pulse), 230, 70, 60));
            stroke.setStrokeWidth(0.8f * u);
            cv.drawCircle(hx * u, hy * u, (4 + 2 * pulse) * u, stroke);
        }

        // 이름표
        text.setColor(Color.rgb(90, 96, 106));
        text.setFakeBoldText(false);
        text.setTextSize(3.4f * u);
        cv.drawText("휴대폰", 18 * u, 5.5f * u, text);
        cv.drawText("프린터", 74 * u, 48 * u, text);
        cv.drawText("OTG 젠더", (x + 10) * u, (genderY + 4.5f) * u, text);

        // 설명
        text.setColor(Color.rgb(30, 34, 40));
        text.setFakeBoldText(true);
        text.setTextSize(4.6f * u);
        cv.drawText(CAPTIONS[step][0], 50 * u, 80 * u, text);
        cv.drawText(CAPTIONS[step][1], 50 * u, 86 * u, text);

        for (int i = 0; i < STEPS; i++) {
            fill.setColor(i == step ? Color.rgb(70, 110, 200) : Color.rgb(200, 205, 212));
            cv.drawCircle((46 + i * 4) * u, 90.5f * u, 1 * u, fill);
        }

        if (isShown()) postInvalidateOnAnimation();
    }
}
