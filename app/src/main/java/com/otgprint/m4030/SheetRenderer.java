package com.otgprint.m4030;

import android.content.ContentResolver;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.pdf.PdfRenderer;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * 원본 페이지들을 실제 용지 한 면(sheet) 비트맵으로 그린다.
 * 한 스레드에서만 사용 (PdfRenderer 는 스레드 안전하지 않음).
 */
public class SheetRenderer implements Closeable {

    /** 원본 한 페이지: PDF 의 n 번째 페이지 또는 사진 1장 */
    public static final class PageRef {
        final Uri uri; final boolean pdf; final int index;
        PageRef(Uri u, boolean p, int i) { uri = u; pdf = p; index = i; }
    }

    private final ContentResolver cr;
    private final Map<Uri, ParcelFileDescriptor> fds = new HashMap<>();
    private final Map<Uri, PdfRenderer> renderers = new HashMap<>();
    private final Paint imgPaint = new Paint(Paint.FILTER_BITMAP_FLAG);

    public SheetRenderer(ContentResolver cr) { this.cr = cr; }

    // ---------------- 면 구성 ----------------

    /** "1-3,5" → 0 기반 인덱스 목록. 비어 있으면 전체. 형식이 틀리면 NumberFormatException */
    public static List<Integer> parseRange(String s, int total) {
        TreeSet<Integer> set = new TreeSet<>();
        s = s.replace(" ", "");
        if (s.isEmpty()) {
            for (int k = 0; k < total; k++) set.add(k);
        } else {
            for (String part : s.split(",")) {
                if (part.isEmpty()) continue;
                String[] ab = part.split("-", -1);
                if (ab.length > 2) throw new NumberFormatException(part);
                int a = ab[0].isEmpty() ? 1 : Integer.parseInt(ab[0]);
                int b = ab.length > 1 ? (ab[1].isEmpty() ? total : Integer.parseInt(ab[1])) : a;
                for (int k = Math.max(1, a); k <= Math.min(total, b); k++) set.add(k - 1);
            }
        }
        return new ArrayList<>(set);
    }

    /** 선택 페이지 → 인쇄 면 목록 (모아찍기 · 홀짝 · 역순 적용). 각 면은 원본 페이지 인덱스 배열 */
    public static List<int[]> buildSheets(List<Integer> sel, PrintOptions o) {
        List<int[]> sheets = new ArrayList<>();
        for (int i = 0; i < sel.size(); i += o.nup) {
            int n = Math.min(o.nup, sel.size() - i);
            int[] s = new int[n];
            for (int k = 0; k < n; k++) s[k] = sel.get(i + k);
            sheets.add(s);
        }
        if (o.parity != 0) {
            List<int[]> f = new ArrayList<>();
            for (int i = 0; i < sheets.size(); i++) if ((i % 2 == 0) == (o.parity == 1)) f.add(sheets.get(i));
            sheets = f;
        }
        if (o.reverse) Collections.reverse(sheets);
        return sheets;
    }

    // ---------------- 그리기 ----------------

    /** bmp(인쇄 가능 영역 크기)에 한 면을 그린다 */
    public void renderSheet(List<PageRef> pages, int[] sheet, PrintOptions o, Bitmap bmp) throws IOException {
        bmp.eraseColor(Color.WHITE);
        int W = bmp.getWidth(), H = bmp.getHeight();
        int g = 36;  // 모아찍기 칸 사이 간격
        Rect[] cells;
        if (o.nup == 2) {
            cells = new Rect[]{new Rect(0, 0, W, H / 2 - g / 2), new Rect(0, H / 2 + g / 2, W, H)};
        } else if (o.nup == 4) {
            int cw = W / 2, ch = H / 2;
            cells = new Rect[]{new Rect(0, 0, cw - g / 2, ch - g / 2), new Rect(cw + g / 2, 0, W, ch - g / 2),
                    new Rect(0, ch + g / 2, cw - g / 2, H), new Rect(cw + g / 2, ch + g / 2, W, H)};
        } else {
            cells = new Rect[]{new Rect(0, 0, W, H)};
        }
        for (int k = 0; k < sheet.length && k < cells.length; k++) {
            drawPage(pages.get(sheet[k]), cells[k], o, bmp, false);
        }
    }

    /** 문서 보기용: 원본 페이지를 회전 없이 bmp 전체에 맞춰 그림 (컬러) */
    public void renderPlain(PageRef p, Bitmap bmp) throws IOException {
        bmp.eraseColor(Color.WHITE);
        PrintOptions o = new PrintOptions();
        o.orientation = 1;   // 회전하지 않음
        drawPage(p, new Rect(0, 0, bmp.getWidth(), bmp.getHeight()), o, bmp, true);
    }

