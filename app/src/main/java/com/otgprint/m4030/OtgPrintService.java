package com.otgprint.m4030;

import android.app.PendingIntent;
import android.content.Intent;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.print.PrintAttributes;
import android.print.PrintJobId;
import android.print.PrintJobInfo;
import android.print.PrinterCapabilitiesInfo;
import android.print.PrinterId;
import android.print.PrinterInfo;
import android.graphics.pdf.PdfRenderer;
import android.printservice.PrintJob;
import android.printservice.PrintService;
import android.printservice.PrinterDiscoverySession;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 안드로이드 기본 인쇄 서비스.
 * 한컴오피스·MS Office·폴라리스·구글 문서 등 다른 앱의 [인쇄] 메뉴에서
 * "Samsung M4030ND (OTG)" 프린터를 고르면 이 서비스로 PDF가 넘어온다.
 */
public class OtgPrintService extends PrintService {
    private static final String LOCAL_ID = "m4030nd-usb-otg";
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<PrintJobId, boolean[]> cancels = new HashMap<>();

    @Override
    protected PrinterDiscoverySession onCreatePrinterDiscoverySession() {
        return new PrinterDiscoverySession() {
            @Override public void onStartPrinterDiscovery(List<PrinterId> priority) { publish(false); }
            @Override public void onStopPrinterDiscovery() { }
            @Override public void onValidatePrinters(List<PrinterId> ids) { publish(false); }
            @Override public void onStartPrinterStateTracking(PrinterId id) { publish(true); }
            @Override public void onStopPrinterStateTracking(PrinterId id) { }
            @Override public void onDestroy() { }

            private void publish(boolean withCaps) {
                PrinterId id = generatePrinterId(LOCAL_ID);
                UsbManager um = (UsbManager) getSystemService(USB_SERVICE);
                boolean present = um != null && UsbPrinter.findPrinter(um) != null;
                PrinterInfo.Builder b = new PrinterInfo.Builder(id, "Samsung M4030ND (OTG)",
                        present ? PrinterInfo.STATUS_IDLE : PrinterInfo.STATUS_UNAVAILABLE);
                if (Build.VERSION.SDK_INT >= 24) {
                    b.setDescription(present ? "USB OTG로 연결됨" : "프린터를 OTG로 연결해 주세요");
                }
                if (withCaps) b.setCapabilities(capabilities(id, present && colorCapable(), duplexCapable()));
                List<PrinterInfo> list = new ArrayList<>();
                list.add(b.build());
                addPrinters(list);
            }
        };
    }

    /** 실험실에서 컬러 프린터로 확인된 경우만 컬러 (앱이 프린터를 확인할 때 저장해 둔 값, 흑백 프린터는 흑백으로 잠금) */
    private boolean colorCapable() {
        android.content.SharedPreferences p = getSharedPreferences("settings", MODE_PRIVATE);
        UsbManager um = (UsbManager) getSystemService(USB_SERVICE);
        UsbDevice d = um == null ? null : UsbPrinter.findPrinter(um);
        if (d == null || !p.getBoolean(PrinterProfile.PREF_LABS, false)) return false;
        Boolean ipp = PrintRunner.cachedIppColor(d);
        return (ipp != null && ipp)
                || p.getBoolean(String.format(java.util.Locale.US, "color_cap:%04x:%04x", d.getVendorId(), d.getProductId()), false);
    }

    /** 양면: M4030ND(기본)는 지원, 실험실 프린터는 앱이 확인해 저장해 둔 값 (모르면 지원으로 둠) */
    private boolean duplexCapable() {
        android.content.SharedPreferences p = getSharedPreferences("settings", MODE_PRIVATE);
        UsbManager um = (UsbManager) getSystemService(USB_SERVICE);
        UsbDevice d = um == null ? null : UsbPrinter.findPrinter(um);
        if (d == null || !p.getBoolean(PrinterProfile.PREF_LABS, false)) return true;
        Boolean ipp = PrintRunner.cachedIppDuplex(d);
        if (ipp != null) return ipp;
        return p.getBoolean(String.format(java.util.Locale.US, "duplex_cap:%04x:%04x", d.getVendorId(), d.getProductId()), true);
    }

