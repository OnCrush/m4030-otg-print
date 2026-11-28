package com.otgprint.m4030;

import android.content.ContentResolver;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 인쇄 면 미리보기를 백그라운드에서 그려 캐시한다.
 * 실제 인쇄와 똑같이 300dpi로 그린 뒤 흑백 점으로 바꾸고, 화면용으로 줄여서 보관.
 */
public class PreviewEngine {
    public interface Listener { void onPreviewReady(int sheet); }

    /** 확대해서 볼 수 있도록 조금 크게 만듦 */
    private static final int PREVIEW_W = 1400;

    private final ContentResolver cr;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final LruCache<Integer, Bitmap> cache = new LruCache<Integer, Bitmap>(40 * 1024 * 1024) {
        @Override protected int sizeOf(Integer k, Bitmap b) { return b.getByteCount(); }
    };
    private final Set<Integer> pending = new HashSet<>();
    private final Set<Integer> failed = new HashSet<>();

    private volatile int gen = 0;
    private volatile int focus = 0;
    private volatile boolean paused = false;
    private List<SheetRenderer.PageRef> pages = new ArrayList<>();
    private List<int[]> sheets = new ArrayList<>();
    private PrintOptions opts = new PrintOptions();
    private Listener listener;

    // 작업 스레드 전용
    private SheetRenderer session;
    private int sessionGen = -1;
    private Bitmap work;

    public PreviewEngine(ContentResolver cr) { this.cr = cr; }

    public void setListener(Listener l) { listener = l; }

    /** 내용이나 설정이 바뀌면 호출 (UI 스레드) */
    public void update(List<SheetRenderer.PageRef> pages, List<int[]> sheets, PrintOptions o) {
        gen++;
        this.pages = new ArrayList<>(pages);
        this.sheets = new ArrayList<>(sheets);
        this.opts = o.copy();
        cache.evictAll();
        pending.clear();
        failed.clear();
    }

    public int count() { return sheets.size(); }
    public float aspect() { return opts.printH() / (float) opts.printW(); }
    public Bitmap get(int i) { return cache.get(i); }
    public boolean isFailed(int i) { return failed.contains(i); }
    public void setFocus(int i) { focus = i; }

    /** 인쇄 중에는 메모리 확보를 위해 멈춤 */
    public void setPaused(boolean p) { paused = p; }

    /** i 번째 면이 없으면 그리기 요청 (UI 스레드) */
    public void request(final int i) {
        if (paused || i < 0 || i >= sheets.size() || cache.get(i) != null || pending.contains(i) || failed.contains(i)) return;
        pending.add(i);
        final int g = gen;
        final List<SheetRenderer.PageRef> ps = pages;
        final int[] sheet = sheets.get(i);
        final PrintOptions o = opts;
        worker.execute(() -> {
            Bitmap result = null;
            boolean tried = false;
            // 이미 지나간 요청이나 멀리 넘어간 페이지는 건너뜀
            if (g == gen && !paused && Math.abs(i - focus) <= 2) {
                tried = true;
                try {
                    if (sessionGen != g) {
                        if (session != null) session.close();
                        session = new SheetRenderer(cr);
                        sessionGen = g;
                    }
                    if (work == null || work.getWidth() != o.printW() || work.getHeight() != o.printH()) {
                        if (work != null) work.recycle();
                        work = null;
                        work = Bitmap.createBitmap(o.printW(), o.printH(), Bitmap.Config.ARGB_8888);
                    }
                    session.renderSheet(ps, sheet, o, work);
                    if (o.previewMode == 0) PclWriter.binarizeInPlace(work, o.photo, o.threshold(), o.gamma(), o.tonerSave);
                    else if (o.previewMode == 1) toGray(work);
                    int h = Math.round(PREVIEW_W * o.printH() / (float) o.printW());
                    Bitmap small = Bitmap.createScaledBitmap(work, PREVIEW_W, h, true);
                    result = o.previewMode == 2 ? small.copy(Bitmap.Config.ARGB_8888, false) : small.copy(Bitmap.Config.RGB_565, false);
                    small.recycle();
                } catch (Exception | OutOfMemoryError e) {
                    result = null;
                }
            }
            final Bitmap r = result;
            final boolean fail = tried && result == null;
            main.post(() -> {
                if (g != gen) return;
                pending.remove(i);
                if (r != null) cache.put(i, r);
                if (fail) failed.add(i);
                if ((r != null || fail) && listener != null) listener.onPreviewReady(i);
            });
        });
    }

    private static void toGray(Bitmap b) {
        int w = b.getWidth(), h = b.getHeight();
        int[] px = new int[w];
        for (int y = 0; y < h; y++) {
            b.getPixels(px, 0, w, 0, y, w, 1);
            for (int x = 0; x < w; x++) {
                int c = px[x], v = (((c >> 16) & 0xFF) * 299 + ((c >> 8) & 0xFF) * 587 + (c & 0xFF) * 114) / 1000;
                px[x] = 0xFF000000 | (v << 16) | (v << 8) | v;
            }
            b.setPixels(px, 0, w, 0, y, w, 1);
        }
    }

    /** 작업용 큰 비트맵을 내려놓음 (인쇄 직전 메모리 확보) */
    public void trimMemory() {
        worker.execute(() -> {
            if (work != null) { work.recycle(); work = null; }
        });
    }

    public void shutdown() {
        worker.execute(() -> {
            if (session != null) session.close();
            if (work != null) work.recycle();
        });
        worker.shutdown();
    }
}
