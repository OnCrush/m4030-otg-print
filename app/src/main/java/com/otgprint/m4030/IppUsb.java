package com.otgprint.m4030;

import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;

import java.io.Closeable;
import java.io.IOException;

/**
 * IPP-over-USB 전송 (USB 프린터 클래스 7 / 서브클래스 1 / 프로토콜 4).
 * HTTP 요청은 bulk OUT 으로 쓰고, 응답은 bulk IN 에서 읽는다.
 */
public class IppUsb implements IppClient.Transport, Closeable {
    private final UsbDeviceConnection conn;
    private final UsbInterface intf;
    private final UsbEndpoint out, in;

    private IppUsb(UsbDeviceConnection c, UsbInterface i, UsbEndpoint o, UsbEndpoint n) {
        conn = c; intf = i; out = o; in = n;
    }

    private static UsbInterface find(UsbDevice d) {
        for (int i = 0; i < d.getInterfaceCount(); i++) {
            UsbInterface it = d.getInterface(i);
            if (it.getInterfaceClass() == UsbConstants.USB_CLASS_PRINTER && it.getInterfaceSubclass() == 1
                    && it.getInterfaceProtocol() == 4 && ep(it, UsbConstants.USB_DIR_OUT) != null
                    && ep(it, UsbConstants.USB_DIR_IN) != null) return it;
        }
        return null;
    }

    private static UsbEndpoint ep(UsbInterface it, int dir) {
        for (int e = 0; e < it.getEndpointCount(); e++) {
            UsbEndpoint p = it.getEndpoint(e);
            if (p.getType() == UsbConstants.USB_ENDPOINT_XFER_BULK && p.getDirection() == dir) return p;
        }
        return null;
    }

    /** 이 장치가 IPP-over-USB(드라이버 없는 인쇄)를 지원하는지 */
    public static boolean supported(UsbDevice d) { return d != null && find(d) != null; }

    public static IppUsb open(UsbManager m, UsbDevice d) throws IOException {
        UsbInterface it = find(d);
        if (it == null) throw new IOException("이 프린터는 IPP-over-USB를 지원하지 않아요");
        UsbDeviceConnection c = m.openDevice(d);
        if (c == null) throw new IOException("USB 장치를 열 수 없어요 (권한 확인)");
        if (!c.claimInterface(it, true)) { c.close(); throw new IOException("USB 인터페이스 점유 실패"); }
        // 일부 기기는 대체 설정(alternate setting)을 골라야 IPP 가 켜짐
        try { if (android.os.Build.VERSION.SDK_INT >= 21) c.setInterface(it); } catch (Exception ignored) { }
        IppUsb u = new IppUsb(c, it, ep(it, UsbConstants.USB_DIR_OUT), ep(it, UsbConstants.USB_DIR_IN));
        u.drain();
        return u;
    }

    /** 이전 연결에서 남은 응답 찌꺼기 비우기 */
    private void drain() {
        byte[] b = new byte[16384];
        for (int i = 0; i < 8; i++) if (conn.bulkTransfer(in, b, b.length, 50) <= 0) break;
    }

    @Override
    public void write(byte[] b, int off, int len) throws IOException {
        int pos = off, end = off + len;
        while (pos < end) {
            int n = Math.min(16384, end - pos);
            int r = -1;
            for (int t = 0; t < 3 && r < 0; t++) r = conn.bulkTransfer(out, b, pos, n, 60000);
            if (r < 0) throw new IOException("USB 전송 실패 (프린터 응답 없음)");
            pos += r;
        }
    }

    @Override
    public int read(byte[] b, int off, int len, int timeoutMs) {
        int r = conn.bulkTransfer(in, b, off, Math.min(len, 16384), timeoutMs);
        return Math.max(r, 0);   // 시간 초과(-1)는 0으로
    }

    @Override
    public void close() {
        try { conn.releaseInterface(intf); } catch (Exception ignored) { }
        conn.close();
    }
}
