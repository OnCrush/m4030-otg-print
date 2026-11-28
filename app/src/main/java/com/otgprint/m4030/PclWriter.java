package com.otgprint.m4030;

import android.graphics.Bitmap;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * 비트맵을 PCL5 흑백 래스터로 변환해 프린터로 보낸다.
 * 작업 시작/끝에 PJL UEL 을 넣어 프린터가 작업 종료를 확실히 인식하게 한다
 * (첫 페이지 무한 반복 인쇄를 막는 핵심).
 */
public class PclWriter {
    public static final int DPI = 300;
    /** 인쇄 가능 영역의 위쪽 시작 위치 (1/300 인치) */
    static final int TOP_OFFSET = 50;
    private static final byte ESC = 0x1B;

    public interface Cancel { boolean isCancelled(); }

    private final UsbPrinter usb;
    private final byte[] buf = new byte[32768];
    private int bufLen = 0;

    public PclWriter(UsbPrinter usb) { this.usb = usb; }

    private void raw(byte[] b, int off, int len) throws IOException {
        if (len > buf.length - bufLen) flush();
        if (len > buf.length) { usb.write(b, off, len); return; }
        System.arraycopy(b, off, buf, bufLen, len);
        bufLen += len;
    }

    private void str(String s) throws IOException {
        byte[] b = s.getBytes(StandardCharsets.US_ASCII);
        raw(b, 0, b.length);
    }

    private void esc(String s) throws IOException {
        raw(new byte[]{ESC}, 0, 1);
        str(s);
    }

    public void flush() throws IOException {
        if (bufLen > 0) { usb.write(buf, 0, bufLen); bufLen = 0; }
    }

    /**
     * @param paperCode PCL 용지 코드 (A4=26, Letter=2 …)
     * @param duplexMode 0 = 단면, 1 = 양면(긴 쪽), 2 = 양면(짧은 쪽)
     */
    public void beginJob(int paperCode, int duplexMode) throws IOException {
        esc("%-12345X");
        str("@PJL\r\n");
        str("@PJL JOB NAME=\"OTGPrint\"\r\n");
        str("@PJL SET COPIES=1\r\n");
        str("@PJL SET RESOLUTION=" + DPI + "\r\n");
        str("@PJL SET DUPLEX=" + (duplexMode != 0 ? "ON" : "OFF") + "\r\n");
        if (duplexMode != 0) str("@PJL SET BINDING=" + (duplexMode == 2 ? "SHORTEDGE" : "LONGEDGE") + "\r\n");
        str("@PJL ENTER LANGUAGE=PCL\r\n");
        esc("E");                          // 리셋
        esc("&l" + paperCode + "A");       // 용지 크기
        esc("&l0O");                       // 세로 (가로 내용은 앱에서 회전해서 보냄)
        esc("&l1X");                       // 1부 (부수는 앱에서 반복 전송)
        esc("&l" + duplexMode + "S");      // 0 단면 / 1 긴 쪽 / 2 짧은 쪽
        esc("&l0E");                       // 위 여백 0
        esc("&u" + DPI + "D");             // 단위 1/300 인치
        esc("*t" + DPI + "R");             // 래스터 해상도
    }

    public void endJob() throws IOException {
        esc("E");
        esc("%-12345X");
        str("@PJL EOJ NAME=\"OTGPrint\"\r\n");
        esc("%-12345X");
        flush();
    }

    /** 작업 도중 취소/멈춤 상태를 정리할 때 단독으로 보내는 리셋 명령 */
    public void sendReset() throws IOException {
        esc("%-12345X");
        esc("E");
        esc("%-12345X");
        flush();
    }

    /** 빈 페이지 (양면 + 여러 부 인쇄 시 홀수 페이지 보정) */
    public void blankPage() throws IOException {
        str("\f");
    }

    /**
     * @param bmp PAGE_W x PAGE_H ARGB 비트맵 (흰 배경)
     * @param dither true 면 사진용 오차확산, false 면 문서용 임계값
     * @param threshold 0~255, 이보다 어두우면 검정 (문서 모드)
     */
    public void page(Bitmap bmp, boolean dither, int threshold, float gamma, boolean tonerSave, Cancel cancel) throws IOException {
        int w = bmp.getWidth(), h = bmp.getHeight();
        int rowBytes = (w + 7) / 8;
        byte[] row = new byte[rowBytes];
        byte[] packed = new byte[rowBytes + rowBytes / 128 + 4];
        int[] px = new int[w];
        Mono mono = new Mono(w, dither, threshold, gamma, tonerSave);

        esc("*p0x" + TOP_OFFSET + "Y");
        esc("*r" + w + "S");
        esc("*r" + h + "T");
        esc("*b2M");              // TIFF PackBits 압축
        esc("*r1A");              // 현재 위치에서 래스터 시작

        for (int y = 0; y < h; y++) {
            if ((y & 63) == 0 && cancel != null && cancel.isCancelled()) break;
            bmp.getPixels(px, 0, w, 0, y, w, 1);
            mono.row(px, row);
            int len = rowBytes;
            while (len > 0 && row[len - 1] == 0) len--;   // 오른쪽 흰 부분 생략
            int n = len == 0 ? 0 : packBits(row, len, packed);
            esc("*b" + n + "W");
            if (n > 0) raw(packed, 0, n);
        }
        esc("*rB");
        str("\f");
        flush();
    }

