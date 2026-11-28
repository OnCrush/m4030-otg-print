package com.otgprint.m4030;

import android.graphics.Bitmap;

import java.io.IOException;
import java.util.List;

/**
 * IPP Everywhere 방식 인쇄 (실험실): 잉크젯 등 드라이버 없는 최신 프린터용.
 * 프린터에 지원 형식을 물어본 뒤 PWG Raster(컬러/흑백)로 페이지를 보내고,
 * PWG Raster 를 못 받으면 PDF 원본을 그대로 보낸다.
 */
public final class IppPrint {
    private IppPrint() { }

    /** 면(face) 하나를 인쇄 가능 영역 비트맵(300dpi)에 그려 주는 쪽 */
    public interface Source {
        int faces();
        void render(int face, Bitmap bmp) throws Exception;
        /** PDF 원본을 그대로 보낼 수 있을 때 그 바이트 흐름, 아니면 null */
        java.io.InputStream originalPdf() throws Exception;
    }

    public static final String[] PWG_MEDIA = {"iso_a4_210x297mm", "jis_b5_182x257mm", "iso_a5_148x210mm",
            "na_letter_8.5x11in", "na_legal_8.5x14in"};

    /** 프린터 정보 한 줄 요약 (화면 표시용) */
    public static String describe(IppClient.Response a) {
        StringBuilder sb = new StringBuilder();
        String model = a.first("printer-make-and-model");
        if (!model.isEmpty()) sb.append(model).append('\n');
        sb.append("형식: ");
        boolean any = false;
        for (Object f : a.get("document-format-supported")) {
            String s = String.valueOf(f);
            if (s.contains("pwg") || s.contains("pdf") || s.contains("urf") || s.contains("jpeg")) {
                sb.append(any ? ", " : "").append(s.replace("image/", "").replace("application/", ""));
                any = true;
            }
        }
        if (!any) sb.append("(알 수 없음)");
        sb.append("\n컬러: ").append(supportsColor(a) ? "지원" : "흑백");
        return sb.toString();
    }

    /** sides-supported 에 양면이 있는지 (목록이 없으면 모름 → null) */
    static Boolean supportsDuplex(IppClient.Response a) {
        if (a.get("sides-supported").isEmpty()) return null;
        return a.has("sides-supported", "two-sided-long-edge") || a.has("sides-supported", "two-sided-short-edge");
    }

    static boolean supportsColor(IppClient.Response a) {
        List<Object> c = a.get("color-supported");
        return (!c.isEmpty() && Boolean.TRUE.equals(c.get(0))) || a.has("pwg-raster-document-type-supported", "srgb_8");
    }

    /** 300dpi 우선, 없으면 300 이상 중 가장 낮은 것, 그것도 없으면 가장 높은 것 */
    static int pickDpi(IppClient.Response a) {
        int best = 0, max = 0;
        for (Object v : a.get("pwg-raster-document-resolution-supported")) {
            if (!(v instanceof int[])) continue;
            int x = ((int[]) v)[0];
            if (x == 300) return 300;
            if (x > 300 && (best == 0 || x < best)) best = x;
            max = Math.max(max, x);
        }
        return best > 0 ? best : max > 0 ? max : 300;
    }

    public static PrintRunner.Result run(IppClient ipp, PrintOptions o, Source src, PrintRunner.Callback cb) throws Exception {
        IppClient.Response a = ipp.getPrinterAttributes();
        if (!a.ok()) throw new IOException("프린터 정보를 읽지 못했어요 (HTTP " + a.httpStatus + ", IPP " + Integer.toHexString(a.status) + ")");
        boolean pwg = a.has("document-format-supported", "image/pwg-raster");
        boolean pdf = a.has("document-format-supported", "application/pdf");

        String sides = o.duplex == 0 ? "one-sided" : o.duplex == 1 ? "two-sided-long-edge" : "two-sided-short-edge";
        if (!a.get("sides-supported").isEmpty() && !a.has("sides-supported", sides)) sides = null;
        String media = PWG_MEDIA[o.paper];
        if (!a.get("media-supported").isEmpty() && !a.has("media-supported", media)) media = null;

        if (pwg) return runRaster(ipp, a, o, src, cb, sides, media);
        if (pdf) return runPdf(ipp, a, o, src, cb, sides, media);
        throw new IOException("이 프린터는 PWG Raster나 PDF를 받지 않아요. (지원 형식: " + a.get("document-format-supported") + ")");
    }