    /** 페이지 세로/가로 비율 (높이 ÷ 너비) */
    public float aspect(PageRef p) {
        try {
            if (p.pdf) {
                try (PdfRenderer.Page page = renderer(p.uri).openPage(p.index)) {
                    return page.getHeight() / (float) page.getWidth();
                }
            }
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            try (InputStream in = cr.openInputStream(p.uri)) { BitmapFactory.decodeStream(in, null, o); }
            float a = o.outHeight / (float) Math.max(1, o.outWidth);
            try (InputStream in = cr.openInputStream(p.uri)) {
                int ori = new ExifInterface(in).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
                if (ori == ExifInterface.ORIENTATION_ROTATE_90 || ori == ExifInterface.ORIENTATION_ROTATE_270) a = 1 / a;
            } catch (Exception ignored) { }
            return a > 0 ? a : 1.414f;
        } catch (Exception e) {
            return 1.414f;
        }
    }

    private void drawPage(PageRef p, Rect cell, PrintOptions o, Bitmap bmp, boolean display) throws IOException {
        if (p.pdf) {
            PdfRenderer r = renderer(p.uri);
            try (PdfRenderer.Page page = r.openPage(p.index)) {
                boolean actual = o.scale == 1 && o.nup == 1;
                Matrix m = place(page.getWidth(), page.getHeight(), cell, o, actual ? 300f / 72f : -1);
                page.render(bmp, actual ? null : cell, m,
                        display ? PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY : PdfRenderer.Page.RENDER_MODE_FOR_PRINT);
            }
        } else {
            Bitmap img = decodeImage(cr, p.uri);
            if (img == null) throw new IOException("사진을 열 수 없습니다");
            Matrix m = place(img.getWidth(), img.getHeight(), cell, o, -1);
            Canvas c = new Canvas(bmp);
            c.save();
            c.clipRect(cell);
            c.drawBitmap(img, m, imgPaint);
            c.restore();
            img.recycle();
        }
    }

    /**
     * 원본(sw x sh)을 칸(cell)에 배치하는 변환.
     * @param fixedScale 0보다 크면 실제 크기 배율 (용지 가운데 정렬)
     */
    private static Matrix place(int sw, int sh, Rect cell, PrintOptions o, float fixedScale) {
        int cw = cell.width(), ch = cell.height();
        boolean rotate;
        if (o.nup == 1 && o.orientation == 1) rotate = false;
        else if (o.nup == 1 && o.orientation == 2) rotate = true;
        else rotate = (sw > sh) != (cw > ch);
        float w = rotate ? sh : sw, h = rotate ? sw : sh;
        Matrix m = new Matrix();
        if (rotate) { m.postRotate(90); m.postTranslate(sh, 0); }
        if (fixedScale > 0) {
            m.postScale(fixedScale, fixedScale);
            // 실제 용지 기준 가운데 → 인쇄 가능 영역 좌표로 이동
            float tx = (o.physW() - w * fixedScale) / 2f - PrintOptions.LEFT_OFFSET;
            float ty = (o.physH() - h * fixedScale) / 2f - PclWriter.TOP_OFFSET;
            m.postTranslate(tx, ty);
        } else {
            float s = Math.min(cw / w, ch / h);
            m.postScale(s, s);
            m.postTranslate(cell.left + (cw - w * s) / 2f, cell.top + (ch - h * s) / 2f);
        }
        return m;
    }

    private PdfRenderer renderer(Uri u) throws IOException {
        PdfRenderer r = renderers.get(u);
        if (r != null) return r;
        ParcelFileDescriptor fd = cr.openFileDescriptor(u, "r");
        if (fd == null) throw new IOException("파일을 열 수 없습니다");
        try {
            r = new PdfRenderer(fd);
        } catch (IOException | SecurityException e) {
            fd.close();
            throw new IOException("PDF를 열 수 없습니다 (암호가 걸린 파일일 수 있음)");
        }
        fds.put(u, fd);
        renderers.put(u, r);
        return r;
    }

    @Override
    public void close() {
        for (PdfRenderer r : renderers.values()) try { r.close(); } catch (Exception ignored) { }
        for (ParcelFileDescriptor f : fds.values()) try { f.close(); } catch (Exception ignored) { }
        renderers.clear();
        fds.clear();
    }

    static Bitmap decodeImage(ContentResolver cr, Uri u) throws IOException {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        try (InputStream in = cr.openInputStream(u)) { BitmapFactory.decodeStream(in, null, o); }
        int sample = 1;
        while (Math.max(o.outWidth, o.outHeight) / sample > 3600) sample *= 2;
        o = new BitmapFactory.Options();
        o.inSampleSize = sample;
        Bitmap b;
        try (InputStream in = cr.openInputStream(u)) { b = BitmapFactory.decodeStream(in, null, o); }
        if (b == null) return null;
        int deg = 0;
        try (InputStream in = cr.openInputStream(u)) {
            int ori = new ExifInterface(in).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            if (ori == ExifInterface.ORIENTATION_ROTATE_90) deg = 90;
            else if (ori == ExifInterface.ORIENTATION_ROTATE_180) deg = 180;
            else if (ori == ExifInterface.ORIENTATION_ROTATE_270) deg = 270;
        } catch (Exception ignored) { }
        if (deg != 0) {
            Matrix m = new Matrix();
            m.postRotate(deg);
            Bitmap r = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
            if (r != b) b.recycle();
            b = r;
        }
        return b;
    }
}
