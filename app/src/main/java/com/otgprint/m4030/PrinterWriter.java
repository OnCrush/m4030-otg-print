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

    public abstract void beginJob(PrintOptions o) throws IOException;
    /** bmp = 인쇄 가능 영역 크기의 흰 배경 비트맵 */
    public abstract void page(Bitmap bmp, PrintOptions o, Cancel cancel) throws IOException;
    public abstract void blankPage() throws IOException;
    public abstract void endJob() throws IOException;
    /** 멈춤/반복 출력 시 단독으로 보내는 초기화 명령 */
    public abstract void sendReset() throws IOException;
}