    private static IppClient.Msg printJob(IppClient ipp, String format, String sides, String media, boolean color, int copies) {
        IppClient.Msg m = ipp.request(IppClient.OP_PRINT_JOB)
                .str(IppClient.T_NAME, "requesting-user-name", "android")
                .str(IppClient.T_NAME, "job-name", "OTG 인쇄")
                .str(IppClient.T_MIME, "document-format", format)
                .group(0x02);
        if (sides != null) m.str(IppClient.T_KEYWORD, "sides", sides);
        if (media != null) m.str(IppClient.T_KEYWORD, "media", media);
        m.str(IppClient.T_KEYWORD, "print-color-mode", color ? "color" : "monochrome");
        if (copies > 1) m.integer(IppClient.T_INTEGER, "copies", copies);
        return m.group(0x03);
    }

    private static PrintRunner.Result finish(IppClient ipp, IppClient.Response r, PrintRunner.Callback cb) throws IOException {
        if (!r.ok()) {
            String msg = r.first("status-message");
            throw new IOException("프린터가 작업을 거절했어요 (IPP 0x" + Integer.toHexString(r.status) + (msg.isEmpty() ? "" : ", " + msg) + ")");
        }
        int jobId = r.firstInt("job-id", -1);
        if (cb.resetAfter() && jobId > 0) {
            try { ipp.cancelJob(jobId); } catch (Exception ignored) { }
            return PrintRunner.Result.RESET;
        }
        return cb.cancelled() ? PrintRunner.Result.CANCELLED : PrintRunner.Result.DONE;
    }

    // ---------------- PWG Raster ----------------

    private static PrintRunner.Result runRaster(IppClient ipp, IppClient.Response a, PrintOptions o, Source src,
                                                PrintRunner.Callback cb, String sides, String media) throws Exception {
        int dpi = pickDpi(a);
        boolean wantColor = o.color;
        boolean color;
        if (a.get("pwg-raster-document-type-supported").isEmpty()) {
            color = wantColor && supportsColor(a);          // 목록이 없으면 요청대로 시도
        } else {
            color = wantColor && a.has("pwg-raster-document-type-supported", "srgb_8");
        }
        if (!color && !a.get("pwg-raster-document-type-supported").isEmpty() && !a.has("pwg-raster-document-type-supported", "sgray_8")) {
            if (a.has("pwg-raster-document-type-supported", "srgb_8")) color = true;   // 컬러만 받는 프린터
            else throw new IOException("지원하는 색 형식이 없어요: " + a.get("pwg-raster-document-type-supported"));
        }
        String back = a.first("pwg-raster-document-sheet-back");
        final int fw = Math.round(o.physW() * dpi / 300f), fh = Math.round(o.physH() * dpi / 300f);
        final float wpt = o.physW() * 72f / 300f, hpt = o.physH() * 72f / 300f;
        final int faces = src.faces();
        // 인쇄 순서 (-1 = 빈 면: 양면 + 여러 부에서 다음 부가 새 종이 앞면에서 시작하도록)
        final java.util.List<Integer> seq = new java.util.ArrayList<>();
        if (o.effectiveCollate()) {
            for (int c = 0; c < o.copies; c++) {
                for (int f = 0; f < faces; f++) seq.add(f);
                if (o.duplex != 0 && faces % 2 == 1 && c < o.copies - 1) seq.add(-1);
            }
        } else {
            for (int f = 0; f < faces; f++) for (int c = 0; c < o.copies; c++) seq.add(f);
        }
        final int total = seq.size();
        final boolean fColor = color;
        final int fDpi = dpi;
        final String fBack = back;
        final String fMedia = media == null ? PWG_MEDIA[o.paper] : media;

        IppClient.Msg m = printJob(ipp, "image/pwg-raster", sides, media, color, 1);
        IppClient.Response r = ipp.send(m.bytes(), out -> {
            Bitmap bmp = Bitmap.createBitmap(o.printW(), o.printH(), Bitmap.Config.ARGB_8888);
            try {
                PwgRaster pw = new PwgRaster(out, fColor, fw, fh, fDpi, wpt, hpt, fMedia, o.duplex, total);
                int done = 0;
                cb.progress(0, total);
                int last = -2;
                for (int k = 0; k < total; k++) {
                    if (cb.cancelled() && k > 0) break;
                    int f = seq.get(k);
                    if (f != last) {
                        if (f < 0) bmp.eraseColor(0xFFFFFFFF); else src.render(f, bmp);
                        last = f;
                    }
                    // 양면 뒷면 방향 보정 (긴 쪽 넘김에서 'rotated'/'flipped')
                    boolean backSide = o.duplex == 1 && (k % 2 == 1);
                    int mode = !backSide ? 0 : "rotated".equals(fBack) ? 1 : "flipped".equals(fBack) ? 2 : 0;
                    writePage(pw, bmp, fw, fh, fDpi, fColor, mode, cb);
                    cb.progress(++done, total);
                }
            } catch (IOException e) {
                throw e;
            } catch (Exception e) {
                throw new IOException(e.getMessage(), e);
            } finally {
                bmp.recycle();
            }
        });
        return finish(ipp, r, cb);
    }

