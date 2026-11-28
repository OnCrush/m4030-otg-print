package com.otgprint.m4030;

import android.graphics.Bitmap;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** 프린터 언어(PCL / PostScript)별 출력기의 공통 부분: 버퍼링해서 USB로 전송 */
public abstract class PrinterWriter {
    public interface Cancel { boolean isCancelled(); }

    protected final UsbPrinter usb;
    /** PJL 명령(작업 시작/끝 표시)을 쓸지 */
    protected final boolean pjl;
    private final byte[] buf = new byte[32768];
    private int bufLen = 0;

    protected PrinterWriter(UsbPrinter usb, boolean pjl) {
        this.usb = usb;
        this.pjl = pjl;
    }

    public static PrinterWriter create(PrinterProfile p, UsbPrinter usb) {
        return p.lang == PrinterProfile.LANG_PS ? new PsWriter(usb, p.pjl) : new PclWriter(usb, p.pjl);
    }

    protected void raw(byte[] b, int off, int len) throws IOException {
        if (len > buf.length - bufLen) flush();
        if (len > buf.length) { usb.write(b, off, len); return; }
        System.arraycopy(b, off, buf, bufLen, len);
        bufLen += len;
    }

    protected void raw1(int b) throws IOException {
        if (bufLen == buf.length) flush();
        buf[bufLen++] = (byte) b;
    }

    protected void str(String s) throws IOException {
        byte[] b = s.getBytes(StandardCharsets.US_ASCII);
        raw(b, 0, b.length);
    }

    public void flush() throws IOException {
        if (bufLen > 0) { usb.write(buf, 0, bufLen); bufLen = 0; }
    }

    /** 컬러 한 줄: 밝기(감마)와 토너 절약을 적용해 RGB 바이트로 (투명 = 흰색) */
    static final class Rgb {
        private final int[] lut = new int[256];
        Rgb(PrintOptions o) {
            float g = o.gamma();
            for (int i = 0; i < 256; i++) {
                int v = Math.round(255f * (float) Math.pow(i / 255f, g));
                if (o.tonerSave) v = 255 - (255 - v) / 2;      // 토너 절약: 색을 절반 농도로
                lut[i] = v;
            }
        }
        /** px → out[0..3w) (cmy=true 면 255-값: 0 이 흰색) */
        void row(int[] px, int w, byte[] out, boolean cmy) {
            int o = 0;
            for (int x = 0; x < w; x++) {
                int c = px[x], a = (c >>> 24) & 0xFF;
                for (int sh = 16; sh >= 0; sh -= 8) {
                    int v = (c >> sh) & 0xFF;
                    v = (v * a + 255 * (255 - a)) / 255;
                    v = lut[v];
                    out[o++] = (byte) (cmy ? 255 - v : v);
                }
            }
        }
    }

    public abstract void beginJob(PrintOptions o) throws IOException;
    /** bmp = 인쇄 가능 영역 크기의 흰 배경 비트맵 */
    public abstract void page(Bitmap bmp, PrintOptions o, Cancel cancel) throws IOException;
    public abstract void blankPage() throws IOException;
    public abstract void endJob() throws IOException;
    /** 멈춤/반복 출력 시 단독으로 보내는 초기화 명령 */
    public abstract void sendReset() throws IOException;
}
