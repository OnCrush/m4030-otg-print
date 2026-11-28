package com.otgprint.m4030;

import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;

import java.io.Closeable;
import java.io.IOException;

/** USB 프린터 클래스(7) 장치에 bulk OUT 으로 원시 데이터를 보낸다. */
public class UsbPrinter implements Closeable {
    private static final int CHUNK = 4096;
    private static final int TIMEOUT_MS = 60000;
    private static final int RETRIES = 3;

    private final UsbDeviceConnection conn;
    private final UsbInterface intf;
    private final UsbEndpoint out;

    private UsbPrinter(UsbDeviceConnection c, UsbInterface i, UsbEndpoint e) {
        conn = c; intf = i; out = e;
    }

    /** 연결된 장치 중 프린터를 찾는다. 없으면 null. */
    public static UsbDevice findPrinter(UsbManager m) {
        UsbDevice samsung = null;
        for (UsbDevice d : m.getDeviceList().values()) {
            if (findPrinterInterface(d) != null) return d;
            if (d.getVendorId() == 0x04E8) samsung = d;
        }
        return samsung;
    }

    private static UsbInterface findPrinterInterface(UsbDevice d) {
        for (int i = 0; i < d.getInterfaceCount(); i++) {
            UsbInterface it = d.getInterface(i);
            if (it.getInterfaceClass() == UsbConstants.USB_CLASS_PRINTER && findBulkOut(it) != null) return it;
        }
        return null;
    }

    private static UsbEndpoint findBulkOut(UsbInterface it) {
        for (int e = 0; e < it.getEndpointCount(); e++) {
            UsbEndpoint ep = it.getEndpoint(e);
            if (ep.getType() == UsbConstants.USB_ENDPOINT_XFER_BULK
                    && ep.getDirection() == UsbConstants.USB_DIR_OUT) return ep;
        }
        return null;
    }

    public static UsbPrinter open(UsbManager m, UsbDevice d) throws IOException {
        UsbInterface it = findPrinterInterface(d);
        if (it == null) {
            // 프린터 클래스가 아닌 경우 bulk OUT 이 있는 첫 인터페이스 사용
            for (int i = 0; i < d.getInterfaceCount() && it == null; i++) {
                if (findBulkOut(d.getInterface(i)) != null) it = d.getInterface(i);
            }
        }
        if (it == null) throw new IOException("프린터 USB 인터페이스를 찾지 못했습니다");
        UsbDeviceConnection c = m.openDevice(d);
        if (c == null) throw new IOException("USB 장치를 열 수 없습니다 (권한 확인)");
        if (!c.claimInterface(it, true)) {
            c.close();
            throw new IOException("USB 인터페이스 점유 실패");
        }
        return new UsbPrinter(c, it, findBulkOut(it));
    }

    public void write(byte[] data, int off, int len) throws IOException {
        int pos = off, end = off + len;
        while (pos < end) {
            int n = Math.min(CHUNK, end - pos);
            int r = -1;
            for (int t = 0; t < RETRIES && r < 0; t++) {
                r = conn.bulkTransfer(out, data, pos, n, TIMEOUT_MS);
            }
            if (r < 0) throw new IOException("USB 전송 실패 (프린터 응답 없음)");
            pos += r;
        }
    }

    /**
     * IEEE 1284 Device ID (프린터 자기소개 문자열) 읽기.
     * 예: "MFG:Samsung;CMD:PCL5E,PCL6,POSTSCRIPT,PJL;MDL:M4030 Series;"
     * 실패하면 빈 문자열.
     */
    public String readDeviceId() {
        try {
            byte[] buf = new byte[1024];
            int index = (intf.getId() << 8) | intf.getAlternateSetting();
            int n = conn.controlTransfer(0xA1, 0, 0, index, buf, buf.length, 2000);
            if (n < 3) return "";
            int len = ((buf[0] & 0xFF) << 8) | (buf[1] & 0xFF);
            if (len > n || len < 2) len = n;
            return new String(buf, 2, len - 2, java.nio.charset.StandardCharsets.ISO_8859_1).trim();
        } catch (Exception e) {
            return "";
        }
    }

    @Override
    public void close() {
        try { conn.releaseInterface(intf); } catch (Exception ignored) { }
        conn.close();
    }
}