    /** 밝기 단계(0=가장 어둡게 ~ 8=가장 밝게) → 감마 값 */
    public static final float[] GAMMAS = {1.3f, 1.15f, 1.0f, 0.85f, 0.72f, 0.62f, 0.53f, 0.45f, 0.38f};
    public static final int DEFAULT_LEVEL = 4;

    /** 미리보기용: 비트맵을 실제 인쇄될 흑백 점으로 바꾼다 */
    public static void binarizeInPlace(Bitmap b, boolean dither, int threshold, float gamma, boolean tonerSave) {
        int w = b.getWidth(), h = b.getHeight();
        int[] px = new int[w];
        byte[] row = new byte[(w + 7) / 8];
        Mono m = new Mono(w, dither, threshold, gamma, tonerSave);
        for (int y = 0; y < h; y++) {
            b.getPixels(px, 0, w, 0, y, w, 1);
            m.row(px, row);
            for (int x = 0; x < w; x++)
                px[x] = (row[x >> 3] & (0x80 >> (x & 7))) != 0 ? 0xFF000000 : 0xFFFFFFFF;
            b.setPixels(px, 0, w, 0, y, w, 1);
        }
    }

    /** 한 줄씩 회색 → 흑백 비트 변환 (오차확산 상태 유지) */
    static final class Mono {
        private final int w, lo;
        private final boolean dither, tonerSave;
        private int[] err, nextErr;
        private int y = 0;
        /** 중간 톤 밝기 보정표 (레이저 점 번짐 보정) */
        private final int[] lut = new int[256];

        Mono(int w, boolean dither, int threshold, float gamma, boolean tonerSave) {
            this.w = w; this.dither = dither; this.tonerSave = tonerSave;
            for (int i = 0; i < 256; i++) lut[i] = Math.round(255f * (float) Math.pow(i / 255f, gamma));
            this.lo = dither ? -1 : threshold - 105;
            err = new int[w + 2]; nextErr = new int[w + 2];
        }

        /** px 한 줄을 row 비트(1=검정)로 채운다 */
        void row(int[] px, byte[] row) {
            java.util.Arrays.fill(row, (byte) 0);
            java.util.Arrays.fill(nextErr, 0);
            // 사진 모드: 전체 오차확산 / 자동 모드: 진한 글자·흰 배경은 그대로, 중간 톤만 망점
            int hi = dither ? 256 : 228;
            for (int x = 0; x < w; x++) {
                int g0 = gray(px[x]);
                if (g0 <= lo) { row[x >> 3] |= (byte) (0x80 >> (x & 7)); continue; }
                if (g0 >= hi) continue;
                int g = lut[g0] + err[x + 1] / 16;
                int out = g < 128 ? 0 : 255;
                if (out == 0) row[x >> 3] |= (byte) (0x80 >> (x & 7));
                int e = g - out;
                err[x + 2] += e * 7;
                nextErr[x] += e * 3;
                nextErr[x + 1] += e * 5;
                nextErr[x + 2] += e;
            }
            int[] t = err; err = nextErr; nextErr = t;
            if (tonerSave) {
                // 토너 절약: 체크무늬로 검은 점의 절반만 찍음
                byte mask = (byte) ((y & 1) == 0 ? 0xAA : 0x55);
                for (int i = 0; i < row.length; i++) row[i] &= mask;
            }
            y++;
        }
    }

    private static int gray(int c) {
        int a = (c >>> 24) & 0xFF;
        int r = (c >> 16) & 0xFF, g = (c >> 8) & 0xFF, b = c & 0xFF;
        int v = (r * 299 + g * 587 + b * 114) / 1000;
        return (v * a + 255 * (255 - a)) / 255;      // 투명 부분은 흰색
    }

    static int packBits(byte[] in, int len, byte[] out) {
        int i = 0, o = 0;
        while (i < len) {
            int run = 1;
            while (i + run < len && run < 128 && in[i + run] == in[i]) run++;
            if (run >= 3) {
                out[o++] = (byte) (1 - run);
                out[o++] = in[i];
                i += run;
            } else {
                int start = i, lit = 0;
                while (i < len && lit < 128) {
                    if (i + 2 < len && in[i] == in[i + 1] && in[i] == in[i + 2]) break;
                    i++; lit++;
                }
                out[o++] = (byte) (lit - 1);
                System.arraycopy(in, start, out, o, lit);
                o += lit;
            }
        }
        return o;
    }
}
