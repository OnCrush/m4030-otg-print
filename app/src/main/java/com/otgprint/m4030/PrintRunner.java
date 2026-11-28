package com.otgprint.m4030;

import android.content.ContentResolver;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.Bitmap;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;

import java.util.List;

/** 앱 화면과 안드로이드 인쇄 서비스가 함께 쓰는 실제 인쇄 처리 */
public final class PrintRunner {
    /** 동시에 두 작업이 프린터로 가지 않도록 */
    public static final Object LOCK = new Object();

    public enum Result { DONE, CANCELLED, RESET }

    public interface Callback {
        void progress(int done, int total);
        boolean cancelled();
        boolean resetAfter();
    }

    private PrintRunner() { }

    public static Result run(ContentResolver cr, SharedPreferences prefs, UsbManager um, UsbDevice dev,
                             List<SheetRenderer.PageRef> pages, List<int[]> faces, PrintOptions o, Callback cb) throws Exception {
        synchronized (LOCK) {
            Bitmap bmp = null;
            try (UsbPrinter usb = UsbPrinter.open(um, dev);
                 SheetRenderer sr = new SheetRenderer(cr)) {
                PrinterProfile profile = PrinterProfile.resolve(prefs, usb.readDeviceId());
                PrinterWriter pcl = PrinterWriter.create(profile, usb);
                bmp = Bitmap.createBitmap(o.printW(), o.printH(), Bitmap.Config.ARGB_8888);
                final int total = faces.size() * o.copies;
                int done = 0;
                cb.progress(0, total);
                pcl.beginJob(o);
                if (o.effectiveCollate()) {
                    outer:
                    for (int c = 0; c < o.copies; c++) {
                        for (int[] f : faces) {
                            if (cb.cancelled()) break outer;
                            sr.renderSheet(pages, f, o, bmp);
                            pcl.page(bmp, o, cb::cancelled);
                            cb.progress(++done, total);
                        }
                        // 양면 + 여러 부: 다음 부가 새 종이 앞면에서 시작하도록
                        if (o.duplex != 0 && faces.size() % 2 == 1 && c < o.copies - 1) pcl.blankPage();
                    }
                } else {
                    outer:
                    for (int[] f : faces) {
                        if (cb.cancelled()) break;
                        sr.renderSheet(pages, f, o, bmp);
                        for (int c = 0; c < o.copies; c++) {
                            if (cb.cancelled()) break outer;
                            pcl.page(bmp, o, cb::cancelled);
                            cb.progress(++done, total);
                        }
                    }
                }
                pcl.endJob();
                if (cb.resetAfter()) {
                    pcl.sendReset();
                    return Result.RESET;
                }
                return cb.cancelled() ? Result.CANCELLED : Result.DONE;
            } finally {
                if (bmp != null) bmp.recycle();
            }
        }
    }

    /** 초기화(긴급 정지) 명령만 보냄 */
    public static void reset(SharedPreferences prefs, UsbManager um, UsbDevice dev) throws Exception {
        try (UsbPrinter usb = UsbPrinter.open(um, dev)) {
            PrinterWriter.create(PrinterProfile.resolve(prefs, usb.readDeviceId()), usb).sendReset();
        }
    }

    /** Device ID 만 읽기 (화면 표시용) */
    public static String readDeviceId(UsbManager um, UsbDevice dev) {
        synchronized (LOCK) {
            try (UsbPrinter usb = UsbPrinter.open(um, dev)) {
                return usb.readDeviceId();
            } catch (Exception e) {
                return "";
            }
        }
    }

    /** 실험실: 시험 인쇄 페이지 1장 */
    public static PrinterProfile testPage(SharedPreferences prefs, UsbManager um, UsbDevice dev) throws Exception {
        synchronized (LOCK) {
            Bitmap bmp = null;
            try (UsbPrinter usb = UsbPrinter.open(um, dev)) {
                String id = usb.readDeviceId();
                PrinterProfile profile = PrinterProfile.resolve(prefs, id);
                PrintOptions o = new PrintOptions();
                o.load(prefs);
                o.duplex = 0; o.copies = 1; o.nup = 1;
                bmp = Bitmap.createBitmap(o.printW(), o.printH(), Bitmap.Config.ARGB_8888);
                drawTestPage(bmp, profile, id, o);
                PrinterWriter w = PrinterWriter.create(profile, usb);
                w.beginJob(o);
                w.page(bmp, o, null);
                w.endJob();
                return profile;
            } finally {
                if (bmp != null) bmp.recycle();
            }
        }
    }

    private static void drawTestPage(Bitmap bmp, PrinterProfile p, String id, PrintOptions o) {
        int W = bmp.getWidth(), H = bmp.getHeight();
        bmp.eraseColor(Color.WHITE);
        Canvas c = new Canvas(bmp);
        Paint st = new Paint(Paint.ANTI_ALIAS_FLAG);
        st.setStyle(Paint.Style.STROKE);
        st.setStrokeWidth(6);
        st.setColor(Color.BLACK);
        c.drawRect(20, 20, W - 20, H - 20, st);                        // 인쇄 영역 테두리
        Paint t = new Paint(Paint.ANTI_ALIAS_FLAG);
        t.setColor(Color.BLACK);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextSize(110);
        c.drawText("OTG 인쇄 시험 페이지", 150, 300, t);
        t.setTypeface(Typeface.DEFAULT);
        t.setTextSize(52);
        String[] lines = {
                "프린터: " + (p.displayName().isEmpty() ? "(알 수 없음)" : p.displayName()),
                "출력 방식: " + p.langName() + (p.pjl ? " + PJL" : ""),
                "용지: " + PrintOptions.PAPER_NAMES[o.paper] + " / 300dpi 흑백",
                "지원 언어: " + (p.cmd.isEmpty() ? "(알려주지 않음)" : p.cmd),
                "시각: " + new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.KOREA).format(new java.util.Date()),
        };
        float y = 460;
        for (String l : lines) {
            if (l.length() > 60) l = l.substring(0, 60) + "…";
            c.drawText(l, 150, y, t);
            y += 85;
        }
        // 회색 단계
        float gx = 150, gy = y + 60, gw = (W - 300) / 11f;
        for (int i = 0; i <= 10; i++) {
            Paint f = new Paint();
            int v = 255 - i * 25;
            f.setColor(Color.rgb(v, v, v));
            c.drawRect(gx + i * gw, gy, gx + (i + 1) * gw - 8, gy + 220, f);
            c.drawRect(gx + i * gw, gy, gx + (i + 1) * gw - 8, gy + 220, st);
        }
        // 선 굵기
        float ly = gy + 340;
        for (int i = 1; i <= 6; i++) {
            Paint l = new Paint();
            l.setStrokeWidth(i * 2);
            l.setColor(Color.BLACK);
            c.drawLine(150, ly + i * 50, W - 150, ly + i * 50, l);
        }
        // 동심원
        float cx = W / 2f, cy = ly + 750;
        for (int r = 60; r <= 360; r += 60) c.drawCircle(cx, cy, r, st);
        // 모서리 표시
        Paint f = new Paint();
        f.setColor(Color.BLACK);
        for (float[] k : new float[][]{{40, 40}, {W - 140, 40}, {40, H - 140}, {W - 140, H - 140}})
            c.drawRect(k[0], k[1], k[0] + 100, k[1] + 100, f);
        t.setTextSize(44);
        c.drawText("네 모서리의 검은 사각형이 모두 보이면 인쇄 영역이 정상이에요.", 150, H - 220, t);
    }
}
