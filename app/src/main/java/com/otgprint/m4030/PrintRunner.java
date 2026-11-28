package com.otgprint.m4030;

import android.content.ContentResolver;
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

    public static Result run(ContentResolver cr, UsbManager um, UsbDevice dev, List<SheetRenderer.PageRef> pages,
                             List<int[]> faces, PrintOptions o, Callback cb) throws Exception {
        synchronized (LOCK) {
            Bitmap bmp = null;
            try (UsbPrinter usb = UsbPrinter.open(um, dev);
                 SheetRenderer sr = new SheetRenderer(cr)) {
                PclWriter pcl = new PclWriter(usb);
                bmp = Bitmap.createBitmap(o.printW(), o.printH(), Bitmap.Config.ARGB_8888);
                final int total = faces.size() * o.copies;
                int done = 0;
                cb.progress(0, total);
                pcl.beginJob(o.paperCode(), o.duplex);
                if (o.effectiveCollate()) {
                    outer:
                    for (int c = 0; c < o.copies; c++) {
                        for (int[] f : faces) {
                            if (cb.cancelled()) break outer;
                            sr.renderSheet(pages, f, o, bmp);
                            pcl.page(bmp, o.photo, o.threshold(), o.gamma(), o.tonerSave, cb::cancelled);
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
                            pcl.page(bmp, o.photo, o.threshold(), o.gamma(), o.tonerSave, cb::cancelled);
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
}
