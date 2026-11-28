package com.otgprint.m4030;

import android.graphics.Bitmap;

import java.io.IOException;

/**
 * 비트맵을 PCL5 래스터로 변환해 프린터로 보낸다. (M4030ND 기본 방식 = 흑백, 컬러 프린터는 PCL5c 컬러)
 * 작업 시작/끝에 PJL UEL 을 넣어 프린터가 작업 종료를 확실히 인식하게 한다
 * (첫 페이지 무한 반복 인쇄를 막는 핵심).
 */
public class PclWriter extends PrinterWriter {
    public static final int DPI = 300;
    /** 인쇄 가능 영역의 위쪽 시작 위치 (1/300 인치) */
    static final int TOP_OFFSET = 50;
    private static final int ESC = 0x1B;

    public PclWriter(UsbPrinter usb, boolean pjl) { super(usb, pjl); }

    private void esc(String s) throws IOException {
        raw1(ESC);
        str(s);
    }

    @Override
    public void beginJob(PrintOptions o) throws IOException {
        esc("%-12345X");
        if (pjl) {
            str("@PJL\r\n");
            str("@PJL JOB NAME=\"OTGPrint\"\r\n");
            str("@PJL SET COPIES=1\r\n");
            str("@PJL SET RESOLUTION=" + DPI + "\r\n");
            str("@PJL SET DUPLEX=" + (o.duplex != 0 ? "ON" : "OFF") + "\r\n");
            if (o.duplex != 0) str("@PJL SET BINDING=" + (o.duplex == 2 ? "SHORTEDGE" : "LONGEDGE") + "\r\n");
            if (o.color) str("@PJL SET RENDERMODE=COLOR\r\n");   // 컬러 레이저 (흑백 인쇄 때는 보내지 않음: M4030ND 동작 그대로)
            str("@PJL ENTER LANGUAGE=PCL\r\n");
        }
        esc("E");                          // 리셋
        esc("&l" + o.paperCode() + "A");   // 용지 크기
        esc("&l0O");                       // 세로 (가로 내용은 앱에서 회전해서 보냄)
        esc("&l1X");                       // 1부 (부수는 앱에서 반복 전송)
        esc("&l" + o.duplex + "S");        // 0 단면 / 1 긴 쪽 / 2 짧은 쪽
        esc("&l0E");                       // 위 여백 0
        esc("&u" + DPI + "D");             // 단위 1/300 인치
        esc("*t" + DPI + "R");             // 래스터 해상도
    }

    @Override
    public void endJob() throws IOException {
        esc("E");
        esc("%-12345X");
        if (pjl) {
            str("@PJL EOJ NAME=\"OTGPrint\"\r\n");
            esc("%-12345X");
        }
        flush();
    }

    @Override
    public void sendReset() throws IOException {
        esc("%-12345X");
        esc("E");
        esc("%-12345X");
        flush();
    }

    @Override
    public void blankPage() throws IOException { str("\f"); }

    @Override
    public void page(Bitmap bmp, PrintOptions o, Cancel cancel) throws IOException {
        if (o.color) { colorPage(bmp, o, cancel); return; }
        int w = bmp.getWidth(), h = bmp.getHeight();
        int rowBytes = (w + 7) / 8;
        byte[] row = new byte[rowBytes];
        byte[] packed = new byte[rowBytes + rowBytes / 128 + 4];
        int[] px = new int[w];
        Mono mono = new Mono(w, o.photo, o.threshold(), o.gamma(), o.tonerSave);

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

    /**
     * PCL5c 컬러 래스터: CMY 24비트 직접 픽셀 (ESC*v6W).
     * CMY 는 0 이 흰색이라, 줄 오른쪽 흰 부분을 생략하거나 빈 줄을 보내도 흰색으로 찍힌다.
     */
    private void colorPage(Bitmap bmp, PrintOptions o, Cancel cancel) throws IOException {
        int w = bmp.getWidth(), h = bmp.getHeight();
        int rowBytes = w * 3;
        byte[] row = new byte[rowBytes];
        byte[] packed = new byte[rowBytes + rowBytes / 128 + 4];
        int[] px = new int[w];
        Rgb rgb = new Rgb(o);

        esc("*v6W");
        raw(new byte[]{1, 3, 8, 8, 8, 8}, 0, 6);   // CMY, 픽셀 직접 지정, 8비트 ×3
        esc("*p0x" + TOP_OFFSET + "Y");
        esc("*r" + w + "S");
        esc("*r" + h + "T");
        esc("*b2M");
        esc("*r1A");
        for (int y = 0; y < h; y++) {
            if ((y & 63) == 0 && cancel != null && cancel.isCancelled()) break;
            bmp.getPixels(px, 0, w, 0, y, w, 1);
            rgb.row(px, w, row, true);
            int len = rowBytes;
            while (len > 0 && row[len - 1] == 0) len--;
            int n = len == 0 ? 0 : packBits(row, len, packed);
            esc("*b" + n + "W");
            if (n > 0) raw(packed, 0, n);
        }
        esc("*rB");
        str("\f");
        flush();
    }

    // ---------------- 흑백 변환 (PCL/PS/미리보기 공용) ----------------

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

    /** TIFF PackBits (PostScript RunLengthDecode 와도 호환: 길이 바이트 128 은 쓰지 않음) */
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
