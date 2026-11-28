package com.otgprint.m4030;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

/**
 * PWG Raster (PWG 5102.4) 작성기. IPP Everywhere 프린터의 표준 이미지 형식.
 * 파일 = "RaS2" + 페이지마다 [1796바이트 머리글 + 압축된 줄 데이터].
 * 색: sgray_8 (1바이트, 255=흰색) 또는 srgb_8 (3바이트).
 */
public class PwgRaster {
    public static final int CS_SGRAY = 18, CS_SRGB = 19;

    private final IppClient.Sink out;
    private final int bpp;          // 1 또는 3
    private final int colorSpace;
    private final int width, height, dpi, totalPages;
    private final float pageWpt, pageHpt;
    private final String mediaName;
    private final boolean duplex, tumble;
    private int pageNo = 0;

    // 줄 압축용
    private final byte[] prev, packed;
    private int repeat = 0;
    private boolean havePrev = false;

    public PwgRaster(IppClient.Sink out, boolean color, int width, int height, int dpi,
                     float pageWpt, float pageHpt, String mediaName, int duplexMode, int totalPages) throws IOException {
        this.out = out;
        this.bpp = color ? 3 : 1;
        this.colorSpace = color ? CS_SRGB : CS_SGRAY;
        this.width = width;
        this.height = height;
        this.dpi = dpi;
        this.pageWpt = pageWpt;
        this.pageHpt = pageHpt;
        this.mediaName = mediaName;
        this.duplex = duplexMode != 0;
        this.tumble = duplexMode == 2;
        this.totalPages = totalPages;
        prev = new byte[width * bpp];
        packed = new byte[width * bpp + width + 16];
        out.write("RaS2".getBytes(StandardCharsets.US_ASCII), 0, 4);
    }

    public int bytesPerPixel() { return bpp; }

    /** 새 페이지 머리글 */
    public void beginPage() throws IOException {
        pageNo++;
        ByteBuffer h = ByteBuffer.allocate(1796);   // 기본 big-endian, 0으로 채워짐
        putStr(h, 0, "PwgRaster");
        putStr(h, 256, "");                          // PrintContentOptimize
        h.putInt(272, duplex ? 1 : 0);
        h.putInt(276, dpi);
        h.putInt(280, dpi);
        h.putInt(340, 1);                            // NumCopies
        h.putInt(352, Math.round(pageWpt));
        h.putInt(356, Math.round(pageHpt));
        h.putInt(368, tumble ? 1 : 0);
        h.putInt(372, width);
        h.putInt(376, height);
        h.putInt(384, 8);                            // BitsPerColor
        h.putInt(388, 8 * bpp);                      // BitsPerPixel
        h.putInt(392, width * bpp);                  // BytesPerLine
        h.putInt(396, 0);                            // chunky
        h.putInt(400, colorSpace);
        h.putInt(420, bpp);                          // NumColors
        h.putInt(452, totalPages);                   // TotalPageCount
        h.putInt(456, 1);                            // CrossFeedTransform
        h.putInt(460, 1);                            // FeedTransform
        h.putInt(480, 0xFFFFFF);                     // AlternatePrimary (흰색)
        h.putInt(484, 0);                            // PrintQuality (기본)
        putStr(h, 1668, "");                         // RenderingIntent
        putStr(h, 1732, mediaName);                  // PageSizeName
        out.write(h.array(), 0, 1796);
        havePrev = false;
        repeat = 0;
    }

    private static void putStr(ByteBuffer h, int off, String s) {
        byte[] b = s.getBytes(StandardCharsets.US_ASCII);
        for (int i = 0; i < b.length && i < 63; i++) h.put(off + i, b[i]);
    }

    /** 한 줄 (width * bpp 바이트). 같은 줄이 이어지면 반복 횟수로 묶음 */
    public void line(byte[] row) throws IOException {
        if (havePrev && repeat < 255 && java.util.Arrays.equals(row, prev)) {
            repeat++;
            return;
        }
        flushLine();
        System.arraycopy(row, 0, prev, 0, prev.length);
        havePrev = true;
        repeat = 0;
    }

    /** 흰 줄 n개 */
    public void blankLines(int n, byte[] scratch) throws IOException {
        java.util.Arrays.fill(scratch, (byte) 0xFF);
        for (int i = 0; i < n; i++) line(scratch);
    }

    public void endPage() throws IOException {
        flushLine();
        havePrev = false;
    }

    private void flushLine() throws IOException {
        if (!havePrev) return;
        packed[0] = (byte) repeat;                  // 반복 횟수 - 1
        int n = 1 + encode(prev, packed, 1);
        out.write(packed, 0, n);
    }

    /** 색 값 단위 PackBits 비슷한 압축: 0~127 = 다음 색을 (n+1)번, 129~255 = (257-n)개 색을 그대로 */
    private int encode(byte[] in, byte[] o, int start) {
        int px = in.length / bpp, i = 0, w = start;
        while (i < px) {
            int run = 1;
            while (i + run < px && run < 128 && same(in, i, i + run)) run++;
            if (run > 1 || i == px - 1) {
                o[w++] = (byte) (run - 1);
                System.arraycopy(in, i * bpp, o, w, bpp);
                w += bpp;
                i += run;
            } else {
                int lit = 1;
                while (i + lit < px && lit < 128 && !(i + lit + 1 < px && same(in, i + lit, i + lit + 1))) lit++;
                if (lit == 1) {   // 리터럴 1개는 반복 1번으로 표현
                    o[w++] = 0;
                    System.arraycopy(in, i * bpp, o, w, bpp);
                    w += bpp;
                } else {
                    o[w++] = (byte) (257 - lit);
                    System.arraycopy(in, i * bpp, o, w, lit * bpp);
                    w += lit * bpp;
                }
                i += lit;
            }
        }
        return w - start;
    }

    private boolean same(byte[] a, int p, int q) {
        for (int k = 0; k < bpp; k++) if (a[p * bpp + k] != a[q * bpp + k]) return false;
        return true;
    }
}
