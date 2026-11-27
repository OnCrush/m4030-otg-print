package com.otgprint.m4030;

import android.app.Activity;
import android.app.Dialog;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.pdf.PdfRenderer;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

public class MainActivity extends Activity {
    private static final String ACTION_USB_PERMISSION = "com.otgprint.m4030.USB_PERMISSION";
    private static final int REQ_PICK = 1;

    /** 인쇄할 한 페이지: PDF 의 n 번째 페이지 또는 사진 1장 */
    private static class PageRef {
        final Uri uri; final boolean pdf; final int index;
        PageRef(Uri u, boolean p, int i) { uri = u; pdf = p; index = i; }
    }

    private UsbManager usbManager;
    private final List<PageRef> pages = new ArrayList<>();
    private volatile boolean cancelled = false;
    private volatile boolean printing = false;

    private TextView printerText, filesText, logText;
    private EditText rangeEdit, copiesEdit;
    private CheckBox duplexBox, photoBox, darkBox;
    private Button pickBtn, printBtn, cancelBtn, resetBtn, guideBtn, previewBtn;
    private ConnectGuideView guideView;
    private SeekBar brightBar;
    private TextView brightText;

    private final BroadcastReceiver usbReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (ACTION_USB_PERMISSION.equals(i.getAction())
                    && !i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) {
                log("USB 권한이 거부되었습니다");
            }
            refreshPrinter();
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        usbManager = (UsbManager) getSystemService(USB_SERVICE);
        buildUi();