    private PrinterCapabilitiesInfo capabilities(PrinterId id, boolean color, boolean duplex) {
        PrinterCapabilitiesInfo.Builder c = new PrinterCapabilitiesInfo.Builder(id)
                .addMediaSize(PrintAttributes.MediaSize.ISO_A4, true)
                .addMediaSize(PrintAttributes.MediaSize.JIS_B5, false)
                .addMediaSize(PrintAttributes.MediaSize.ISO_A5, false)
                .addMediaSize(PrintAttributes.MediaSize.NA_LETTER, false)
                .addMediaSize(PrintAttributes.MediaSize.NA_LEGAL, false)
                .addResolution(new PrintAttributes.Resolution("r300", "300 dpi", 300, 300), true)
                .setColorModes(color ? PrintAttributes.COLOR_MODE_MONOCHROME | PrintAttributes.COLOR_MODE_COLOR
                        : PrintAttributes.COLOR_MODE_MONOCHROME, color ? PrintAttributes.COLOR_MODE_COLOR : PrintAttributes.COLOR_MODE_MONOCHROME)
                .setMinMargins(PrintAttributes.Margins.NO_MARGINS);
        if (Build.VERSION.SDK_INT >= 23 && duplex) {
            c.setDuplexModes(PrintAttributes.DUPLEX_MODE_NONE | PrintAttributes.DUPLEX_MODE_LONG_EDGE
                    | PrintAttributes.DUPLEX_MODE_SHORT_EDGE, PrintAttributes.DUPLEX_MODE_NONE);
        }
        return c.build();
    }

    @Override
    protected void onRequestCancelPrintJob(PrintJob job) {
        boolean[] flag = cancels.get(job.getId());
        if (flag != null) flag[0] = true;     // 작업 스레드가 멈춘 뒤 cancel() 처리
        else if (!job.isCancelled()) job.cancel();
    }

