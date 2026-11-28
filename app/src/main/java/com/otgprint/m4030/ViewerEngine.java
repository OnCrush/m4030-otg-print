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

/** 문서 보기 화면용 페이지 이미지(컬러)를 백그라운드에서 그려 캐시 */
public class ViewerEngine {
    public interface Listener { void onPageReady(int i); }

    private final ContentResolver cr;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final LruCache<Integer, Bitmap> cache = new LruCache<Integer, Bitmap>(36 * 1024 * 1024) {
        @Override protected int sizeOf(Integer k, Bitmap b) { return b.getByteCount(); }
    };
    private final Set<Integer> pending = new HashSet<>();
    private final Set<Integer> failed = new HashSet<>();
    private List<SheetRenderer.PageRef> pages = new ArrayList<>();
    private List<Float> aspects = new ArrayList<>();
    private volatile int gen = 0, lo = 0, hi = 0;
    private volatile boolean paused;
    private int width = 0;
    private Listener listener;

    // 작업 스레드 전용
    private SheetRenderer session;
    private int sessionGen = -1;

    public ViewerEngine(ContentResolver cr) { this.cr = cr; }

    public void setListener(Listener l) { listener = l; }

    public void update(List<SheetRenderer.PageRef> pages, List<Float> aspects) {
        gen++;
        this.pages = new ArrayList<>(pages);
        this.aspects = new ArrayList<>(aspects);
        cache.evictAll();
        pending.clear();
        failed.clear();
    }

    /** 렌더링 폭(px). 화면 회전 등으로 바뀌면 다시 그림 */
    public void setWidth(int w) {
        if (w == width || w <= 0) return;
        width = w;
        gen++;
        cache.evictAll();
        pending.clear();
    }

    public void setVisible(int first, int last) { lo = first; hi = last; }
    public void setPaused(boolean p) { paused = p; }
    public Bitmap get(int i) { return cache.get(i); }
    public boolean isFailed(int i) { return failed.contains(i); }

    public void request(final int i) {
        if (paused || width <= 0 || i < 0 || i >= pages.size() || cache.get(i) != null
                || pending.contains(i) || failed.contains(i)) return;
        pending.add(i);
        final int g = gen, w = width;
        final SheetRenderer.PageRef p = pages.get(i);
        final int h = Math.max(1, Math.round(w * aspects.get(i)));
        worker.execute(() -> {
            Bitmap result = null;
            boolean tried = false;
            if (g == gen && !paused && i >= lo - 2 && i <= hi + 2) {
                tried = true;
                Bitmap work = null;
                try {
                    if (sessionGen != g) {
                        if (session != null) session.close();
                        session = new SheetRenderer(cr);
                        sessionGen = g;
                    }
                    work = Bitmap.createBitmap(w, Math.min(h, w * 6), Bitmap.Config.ARGB_8888);
                    session.renderPlain(p, work);
                    result = work.copy(Bitmap.Config.RGB_565, false);
                } catch (Exception | OutOfMemoryError e) {
                    result = null;
                } finally {
                    if (work != null) work.recycle();
                }
            }
            final Bitmap r = result;
            final boolean fail = tried && result == null;
            main.post(() -> {
                if (g != gen) return;
                pending.remove(i);
                if (r != null) cache.put(i, r);
                if (fail) failed.add(i);
                if ((r != null || fail) && listener != null) listener.onPageReady(i);
            });
        });
    }

    public void shutdown() {
        worker.execute(() -> { if (session != null) session.close(); });
        worker.shutdown();
    }
}