        IntentFilter f = new IntentFilter(ACTION_USB_PERMISSION);
        f.addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED);
        f.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(usbReceiver, f, Context.RECEIVER_EXPORTED);
        else registerReceiver(usbReceiver, f);

        handleIntent(getIntent());
    }

    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); handleIntent(i); }
    @Override protected void onResume() { super.onResume(); refreshPrinter(); }
    @Override protected void onDestroy() { unregisterReceiver(usbReceiver); super.onDestroy(); }

    // ---------------- UI ----------------

    private void buildUi() {
        int pad = dp(16);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("M4030ND OTG 인쇄");
        title.setTextSize(22);
        root.addView(title);

        printerText = text(root, "프린터: 확인 중…");
        guideBtn = button(root, "📖 프린터 연결 방법 보기", v -> {
            boolean show = guideView.getVisibility() != View.VISIBLE;
            guideView.setVisibility(show ? View.VISIBLE : View.GONE);
            guideBtn.setText(show ? "▲ 연결 방법 닫기" : "📖 프린터 연결 방법 보기");
            if (show) guideView.invalidate();
        });
        accent(guideBtn, Color.rgb(255, 152, 0));
        guideView = new ConnectGuideView(this);
        guideView.setVisibility(View.GONE);
        root.addView(guideView);
        pickBtn = button(root, "파일 선택 (PDF / 사진)", v -> pickFiles());
        filesText = text(root, "선택된 파일 없음");

        text(root, "페이지 범위 (예: 1-3,5 / 비우면 전체)");
        rangeEdit = new EditText(this);
        rangeEdit.setInputType(InputType.TYPE_CLASS_TEXT);
        root.addView(rangeEdit);

        text(root, "부수");
        copiesEdit = new EditText(this);
        copiesEdit.setInputType(InputType.TYPE_CLASS_NUMBER);
        copiesEdit.setText("1");
        root.addView(copiesEdit);

        duplexBox = check(root, "양면 인쇄 (긴 쪽 넘김)");
        photoBox = check(root, "사진 모드 (전체를 망점 처리, 스캔본·사진 위주 PDF용)");
        darkBox = check(root, "글자 진하게");

        brightText = text(root, "");
        brightBar = new SeekBar(this);
        brightBar.setMax(PclWriter.GAMMAS.length - 1);
        brightBar.setProgress(prefs().getInt("bright", PclWriter.DEFAULT_LEVEL));
        brightBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int v, boolean user) {
                updateBrightText();
                prefs().edit().putInt("bright", v).apply();
            }
            @Override public void onStartTrackingTouch(SeekBar b) { }
            @Override public void onStopTrackingTouch(SeekBar b) { }
        });
        root.addView(brightBar);
        updateBrightText();

        previewBtn = button(root, "🔍 인쇄 미리보기", v -> showPreview());
        printBtn = button(root, "🖨 인쇄", v -> startPrint());
        accent(printBtn, Color.rgb(25, 118, 210));
        cancelBtn = button(root, "인쇄 중지", v -> { cancelled = true; log("중지 요청…"); });
        cancelBtn.setEnabled(false);
        resetBtn = button(root, "프린터 리셋 명령 보내기 (멈춤/반복 인쇄 시)", v -> sendReset());

        logText = text(root, "");
        logText.setTextIsSelectable(true);

        ScrollView sv = new ScrollView(this);
        sv.addView(root);
        setContentView(sv);
    }

    private TextView text(LinearLayout p, String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(15);
        t.setPadding(0, dp(8), 0, dp(4));
        p.addView(t);
        return t;
    }

    private Button button(LinearLayout p, String s, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setOnClickListener(l);
        p.addView(b);
        return b;
    }

    private CheckBox check(LinearLayout p, String s) {
        CheckBox c = new CheckBox(this);
        c.setText(s);
        p.addView(c);
        return c;
    }

    private android.content.SharedPreferences prefs() {
        return getSharedPreferences("settings", MODE_PRIVATE);
    }

    private void updateBrightText() {
        int v = brightBar.getProgress(), d = v - PclWriter.DEFAULT_LEVEL;
        String desc = d == 0 ? "기본" : d > 0 ? "밝게 +" + d : "어둡게 " + d;
        brightText.setText("그림·사진 밝기: " + desc + "  (검게 뭉치면 오른쪽으로)");
    }

    private float gamma() { return PclWriter.GAMMAS[brightBar.getProgress()]; }

    /** 눈에 띄는 색 버튼 */
    private void accent(Button b, int color) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(10));
        b.setBackground(bg);
        b.setTextColor(Color.WHITE);
        b.setTextSize(17);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setPadding(dp(12), dp(14), dp(12), dp(14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(8), 0, dp(8));
        b.setLayoutParams(lp);
    }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    private void log(String s) {
        runOnUiThread(() -> logText.append(s + "\n"));
    }

    private void setBusy(boolean busy) {
        runOnUiThread(() -> {
            printBtn.setEnabled(!busy);
            pickBtn.setEnabled(!busy);
            resetBtn.setEnabled(!busy);
            previewBtn.setEnabled(!busy);
            cancelBtn.setEnabled(busy);
            if (busy) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        });
    }

    // ---------------- USB ----------------

    private void refreshPrinter() {
        UsbDevice d = UsbPrinter.findPrinter(usbManager);
        if (d == null) {
            printerText.setText("프린터: 연결 안 됨 (OTG 케이블 확인)");
        } else if (!usbManager.hasPermission(d)) {
            printerText.setText("프린터: 감지됨, 권한 필요");
        } else {
            String name = Build.VERSION.SDK_INT >= 21 && d.getProductName() != null ? d.getProductName() : "USB 프린터";
            printerText.setText("프린터: " + name + " 연결됨");
        }
    }

    /** 권한이 있으면 장치를 돌려주고, 없으면 권한을 요청하고 null */
    private UsbDevice deviceWithPermission() {
        UsbDevice d = UsbPrinter.findPrinter(usbManager);
        if (d == null) { log("프린터가 연결되어 있지 않습니다"); return null; }
        if (usbManager.hasPermission(d)) return d;
        Intent i = new Intent(ACTION_USB_PERMISSION).setPackage(getPackageName());
        int flags = Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;
        usbManager.requestPermission(d, PendingIntent.getBroadcast(this, 0, i, flags));
        log("USB 권한을 허용한 뒤 다시 [인쇄]를 눌러 주세요");
        return null;
    }

    // ---------------- 파일 ----------------

    private void pickFiles() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/pdf", "image/*"});
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        startActivityForResult(i, REQ_PICK);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_PICK || res != RESULT_OK || data == null) return;
        List<Uri> uris = new ArrayList<>();
        if (data.getClipData() != null) {
            for (int k = 0; k < data.getClipData().getItemCount(); k++) uris.add(data.getClipData().getItemAt(k).getUri());
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }
        loadUris(uris);
    }

    private void handleIntent(Intent i) {
        if (i == null || i.getAction() == null) return;
        List<Uri> uris = new ArrayList<>();
        switch (i.getAction()) {
            case Intent.ACTION_VIEW:
                if (i.getData() != null) uris.add(i.getData());
                break;
            case Intent.ACTION_SEND: {
                Uri u = i.getParcelableExtra(Intent.EXTRA_STREAM);
                if (u != null) uris.add(u);
                break;
            }
            case Intent.ACTION_SEND_MULTIPLE: {
                ArrayList<Uri> l = i.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
                if (l != null) uris.addAll(l);
                break;
            }
            default:
                return;
        }
        if (!uris.isEmpty()) loadUris(uris);
    }

    private void loadUris(List<Uri> uris) {
        pages.clear();
        StringBuilder sb = new StringBuilder();
        ContentResolver cr = getContentResolver();
        for (Uri u : uris) {
            String type = cr.getType(u);
            boolean pdf = (type != null && type.contains("pdf"))
                    || (type == null && u.toString().toLowerCase().endsWith(".pdf"));
            if (pdf) {
                try (ParcelFileDescriptor fd = cr.openFileDescriptor(u, "r");
                     PdfRenderer r = new PdfRenderer(fd)) {
                    int n = r.getPageCount();
                    for (int p = 0; p < n; p++) pages.add(new PageRef(u, true, p));
                    sb.append("PDF ").append(n).append("쪽\n");
                } catch (Exception e) {
                    sb.append("PDF 열기 실패: ").append(e.getMessage()).append("\n");
                }
            } else {
                pages.add(new PageRef(u, false, 0));
                sb.append("사진 1장\n");
            }
        }
        sb.append("총 ").append(pages.size()).append("페이지");
        filesText.setText(sb.toString());
    }

    /** "1-3,5" → 0 기반 인덱스 목록. 비어 있으면 전체. */
    private List<Integer> parseRange(String s, int total) {
        TreeSet<Integer> set = new TreeSet<>();
        s = s.replace(" ", "");
        if (s.isEmpty()) {
            for (int k = 0; k < total; k++) set.add(k);
        } else {
            for (String part : s.split(",")) {
                if (part.isEmpty()) continue;
                String[] ab = part.split("-", -1);
                int a = ab[0].isEmpty() ? 1 : Integer.parseInt(ab[0]);
                int bb = ab.length > 1 ? (ab[1].isEmpty() ? total : Integer.parseInt(ab[1])) : a;
                for (int k = Math.max(1, a); k <= Math.min(total, bb); k++) set.add(k - 1);
            }
        }
        return new ArrayList<>(set);
    }

    // ---------------- 인쇄 ----------------

    private void startPrint() {
        if (printing) return;
        if (pages.isEmpty()) { log("먼저 파일을 선택해 주세요"); return; }
        final List<Integer> sel;
        final int copies;
        try {
            sel = parseRange(rangeEdit.getText().toString(), pages.size());
            String c = copiesEdit.getText().toString().trim();
            copies = Math.max(1, Math.min(99, c.isEmpty() ? 1 : Integer.parseInt(c)));
        } catch (NumberFormatException e) {
            log("페이지 범위/부수 형식이 잘못되었습니다");
            return;
        }
        if (sel.isEmpty()) { log("인쇄할 페이지가 없습니다"); return; }
        final UsbDevice dev = deviceWithPermission();
        if (dev == null) return;

        final boolean duplex = duplexBox.isChecked();
        final boolean photo = photoBox.isChecked();
        final int threshold = darkBox.isChecked() ? 215 : 175;
        final float gamma = gamma();

        printing = true;
        cancelled = false;
        setBusy(true);
        new Thread(() -> {
            Bitmap bmp = null;
            try (UsbPrinter usb = UsbPrinter.open(usbManager, dev)) {
                PclWriter pcl = new PclWriter(usb);
                bmp = Bitmap.createBitmap(PclWriter.PAGE_W, PclWriter.PAGE_H, Bitmap.Config.ARGB_8888);
                pcl.beginJob(duplex);
                int sent = 0, total = sel.size() * copies;
                outer:
                for (int c = 0; c < copies; c++) {
                    for (int idx : sel) {
                        if (cancelled) break outer;
                        sent++;
                        log("페이지 " + sent + "/" + total + " 처리 중…");
                        render(pages.get(idx), bmp);
                        pcl.page(bmp, photo, threshold, gamma, () -> cancelled);
                    }
                    // 양면 + 여러 부: 다음 부가 새 용지에서 시작하도록
                    if (duplex && copies > 1 && sel.size() % 2 == 1 && c < copies - 1) pcl.blankPage();
                }
                pcl.endJob();
                log(cancelled ? "중지됨 (전송한 페이지까지만 인쇄됩니다)" : "전송 완료!");
            } catch (Exception e) {
                log("오류: " + e.getMessage());
            } catch (OutOfMemoryError e) {
                log("메모리 부족: 다른 앱을 닫고 다시 시도해 주세요");
            } finally {
                if (bmp != null) bmp.recycle();
                printing = false;
                setBusy(false);
            }
        }).start();
    }

    // ---------------- 미리보기 ----------------

    private void showPreview() {
        if (printing) return;
        if (pages.isEmpty()) { log("먼저 파일을 선택해 주세요"); return; }
        final List<Integer> sel;
        try {
            sel = parseRange(rangeEdit.getText().toString(), pages.size());
        } catch (NumberFormatException e) {
            log("페이지 범위 형식이 잘못되었습니다");
            return;
        }
        if (sel.isEmpty()) { log("미리볼 페이지가 없습니다"); return; }
        final boolean photo = photoBox.isChecked();
        final int threshold = darkBox.isChecked() ? 215 : 175;
        final float gamma = gamma();

        final Dialog dlg = new Dialog(this, android.R.style.Theme_Material_Light_NoActionBar);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(Color.rgb(90, 94, 100));
        box.setPadding(dp(12), dp(12), dp(12), dp(12));

        final TextView label = new TextView(this);
        label.setTextColor(Color.WHITE);
        label.setTextSize(16);
        label.setGravity(Gravity.CENTER);
        box.addView(label);

        final ImageView img = new ImageView(this);
        img.setScaleType(ImageView.ScaleType.FIT_CENTER);
        img.setAdjustViewBounds(true);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        ilp.setMargins(0, dp(8), 0, dp(8));
        box.addView(img, ilp);

        TextView note = new TextView(this);
        note.setText("실제 인쇄되는 흑백 점 그대로 보여줍니다. 실제 출력은 화면보다 조금 더 진하게 나옵니다.");
        note.setTextColor(Color.rgb(220, 220, 220));
        note.setTextSize(12);
        note.setGravity(Gravity.CENTER);
        box.addView(note);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        final Button prev = new Button(this), next = new Button(this), close = new Button(this);
        prev.setText("◀ 이전"); next.setText("다음 ▶"); close.setText("닫기");
        for (Button b : new Button[]{prev, next, close}) {
            b.setAllCaps(false);
            bar.addView(b, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        }
        box.addView(bar);
        dlg.setContentView(box);

        final int[] cur = {0};
        final Bitmap[] shown = {null};
        final boolean[] loading = {false};
        final Runnable[] load = new Runnable[1];
        load[0] = () -> {
            if (loading[0]) return;
            loading[0] = true;
            final int k = cur[0];
            label.setText("페이지 " + (sel.get(k) + 1) + " (" + (k + 1) + " / " + sel.size() + ") 불러오는 중…");
            prev.setEnabled(false); next.setEnabled(false);
            new Thread(() -> {
                Bitmap small = null; String err = null;
                try {
                    Bitmap full = Bitmap.createBitmap(PclWriter.PAGE_W, PclWriter.PAGE_H, Bitmap.Config.ARGB_8888);
                    render(pages.get(sel.get(k)), full);
                    PclWriter.binarizeInPlace(full, photo, threshold, gamma);
                    small = Bitmap.createScaledBitmap(full, PclWriter.PAGE_W / 2, PclWriter.PAGE_H / 2, true);
                    full.recycle();
                } catch (Exception e) {
                    err = e.getMessage();
                } catch (OutOfMemoryError e) {
                    err = "메모리 부족";
                }
                final Bitmap fs = small; final String fe = err;
                runOnUiThread(() -> {
                    loading[0] = false;
                    if (!dlg.isShowing()) { if (fs != null) fs.recycle(); return; }
                    if (fs != null) {
                        img.setImageBitmap(fs);
                        if (shown[0] != null) shown[0].recycle();
                        shown[0] = fs;
                    }
                    label.setText(fe != null ? "미리보기 실패: " + fe
                            : "페이지 " + (sel.get(k) + 1) + " (" + (k + 1) + " / " + sel.size() + ")");
                    prev.setEnabled(cur[0] > 0);
                    next.setEnabled(cur[0] < sel.size() - 1);
                });
            }).start();
        };
        prev.setOnClickListener(v -> { if (cur[0] > 0) { cur[0]--; load[0].run(); } });
        next.setOnClickListener(v -> { if (cur[0] < sel.size() - 1) { cur[0]++; load[0].run(); } });
        close.setOnClickListener(v -> dlg.dismiss());
        dlg.setOnDismissListener(d -> {
            img.setImageDrawable(null);
            if (shown[0] != null) { shown[0].recycle(); shown[0] = null; }
        });
        dlg.show();
        load[0].run();
    }

    private void sendReset() {
        UsbDevice dev = deviceWithPermission();
        if (dev == null) return;
        new Thread(() -> {
            try (UsbPrinter usb = UsbPrinter.open(usbManager, dev)) {
                new PclWriter(usb).sendReset();
                log("리셋 명령을 보냈습니다. 계속 인쇄되면 프린터의 취소(X) 버튼을 길게 누르세요.");
            } catch (Exception e) {
                log("오류: " + e.getMessage());
            }
        }).start();
    }

    /** 한 페이지를 흰 배경 비트맵에 그린다. 가로 페이지는 자동 회전. */
    private void render(PageRef p, Bitmap bmp) throws IOException {
        bmp.eraseColor(Color.WHITE);
        ContentResolver cr = getContentResolver();
        if (p.pdf) {
            try (ParcelFileDescriptor fd = cr.openFileDescriptor(p.uri, "r");
                 PdfRenderer r = new PdfRenderer(fd);
                 PdfRenderer.Page page = r.openPage(p.index)) {
                Matrix m = fit(page.getWidth(), page.getHeight(), bmp.getWidth(), bmp.getHeight());
                page.render(bmp, null, m, PdfRenderer.Page.RENDER_MODE_FOR_PRINT);
            }
        } else {
            Bitmap img = decodeImage(cr, p.uri);
            if (img == null) throw new IOException("사진을 열 수 없습니다");
            Matrix m = fit(img.getWidth(), img.getHeight(), bmp.getWidth(), bmp.getHeight());
            Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
            new Canvas(bmp).drawBitmap(img, m, paint);
            img.recycle();
        }
    }

    /** 원본(sw x sh)을 대상(W x H) 안에 비율 유지로 맞춤. 가로가 길면 90도 회전. */
    private static Matrix fit(int sw, int sh, int W, int H) {
        boolean rotate = sw > sh;
        float w = rotate ? sh : sw, h = rotate ? sw : sh;
        float s = Math.min(W / w, H / h);
        Matrix m = new Matrix();
        if (rotate) { m.postRotate(90); m.postTranslate(sh, 0); }
        m.postScale(s, s);
        m.postTranslate((W - w * s) / 2f, (H - h * s) / 2f);
        return m;
    }

    private static Bitmap decodeImage(ContentResolver cr, Uri u) throws IOException {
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