    @Override
    protected void onPrintJobQueued(final PrintJob job) {
        if (!job.isQueued()) return;
        UsbManager um = (UsbManager) getSystemService(USB_SERVICE);
        UsbDevice dev = um == null ? null : UsbPrinter.findPrinter(um);
        if (dev == null) { job.fail("프린터가 연결되지 않았어요. OTG 젠더로 연결한 뒤 다시 인쇄하세요."); return; }
        if (!um.hasPermission(dev)) {
            Intent i = new Intent("com.otgprint.m4030.USB_PERMISSION").setPackage(getPackageName());
            int flags = Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;
            um.requestPermission(dev, PendingIntent.getBroadcast(this, 1, i, flags));
            job.fail("USB 사용 권한이 필요해요. 권한 창에서 [확인]을 누른 뒤 다시 인쇄하세요.");
            return;
        }
        job.start();

        final PrintJobInfo info = job.getInfo();
        final PrintOptions o = optionsFor(info);
        final ParcelFileDescriptor data = job.getDocument().getData();
        final boolean[] cancel = {false};
        cancels.put(job.getId(), cancel);
        final File spool = new File(getCacheDir(), "spool_" + System.currentTimeMillis() + ".pdf");

        String pn = null;
        try { pn = dev.getProductName(); } catch (Exception ignored) { }
        final PrintNotice notice = new PrintNotice(this, pn, "다른 앱");
        notice.progress(0, 0);
        new Thread(() -> {
            String error = null;
            PrintRunner.Result result = PrintRunner.Result.DONE;
            try {
                if (data == null) throw new Exception("문서를 받지 못했어요");
                try (InputStream in = new FileInputStream(data.getFileDescriptor());
                     OutputStream out = new FileOutputStream(spool)) {
                    byte[] buf = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                try { data.close(); } catch (Exception ignored) { }
                Uri u = Uri.fromFile(spool);
                int count;
                try (ParcelFileDescriptor fd = ParcelFileDescriptor.open(spool, ParcelFileDescriptor.MODE_READ_ONLY);
                     PdfRenderer r = new PdfRenderer(fd)) {
                    count = r.getPageCount();
                }
                List<SheetRenderer.PageRef> pages = new ArrayList<>();
                List<Integer> sel = new ArrayList<>();
                for (int p = 0; p < count; p++) { pages.add(new SheetRenderer.PageRef(u, true, p)); sel.add(p); }
                List<int[]> faces = SheetRenderer.buildSheets(sel, o);
                result = PrintRunner.run(getContentResolver(), getSharedPreferences("settings", MODE_PRIVATE), um, dev, pages, faces, o, new PrintRunner.Callback() {
                    @Override public void progress(int done, int total) {
                        notice.progress(done, total);
                        if (Build.VERSION.SDK_INT >= 24 && total > 0) {
                            main.post(() -> {
                                if (job.isStarted()) {
                                    job.setProgress(done / (float) total);
                                    job.setStatus(done + " / " + total + "면 전송 중");
                                }
                            });
                        }
                    }
                    @Override public boolean cancelled() { return cancel[0] || PrintNotice.stopRequested; }
                    @Override public boolean resetAfter() { return false; }
                });
            } catch (Throwable e) {
                error = e.getMessage() == null ? "인쇄 중 오류가 났어요" : e.getMessage();
            } finally {
                //noinspection ResultOfMethodCallIgnored
                spool.delete();
            }
            final String err = error;
            final PrintRunner.Result res = result;
            if (err != null) notice.finish(false, "오류: " + err);
            else if (res != PrintRunner.Result.DONE) notice.finish(false, "인쇄를 중지했어요. 이미 보낸 면은 인쇄돼요.");
            else notice.finish(true, "프린터에서 출력물을 확인하세요.");
            main.post(() -> {
                cancels.remove(job.getId());
                if (job.isCompleted() || job.isCancelled() || job.isFailed()) return;
                if (err != null) job.fail(err);
                else if (res != PrintRunner.Result.DONE) job.cancel();
                else job.complete();
            });
        }).start();
    }

    /** 다른 앱에서 고른 인쇄 설정 + 이 앱에 저장된 화질 설정 */
    private PrintOptions optionsFor(PrintJobInfo info) {
        PrintOptions o = new PrintOptions();
        o.load(getSharedPreferences("settings", MODE_PRIVATE));
        o.nup = 1; o.orientation = 0; o.scale = 0; o.parity = 0; o.reverse = false; o.collate = true; o.range = "";
        o.copies = Math.max(1, info.getCopies());
        PrintAttributes a = info.getAttributes();
        o.color = a.getColorMode() == PrintAttributes.COLOR_MODE_COLOR;
        o.paper = 0;
        if (a.getMediaSize() != null) {
            String id = a.getMediaSize().getId();
            if (PrintAttributes.MediaSize.JIS_B5.getId().equals(id)) o.paper = 1;
            else if (PrintAttributes.MediaSize.ISO_A5.getId().equals(id)) o.paper = 2;
            else if (PrintAttributes.MediaSize.NA_LETTER.getId().equals(id)) o.paper = 3;
            else if (PrintAttributes.MediaSize.NA_LEGAL.getId().equals(id)) o.paper = 4;
        }
        o.duplex = 0;
        if (Build.VERSION.SDK_INT >= 23) {
            int d = a.getDuplexMode();
            o.duplex = d == PrintAttributes.DUPLEX_MODE_LONG_EDGE ? 1 : d == PrintAttributes.DUPLEX_MODE_SHORT_EDGE ? 2 : 0;
        }
        return o;
    }

    @Override
    public void onDestroy() {
        for (boolean[] f : cancels.values()) f[0] = true;
        super.onDestroy();
    }
}
