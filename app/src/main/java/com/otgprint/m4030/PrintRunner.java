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
            PrinterProfile profile = profileFor(prefs, um, dev);
            if (o.color && !profile.color) { o = o.copy(); o.color = false; }   // 흑백 전용 프린터는 항상 흑백
            if (o.duplex != 0 && !profile.duplex) { o = o.copy(); o.duplex = 0; }   // 양면 안 되는 프린터는 단면
            if (profile.isIpp()) return runIpp(cr, um, dev, pages, faces, o, cb);
            Bitmap bmp = null;
            try (UsbPrinter usb = UsbPrinter.open(um, dev);
                 SheetRenderer sr = new SheetRenderer(cr)) {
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

    /** 장치별 'IPP 로 물어본 컬러 지원 여부' 기억 (장치 경로 → 컬러 여부) */
    private static final java.util.Map<String, Boolean> IPP_COLOR = new java.util.HashMap<>();

    private static final java.util.Map<String, Boolean> IPP_DUPLEX = new java.util.HashMap<>();

    /** IPP 로 물어본 양면 지원 여부 (모르면 null) */
    public static Boolean cachedIppDuplex(UsbDevice dev) {
        synchronized (IPP_COLOR) { return dev == null ? null : IPP_DUPLEX.get(dev.getDeviceName()); }
    }

    public static Boolean cachedIppColor(UsbDevice dev) {
        synchronized (IPP_COLOR) { return dev == null ? null : IPP_COLOR.get(dev.getDeviceName()); }
    }

    /** 실험실 [자동]일 때만 IPP 로 컬러 지원 여부를 확인 (한 번 확인하면 기억) */
    private static boolean ippColor(SharedPreferences prefs, UsbManager um, UsbDevice dev) {
        // 출력 방식과 관계없이 확인: PCL·PS 로 보낼 때도 컬러 프린터인지 알아야 함
        if (!IppUsb.supported(dev) || !prefs.getBoolean(PrinterProfile.PREF_LABS, false)) return false;
        Boolean c = cachedIppColor(dev);
        if (c != null) return c;
        readIppInfo(um, dev);
        c = cachedIppColor(dev);
        return c != null && c;
    }

    /** 지금 꽂힌 프린터에 맞는 출력 방식 */
    static PrinterProfile profileFor(SharedPreferences prefs, UsbManager um, UsbDevice dev) {
        String id = deviceId(um, dev);
        return PrinterProfile.resolve(prefs, id, IppUsb.supported(dev), ippColor(prefs, um, dev))
                .withDuplex(prefs, id, cachedIppDuplex(dev));
    }

    /** Device ID 읽기 (실패하면 빈 문자열) */
    private static String deviceId(UsbManager um, UsbDevice dev) {
        try (UsbPrinter usb = UsbPrinter.open(um, dev)) {
            return usb.readDeviceId();
        } catch (Exception e) {
            return "";
        }
    }

    /** IPP-over-USB 로 인쇄 (잉크젯 등) */
    private static Result runIpp(ContentResolver cr, UsbManager um, UsbDevice dev, List<SheetRenderer.PageRef> pages,
                                 List<int[]> faces, PrintOptions o, Callback cb) throws Exception {
        try (IppUsb t = IppUsb.open(um, dev); SheetRenderer sr = new SheetRenderer(cr)) {
            IppClient ipp = new IppClient(t, "localhost", "/ipp/print");
            return IppPrint.run(ipp, o, new IppPrint.Source() {
                @Override public int faces() { return faces.size(); }
                @Override public void render(int face, Bitmap bmp) throws Exception { sr.renderSheet(pages, faces.get(face), o, bmp); }
                @Override public java.io.InputStream originalPdf() throws Exception {
                    return IppPrint.canSendOriginal(pages, o) ? cr.openInputStream(pages.get(0).uri) : null;
                }
            }, cb);
        }
    }

    /** IPP 프린터 정보 (화면 표시용). 실패하면 이유 */
    public static String readIppInfo(UsbManager um, UsbDevice dev) {
        synchronized (LOCK) {
            try (IppUsb t = IppUsb.open(um, dev)) {
                IppClient.Response a = new IppClient(t, "localhost", "/ipp/print").getPrinterAttributes();
                if (!a.ok()) return "IPP 응답 오류 (HTTP " + a.httpStatus + ")";
                synchronized (IPP_COLOR) {
                    IPP_COLOR.put(dev.getDeviceName(), IppPrint.supportsColor(a));
                    IPP_DUPLEX.put(dev.getDeviceName(), IppPrint.supportsDuplex(a));
                }
                return IppPrint.describe(a);
            } catch (Exception e) {
                return "IPP 연결 실패: " + e.getMessage();
            }
        }
    }

    /** 초기화(긴급 정지) 명령만 보냄 */
    public static void reset(SharedPreferences prefs, UsbManager um, UsbDevice dev) throws Exception {
        synchronized (LOCK) {
            PrinterProfile p = profileFor(prefs, um, dev);
            if (p.isIpp()) throw new java.io.IOException("IPP(잉크젯) 프린터는 이미 받은 작업을 앱에서 지울 수 없어요. 프린터의 취소 버튼을 눌러 주세요.");
            try (UsbPrinter usb = UsbPrinter.open(um, dev)) {
                PrinterWriter.create(p, usb).sendReset();
            }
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
            String id = deviceId(um, dev);
            final PrinterProfile profile = profileFor(prefs, um, dev);
            final PrintOptions o = new PrintOptions();
            o.load(prefs);
            o.duplex = 0; o.copies = 1; o.nup = 1;
            o.color = profile.color;
            if (profile.isIpp()) {
                try (IppUsb t = IppUsb.open(um, dev)) {
                    IppPrint.run(new IppClient(t, "localhost", "/ipp/print"), o, new IppPrint.Source() {
                        @Override public int faces() { return 1; }
                        @Override public void render(int face, Bitmap b) { drawTestPage(b, profile, id, o); }
                        @Override public java.io.InputStream originalPdf() { return null; }
                    }, new Callback() {
                        @Override public void progress(int d, int t2) { }
                        @Override public boolean cancelled() { return false; }
                        @Override public boolean resetAfter() { return false; }
                    });
                }
                return profile;
            }
            try (UsbPrinter usb = UsbPrinter.open(um, dev)) {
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
        // 컬러 막대 (컬러 프린터 확인용)
        int[] cols = {0xFF00BCD4, 0xFFE91E63, 0xFFFFEB3B, 0xFF000000, 0xFFF44336, 0xFF4CAF50, 0xFF2196F3};
        float cw = (W - 300) / (float) cols.length;
        for (int i = 0; i < cols.length; i++) {
            Paint cp = new Paint();
            cp.setColor(cols[i]);
            c.drawRect(150 + i * cw, gy + 250, 150 + (i + 1) * cw - 8, gy + 320, cp);
        }
        // 선 굵기
        float ly = gy + 400;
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