    /** 300dpi 인쇄 가능 영역 비트맵 → 프린터 해상도의 전체 용지 크기 줄 데이터 */
    private static void writePage(PwgRaster pw, Bitmap bmp, int fw, int fh, int dpi, boolean color, int backMode,
                                  PrintRunner.Callback cb) throws IOException {
        int bw = bmp.getWidth(), bh = bmp.getHeight(), bpp = color ? 3 : 1;
        int[] xmap = new int[fw];
        for (int x = 0; x < fw; x++) {
            int sx = (int) ((long) x * 300 / dpi) - PrintOptions.LEFT_OFFSET;
            if (backMode == 1) sx = bw - 1 - sx;
            xmap[x] = sx >= 0 && sx < bw ? sx : -1;
        }
        byte[] row = new byte[fw * bpp];
        int[] px = new int[bw];
        int cached = -2;
        pw.beginPage();
        boolean stop = false;
        for (int y = 0; y < fh; y++) {
            if ((y & 127) == 0 && cb.cancelled()) stop = true;   // 중지: 나머지는 흰 줄
            int sy = (int) ((long) y * 300 / dpi) - PclWriter.TOP_OFFSET;
            if (backMode != 0) sy = bh - 1 - sy;
            if (stop || sy < 0 || sy >= bh) {
                java.util.Arrays.fill(row, (byte) 0xFF);
            } else {
                if (sy != cached) { bmp.getPixels(px, 0, bw, 0, sy, bw, 1); cached = sy; }
                for (int x = 0, o = 0; x < fw; x++) {
                    int s = xmap[x];
                    int c = s < 0 ? 0xFFFFFFFF : px[s];
                    int a = (c >>> 24) & 0xFF;
                    int rr = (c >> 16) & 0xFF, g = (c >> 8) & 0xFF, b = c & 0xFF;
                    if (a < 255) {   // 투명 → 흰 배경과 합성
                        rr = (rr * a + 255 * (255 - a)) / 255; g = (g * a + 255 * (255 - a)) / 255; b = (b * a + 255 * (255 - a)) / 255;
                    }
                    if (color) { row[o++] = (byte) rr; row[o++] = (byte) g; row[o++] = (byte) b; }
                    else row[o++] = (byte) ((rr * 299 + g * 587 + b * 114) / 1000);
                }
            }
            pw.line(row);
        }
        pw.endPage();
    }

    // ---------------- PDF 그대로 ----------------

    private static PrintRunner.Result runPdf(IppClient ipp, IppClient.Response a, PrintOptions o, Source src,
                                             PrintRunner.Callback cb, String sides, String media) throws Exception {
        final java.io.InputStream pdf = src.originalPdf();
        if (pdf == null) throw new IOException("이 프린터는 PDF 원본만 받아요. PDF 한 개를 모아찍기·홀짝·역순 없이 인쇄해 주세요.");
        boolean color = o.color && supportsColor(a);
        IppClient.Msg m = printJob(ipp, "application/pdf", sides, media, color, o.copies);
        cb.progress(0, 1);
        IppClient.Response r = ipp.send(m.bytes(), out -> {
            byte[] buf = new byte[64 * 1024];
            int n;
            try (java.io.InputStream in = pdf) {
                while ((n = in.read(buf)) > 0) {
                    if (cb.cancelled()) break;
                    out.write(buf, 0, n);
                }
            }
        });
        cb.progress(1, 1);
        return finish(ipp, r, cb);
    }

    /** 원본 PDF 를 그대로 보낼 수 있는 조건: PDF 한 개, 전체 페이지, 모아찍기/홀짝/역순 없음 */
    public static boolean canSendOriginal(List<SheetRenderer.PageRef> pages, PrintOptions o) {
        if (pages.isEmpty() || !pages.get(0).pdf) return false;
        android.net.Uri u = pages.get(0).uri;
        for (SheetRenderer.PageRef p : pages) if (!p.pdf || !p.uri.equals(u)) return false;
        return o.range.trim().isEmpty() && o.nup == 1 && o.parity == 0 && !o.reverse;
    }
}
