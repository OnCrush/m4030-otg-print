package com.otgprint.m4030;

import android.graphics.Bitmap;

import java.io.IOException;
import java.util.Locale;

/**
 * PostScript 출력 (실험실 기능).
 * 페이지마다 300dpi 이미지 하나(흑백 1비트 또는 컬러 RGB 8비트)를 RunLength + ASCII85 로 압축해 보낸다.
 */
public class PsWriter extends PrinterWriter {
    private static final int ESC = 0x1B;
    private int pages = 0;

    public PsWriter(UsbPrinter usb, boolean pjl) { super(usb, pjl); }

    private static String pt(float dots) { return String.format(Locale.US, "%.2f", dots * 72f / PclWriter.DPI); }

    private void uel() throws IOException { raw1(ESC); str("%-12345X"); }

    @Override
    public void beginJob(PrintOptions o) throws IOException {
        if (pjl) {
            uel();
            str("@PJL JOB NAME=\"OTGPrint\"\r\n");
            str("@PJL ENTER LANGUAGE=POSTSCRIPT\r\n");
        }
        str("%!PS-Adobe-3.0\n%%Creator: OTG Print\n%%LanguageLevel: 2\n%%EndComments\n");
        str("<< /PageSize [" + pt(o.physW()) + " " + pt(o.physH()) + "] /Duplex " + (o.duplex != 0)
                + " /Tumble " + (o.duplex == 2) + " /NumCopies 1 >> setpagedevice\n");
    }

    @Override
    public void page(Bitmap bmp, PrintOptions o, Cancel cancel) throws IOException {
        int w = bmp.getWidth(), h = bmp.getHeight();
        boolean color = o.color;
        int rowBytes = color ? w * 3 : (w + 7) / 8;
        pages++;
        // 인쇄 가능 영역을 용지 위 같은 자리에 놓음 (PS 원점은 왼쪽 아래)
        float x0 = PrintOptions.LEFT_OFFSET, y0 = o.physH() - PclWriter.TOP_OFFSET - h;
        str("%%Page: " + pages + " " + pages + "\ngsave\n" + pt(x0) + " " + pt(y0) + " translate "
                + pt(w) + " " + pt(h) + " scale\n" + (color ? "/DeviceRGB" : "/DeviceGray") + " setcolorspace\n");
        str("<< /ImageType 1 /Width " + w + " /Height " + h
                + (color ? " /BitsPerComponent 8 /Decode [0 1 0 1 0 1]" : " /BitsPerComponent 1 /Decode [1 0]")
                + " /ImageMatrix [" + w + " 0 0 -" + h + " 0 " + h + "]"
                + " /DataSource currentfile /ASCII85Decode filter /RunLengthDecode filter >> image\n");

        byte[] row = new byte[rowBytes];
        byte[] packed = new byte[rowBytes + rowBytes / 128 + 4];
        int[] px = new int[w];
        PclWriter.Mono mono = color ? null : new PclWriter.Mono(w, o.photo, o.threshold(), o.gamma(), o.tonerSave);
        Rgb rgb = color ? new Rgb(o) : null;
        A85 a85 = new A85();
        boolean stop = false;
        for (int y = 0; y < h; y++) {
            // 이미지 데이터는 끝까지 보내야 하므로, 중지되면 나머지는 흰 줄로 채움
            if (!stop && (y & 63) == 0 && cancel != null && cancel.isCancelled()) stop = true;
            if (stop) {
                java.util.Arrays.fill(row, color ? (byte) 0xFF : (byte) 0);   // 흰 줄
            } else {
                bmp.getPixels(px, 0, w, 0, y, w, 1);
                if (color) rgb.row(px, w, row, false);
                else mono.row(px, row);
            }
            int n = PclWriter.packBits(row, rowBytes, packed);
            for (int i = 0; i < n; i++) a85.put(packed[i] & 0xFF);
        }
        a85.put(128);   // RunLength 끝 표시
        a85.finish();
        str("\ngrestore\nshowpage\n");
        flush();
    }

    @Override
    public void blankPage() throws IOException { str("showpage\n"); }

    @Override
    public void endJob() throws IOException {
        str("%%EOF\n");
        if (pjl) {
            uel();
            str("@PJL EOJ NAME=\"OTGPrint\"\r\n");
            uel();
        } else {
            raw1(0x04);   // Ctrl-D: PostScript 작업 끝
        }
        flush();
    }

    @Override
    public void sendReset() throws IOException {
        raw1(0x04);
        uel();
        raw1(0x04);
        flush();
    }

    /** ASCII85 스트리밍 인코더 (64자마다 줄바꿈) */
    private final class A85 {
        private long tuple = 0;
        private int count = 0, col = 0;
        private final byte[] out = new byte[5];

        void put(int b) throws IOException {
            tuple = (tuple << 8) | b;
            if (++count == 4) { emit(4); tuple = 0; count = 0; }
        }

        private void emit(int n) throws IOException {
            if (n == 4 && tuple == 0) { ch('z'); return; }
            long v = tuple;
            for (int i = 4; i >= 0; i--) { out[i] = (byte) (v % 85 + 33); v /= 85; }
            for (int i = 0; i <= n; i++) ch(out[i]);
        }

        private void ch(int c) throws IOException {
            raw1(c);
            if (++col == 64) { raw1('\n'); col = 0; }
        }

        void finish() throws IOException {
            if (count > 0) {
                int n = count;
                for (int i = count; i < 4; i++) tuple <<= 8;
                emit(n == 4 ? 4 : n);
                if (n < 4) { /* emit 가 n+1 글자만 씀 */ }
                tuple = 0; count = 0;
            }
            raw1('~');
            raw1('>');
        }
    }
}
