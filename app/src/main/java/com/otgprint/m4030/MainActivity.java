package com.otgprint.m4030;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.content.res.ColorStateList;
import android.database.Cursor;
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
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import java.io.IOException;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;

public class MainActivity extends Activity {
    private static final String ACTION_USB_PERMISSION = "com.otgprint.m4030.USB_PERMISSION";
    private static final int REQ_PICK = 1;
    private static final String TERMS_KEY = "agreed_terms_v1";

    // ---- 색상 (Material 기반, 명도 대비 4.5:1 이상) ----
    private static final int C_BG = 0xFFF2F4F7, C_CARD = 0xFFFFFFFF, C_TEXT = 0xFF1C1F24,
            C_SUB = 0xFF5B6270, C_LINE = 0xFFDDE1E7, C_PRIMARY = 0xFF1565C0, C_PRIMARY_SOFT = 0xFFE3EEFB,
            C_ACCENT = 0xFFE65100, C_ACCENT_SOFT = 0xFFFFF0E0, C_OK = 0xFF2E7D32, C_WARN = 0xFFB26A00,
            C_ERR = 0xFFC62828;

    /** 인쇄할 한 페이지: PDF 의 n 번째 페이지 또는 사진 1장 */
    private static class PageRef {
        final Uri uri; final boolean pdf; final int index;
        PageRef(Uri u, boolean p, int i) { uri = u; pdf = p; index = i; }
    }

    // ================= 상태 (화면 회전/재구성에도 유지) =================
    private UsbManager usbManager;
    private final List<PageRef> pages = new ArrayList<>();
    private String fileNames = "";
    private String range = "";
    private int copies = 1;
    private boolean duplex, photo, dark, guideShown;
    private int tab = 0;                 // 0 = 인쇄, 1 = 정보
    private int printerState = 0;        // 0 = 없음, 1 = 권한 필요, 2 = 준비됨
    private String printerName = "";
    private String msg = "";
    private int msgColor = C_SUB;
    private int progCur = 0, progTotal = 0;
    private final StringBuilder logBuf = new StringBuilder();
    private volatile boolean cancelled = false;
    private volatile boolean printing = false;

    // ================= 뷰 (buildUi 때마다 새로 만듦) =================
    private TextView statusTitle, statusSub, fileText, copiesText, brightText, msgText, logText, tabPrint, tabInfo;
    private View statusDot;
    private Button permBtn, guideBtn, pickBtn, previewBtn, printBtn, cancelBtn;
    private ConnectGuideView guideView;
    private ProgressBar progressBar;
    private LinearLayout actionRow;
    private SeekBar brightBar;
    private FrameLayout content;

    private final BroadcastReceiver usbReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (ACTION_USB_PERMISSION.equals(i.getAction())
                    && !i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) {
                say("USB 권한이 거부되었습니다. [USB 권한 허용]을 다시 눌러 주세요.", C_ERR);
            }
            refreshPrinter();
        }
    };

    // ======================================================================
    // 생명주기
    // ======================================================================

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        usbManager = (UsbManager) getSystemService(USB_SERVICE);
        SharedPreferences p = prefs();
        duplex = p.getBoolean("duplex", false);
        photo = p.getBoolean("photo", false);
        dark = p.getBoolean("dark", false);
        if (Build.VERSION.SDK_INT >= 21) getWindow().setStatusBarColor(C_PRIMARY);

        buildUi();

        IntentFilter f = new IntentFilter(ACTION_USB_PERMISSION);
        f.addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED);
        f.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(usbReceiver, f, Context.RECEIVER_EXPORTED);
        else registerReceiver(usbReceiver, f);

        if (!p.getBoolean(TERMS_KEY, false)) showTermsDialog();
        handleIntent(getIntent());
    }

    /** 회전·창 크기 변경 시 상태는 그대로 두고 레이아웃만 다시 구성 */
    @Override
    public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        buildUi();
    }

    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); handleIntent(i); }
    @Override protected void onResume() { super.onResume(); refreshPrinter(); }
    @Override protected void onDestroy() { unregisterReceiver(usbReceiver); super.onDestroy(); }

    private SharedPreferences prefs() { return getSharedPreferences("settings", MODE_PRIVATE); }

    // ======================================================================
    // 화면 구성
    // ======================================================================

    private boolean isWide() {
        return getResources().getConfiguration().screenWidthDp >= 720;
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(C_BG);

        // ---- 상단 바 + 탭 ----
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setBackgroundColor(C_PRIMARY);
        header.setElevation(dp(4));
        TextView title = new TextView(this);
        title.setText("M4030 OTG 인쇄");
        title.setTextColor(Color.WHITE);
        title.setTextSize(20);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(dp(20), dp(14), dp(20), dp(6));
        header.addView(title);
        LinearLayout tabs = new LinearLayout(this);
        tabPrint = tab("🖨  인쇄", 0);
        tabInfo = tab("ⓘ  정보 · 약관", 1);
        tabs.addView(tabPrint, new LinearLayout.LayoutParams(0, dp(48), 1));
        tabs.addView(tabInfo, new LinearLayout.LayoutParams(0, dp(48), 1));
        header.addView(tabs);
        root.addView(header);

        content = new FrameLayout(this);
        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
        showTab(tab);
    }

    private TextView tab(String label, int idx) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setGravity(Gravity.CENTER);
        t.setTextSize(15);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setOnClickListener(v -> showTab(idx));
        return t;
    }

    private void showTab(int idx) {
        tab = idx;
        for (TextView t : new TextView[]{tabPrint, tabInfo}) {
            boolean on = (t == tabPrint) == (idx == 0);
            t.setTextColor(on ? Color.WHITE : 0xB3FFFFFF);
            t.setBackground(on ? underlineBg() : null);
        }
        content.removeAllViews();
        content.addView(idx == 0 ? buildPrintTab() : buildInfoTab());
    }

    /** 선택된 탭 아래 흰 밑줄 */
    private android.graphics.drawable.Drawable underlineBg() {
        GradientDrawable line = new GradientDrawable();
        line.setColor(Color.WHITE);
        android.graphics.drawable.LayerDrawable ld = new android.graphics.drawable.LayerDrawable(
                new android.graphics.drawable.Drawable[]{line});
        ld.setLayerInset(0, dp(24), dp(45), dp(24), 0);
        return ld;
    }

    // ---------------- 인쇄 탭 ----------------

    private View buildPrintTab() {
        LinearLayout connect = cardConnect();
        LinearLayout file = cardFile();
        LinearLayout settings = cardSettings();
        View bar = buildActionBar();

        if (isWide()) {
            // 태블릿 가로 등 넓은 화면: 왼쪽 = 연결·파일, 오른쪽 = 설정 + 실행 버튼
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(dp(16), 0, dp(16), 0);

            LinearLayout left = column();
            left.addView(connect);
            left.addView(file);
            row.addView(scroll(left), new LinearLayout.LayoutParams(0, -1, 1));

            LinearLayout right = new LinearLayout(this);
            right.setOrientation(LinearLayout.VERTICAL);
            LinearLayout rc = column();
            rc.addView(settings);
            right.addView(scroll(rc), new LinearLayout.LayoutParams(-1, 0, 1));
            right.addView(bar);
            row.addView(right, new LinearLayout.LayoutParams(0, -1, 1));
            return row;
        } else {
            // 휴대폰 세로: 한 줄로 쌓고 실행 버튼은 화면 아래 고정
            LinearLayout col = column();
            col.setPadding(dp(12), 0, dp(12), dp(8));
            col.addView(connect);
            col.addView(file);
            col.addView(settings);
            LinearLayout v = new LinearLayout(this);
            v.setOrientation(LinearLayout.VERTICAL);
            v.addView(scroll(col), new LinearLayout.LayoutParams(-1, 0, 1));
            v.addView(bar);
            return v;
        }
    }

    private LinearLayout cardConnect() {
        LinearLayout c = card();
        c.addView(sectionTitle("1", "프린터 연결"));

        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(8), 0, dp(4));
        statusDot = new View(this);
        row.addView(statusDot, new LinearLayout.LayoutParams(dp(14), dp(14)));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(12), 0, 0, 0);
        statusTitle = label("", 17, C_TEXT, true);
        statusSub = label("", 14, C_SUB, false);
        texts.addView(statusTitle);
        texts.addView(statusSub);
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
        c.addView(row);

        permBtn = filledButton("USB 권한 허용", C_PRIMARY);
        permBtn.setOnClickListener(v -> deviceWithPermission());
        c.addView(permBtn);

        guideBtn = tonalButton("", C_ACCENT, C_ACCENT_SOFT);
        guideBtn.setOnClickListener(v -> { guideShown = !guideShown; applyGuide(); });
        c.addView(guideBtn);
        guideView = new ConnectGuideView(this);
        guideView.setContentDescription("휴대폰, OTG 젠더, 프린터 케이블 연결 순서 애니메이션");
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(-1, -2);
        glp.topMargin = dp(8);
        c.addView(guideView, glp);
        applyGuide();
        applyPrinterState();
        return c;
    }

    private void applyGuide() {
        guideView.setVisibility(guideShown ? View.VISIBLE : View.GONE);
        guideBtn.setText(guideShown ? "▲  연결 방법 닫기" : "📖  프린터 연결 방법 보기");
        if (guideShown) guideView.invalidate();
    }

    private LinearLayout cardFile() {
        LinearLayout c = card();
        c.addView(sectionTitle("2", "파일 선택"));
        fileText = label("", 15, C_SUB, false);
        fileText.setPadding(0, dp(6), 0, dp(6));
        c.addView(fileText);
        pickBtn = tonalButton("", C_PRIMARY, C_PRIMARY_SOFT);
        pickBtn.setOnClickListener(v -> pickFiles());
        c.addView(pickBtn);
        applyFiles();
        return c;
    }

    private void applyFiles() {
        if (pages.isEmpty()) {
            fileText.setText("PDF 파일을 선택하세요. 다른 앱의 [공유] 메뉴에서 이 앱으로 보내도 됩니다.");
            fileText.setTextColor(C_SUB);
            pickBtn.setText("📄  PDF 파일 선택");
        } else {
            fileText.setText(fileNames + "\n총 " + pages.size() + "페이지");
            fileText.setTextColor(C_TEXT);
            pickBtn.setText("다른 파일 선택");
        }
    }

    private LinearLayout cardSettings() {
        LinearLayout c = card();
        c.addView(sectionTitle("3", "인쇄 설정"));

        // 페이지 범위
        c.addView(fieldLabel("페이지 범위"));
        EditText rangeEdit = new EditText(this);
        rangeEdit.setInputType(InputType.TYPE_CLASS_PHONE);   // 숫자·쉼표·하이픈 키패드
        rangeEdit.setHint("전체 (예: 1-3, 5)");
        rangeEdit.setText(range);
        rangeEdit.setTextSize(16);
        rangeEdit.setMinHeight(dp(48));
        rangeEdit.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int d) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int d) { }
            @Override public void afterTextChanged(Editable s) { range = s.toString(); applyActions(); }
        });
        c.addView(rangeEdit, new LinearLayout.LayoutParams(-1, -2));

        // 부수: − / + 스테퍼 (키보드 없이 조작)
        LinearLayout cp = new LinearLayout(this);
        cp.setGravity(Gravity.CENTER_VERTICAL);
        cp.setPadding(0, dp(10), 0, dp(4));
        TextView cl = label("부수", 16, C_TEXT, false);
        cp.addView(cl, new LinearLayout.LayoutParams(0, -2, 1));
        Button minus = stepButton("−");
        copiesText = label("", 18, C_TEXT, true);
        copiesText.setGravity(Gravity.CENTER);
        Button plus = stepButton("+");
        minus.setOnClickListener(v -> { if (copies > 1) copies--; applyCopies(); });
        plus.setOnClickListener(v -> { if (copies < 99) copies++; applyCopies(); });
        minus.setContentDescription("부수 줄이기");
        plus.setContentDescription("부수 늘리기");
        cp.addView(minus, new LinearLayout.LayoutParams(dp(48), dp(48)));
        cp.addView(copiesText, new LinearLayout.LayoutParams(dp(56), -2));
        cp.addView(plus, new LinearLayout.LayoutParams(dp(48), dp(48)));
        c.addView(cp);
        applyCopies();

        c.addView(divider());
        c.addView(switchRow("양면 인쇄", "긴 쪽으로 넘김", duplex, v -> { duplex = v; save("duplex", v); }));
        c.addView(switchRow("사진 모드", "스캔본·사진 위주 PDF에 사용 (전체를 망점으로 표현)", photo, v -> { photo = v; save("photo", v); }));
        c.addView(switchRow("글자 진하게", "흐린 글씨나 얇은 선이 잘 안 보일 때", dark, v -> { dark = v; save("dark", v); }));
        c.addView(divider());

        // 밝기
        brightText = fieldLabel("");
        c.addView(brightText);
        LinearLayout br = new LinearLayout(this);
        br.setGravity(Gravity.CENTER_VERTICAL);
        br.addView(label("어둡게", 13, C_SUB, false));
        brightBar = new SeekBar(this);
        brightBar.setMax(PclWriter.GAMMAS.length - 1);
        brightBar.setProgress(prefs().getInt("bright", PclWriter.DEFAULT_LEVEL));
        brightBar.setMinimumHeight(dp(48));
        brightBar.setContentDescription("그림과 사진 밝기");
        brightBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int v, boolean user) {
                applyBright();
                prefs().edit().putInt("bright", v).apply();
            }
            @Override public void onStartTrackingTouch(SeekBar b) { }
            @Override public void onStopTrackingTouch(SeekBar b) { }
        });
        br.addView(brightBar, new LinearLayout.LayoutParams(0, dp(48), 1));
        br.addView(label("밝게", 13, C_SUB, false));
        c.addView(br);
        TextView hint = label("사진이 검게 뭉치면 오른쪽으로 옮기세요. [미리보기]로 먼저 확인할 수 있어요.", 13, C_SUB, false);
        c.addView(hint);
        applyBright();
        return c;
    }

    private void applyCopies() {
        copiesText.setText(String.valueOf(copies));
        applyActions();
    }

    private void applyBright() {
        int d = brightBar.getProgress() - PclWriter.DEFAULT_LEVEL;
        brightText.setText("그림·사진 밝기: " + (d == 0 ? "기본" : d > 0 ? "밝게 +" + d : "어둡게 " + d));
    }

    private float gamma() { return PclWriter.GAMMAS[prefs().getInt("bright", PclWriter.DEFAULT_LEVEL)]; }

    private void save(String k, boolean v) { prefs().edit().putBoolean(k, v).apply(); }

    // ---------------- 하단 실행 바 ----------------

    private View buildActionBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setBackgroundColor(C_CARD);
        bar.setElevation(dp(8));
        bar.setPadding(dp(16), dp(10), dp(16), dp(12));

        msgText = label("", 14, C_SUB, false);
        msgText.setPadding(0, 0, 0, dp(6));
        bar.addView(msgText);

        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setProgressTintList(ColorStateList.valueOf(C_PRIMARY));
        bar.addView(progressBar, new LinearLayout.LayoutParams(-1, dp(8)));

        actionRow = new LinearLayout(this);
        actionRow.setPadding(0, dp(6), 0, 0);
        previewBtn = outlinedButton("🔍  미리보기", C_PRIMARY);
        previewBtn.setOnClickListener(v -> showPreview());
        printBtn = filledButton("", C_PRIMARY);
        printBtn.setOnClickListener(v -> startPrint());
        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, dp(56), 1);
        lp1.rightMargin = dp(8);
        actionRow.addView(previewBtn, lp1);
        actionRow.addView(printBtn, new LinearLayout.LayoutParams(0, dp(56), 1.6f));
        bar.addView(actionRow);

        cancelBtn = filledButton("■  인쇄 중지", C_ERR);
        cancelBtn.setOnClickListener(v -> {
            cancelled = true;
            say("중지하는 중… 현재 페이지까지만 인쇄됩니다.", C_WARN);
        });
        bar.addView(cancelBtn, new LinearLayout.LayoutParams(-1, dp(56)));
        applyActions();
        return bar;
    }

    /** 실행 바 상태 갱신 (UI 스레드에서만 호출) */
    private void applyActions() {
        if (printBtn == null) return;
        actionRow.setVisibility(printing ? View.GONE : View.VISIBLE);
        cancelBtn.setVisibility(printing ? View.VISIBLE : View.GONE);
        progressBar.setVisibility(printing ? View.VISIBLE : View.GONE);
        if (printing) {
            progressBar.setMax(Math.max(1, progTotal));
            progressBar.setProgress(progCur);
        }
        if (pickBtn != null) pickBtn.setEnabled(!printing);

        int n = selectedCount();
        boolean ready = !pages.isEmpty() && n > 0;
        printBtn.setEnabled(ready);
        previewBtn.setEnabled(ready);
        printBtn.setAlpha(ready ? 1f : 0.45f);
        previewBtn.setAlpha(ready ? 1f : 0.45f);
        printBtn.setText(ready ? "🖨  인쇄 (" + n + "쪽" + (copies > 1 ? " × " + copies + "부" : "") + ")" : "🖨  인쇄");

        String m = msg;
        int col = msgColor;
        if (m.isEmpty()) {
            if (pages.isEmpty()) { m = "② 파일을 선택하면 인쇄할 수 있어요."; col = C_SUB; }
            else if (n == 0) { m = "페이지 범위를 확인해 주세요."; col = C_ERR; }
            else if (printerState != 2) { m = "① 프린터를 연결하고 권한을 허용해 주세요."; col = C_WARN; }
            else { m = "준비 완료! 미리보기로 확인하거나 바로 인쇄하세요."; col = C_OK; }
        }
        msgText.setText(m);
        msgText.setTextColor(col);
    }

    private int selectedCount() {
        try { return parseRange(range, pages.size()).size(); }
        catch (NumberFormatException e) { return 0; }
    }

    /** 사용자에게 보여줄 안내 메시지 + 기록 (어느 스레드에서든 호출 가능) */
    private void say(String s, int color) {
        runOnUiThread(() -> {
            msg = s;
            msgColor = color;
            appendLog(s);
            applyActions();
        });
    }

    private void appendLog(String s) {
        String time = new SimpleDateFormat("HH:mm:ss", Locale.KOREA).format(new Date());
        logBuf.append(time).append("  ").append(s).append('\n');
        if (logBuf.length() > 20000) logBuf.delete(0, logBuf.length() - 15000);
        if (logText != null) logText.setText(logBuf);
    }

    // ---------------- 정보 탭 ----------------

    private View buildInfoTab() {
        LinearLayout col = column();
        col.setPadding(dp(12), 0, dp(12), dp(16));
        if (isWide()) {
            // 넓은 화면에서는 읽기 좋은 폭(약 720dp)으로 가운데 정렬
            int side = Math.max(dp(16), (getResources().getDisplayMetrics().widthPixels - dp(720)) / 2);
            col.setPadding(side, 0, side, dp(16));
        }

        String ver = "";
        try { ver = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception ignored) { }

        LinearLayout about = card();
        about.addView(h2("앱 정보"));
        about.addView(body("M4030 OTG 인쇄  v" + ver + "\n"
                + "삼성 ProXpress M4030ND 기종을 안드로이드 기기에 OTG로 직접 연결해 인쇄하는 개인 제작 비공식 앱입니다."));
        col.addView(about);

        LinearLayout how = card();
        how.addView(h2("사용 방법"));
        how.addView(body("1. 프린터에 연결된 USB 케이블 끝에 OTG 젠더를 꽂습니다.\n"
                + "2. 젠더를 휴대폰·태블릿 충전 단자에 꽂습니다.\n"
                + "3. [USB 권한 허용]을 누르고 허용합니다. (\"항상 이 앱으로 열기\"를 선택하면 다음부터 생략)\n"
                + "4. PDF 파일을 선택하고 설정을 확인합니다.\n"
                + "5. [미리보기]로 확인한 뒤 [인쇄]를 누릅니다."));
        col.addView(how);

        LinearLayout env = card();
        env.addView(h2("지원 환경"));
        env.addView(body("• 기기: 안드로이드 7.0 이상, OTG 지원 휴대폰·태블릿 (아이폰·아이패드 미지원)\n"
                + "• 프린터: 삼성 ProXpress M4030ND (PCL 호환 흑백 레이저 프린터)\n"
                + "• 파일: PDF\n"
                + "• 용지: A4, 흑백 300dpi"));
        col.addView(env);

        LinearLayout faq = card();
        faq.addView(h2("문제 해결"));
        faq.addView(qa("프린터가 인식되지 않아요",
                "케이블과 젠더가 끝까지 꽂혔는지, 프린터 전원이 켜져 있는지 확인하세요. 일부 기기는 설정에서 OTG를 켜야 합니다."));
        faq.addView(qa("같은 장이 계속 나와요 / 인쇄가 멈췄어요",
                "아래 [프린터 리셋 명령 보내기]를 누르세요. 그래도 계속되면 프린터의 취소(X) 버튼을 길게 누르세요."));
        faq.addView(qa("사진이나 그림이 검게 나와요",
                "인쇄 설정의 [그림·사진 밝기]를 오른쪽으로 1~2칸 옮기세요. 스캔본은 [사진 모드]를 켜 보세요."));
        faq.addView(qa("글씨가 흐려요", "[글자 진하게]를 켜세요."));
        faq.addView(qa("메모리 부족 오류가 나요", "다른 앱을 종료한 뒤 다시 시도하세요."));
        Button reset = outlinedButton("프린터 리셋 명령 보내기", C_ERR);
        reset.setOnClickListener(v -> sendReset());
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, dp(52));
        rlp.topMargin = dp(8);
        faq.addView(reset, rlp);
        col.addView(faq);

        LinearLayout terms = card();
        terms.addView(h2("이용 약관"));
        terms.addView(body(TERMS));
        col.addView(terms);

        LinearLayout warn = card();
        warn.addView(h2("주의사항"));
        warn.addView(body(CAUTIONS));
        col.addView(warn);

        LinearLayout logCard = card();
        logCard.addView(h2("진단 기록"));
        logCard.addView(body("문제가 생기면 이 기록을 캡처해 제작자에게 보내 주세요."));
        logText = label(logBuf.length() == 0 ? "(기록 없음)" : logBuf.toString(), 12, C_SUB, false);
        logText.setTypeface(Typeface.MONOSPACE);
        logText.setTextIsSelectable(true);
        logText.setPadding(dp(10), dp(10), dp(10), dp(10));
        logText.setBackground(round(0xFFF5F6F8, dp(8), 0));
        logCard.addView(logText);
        col.addView(logCard);

        return scroll(col);
    }

    private static final String TERMS =
            "제1조 (목적)\n본 약관은 개인이 제작·배포하는 비공식 앱 \"M4030 OTG 인쇄\"(이하 \"앱\")의 이용 조건을 정합니다.\n\n"
            + "제2조 (앱의 성격)\n앱은 무료로 제공되는 비공식 소프트웨어이며, 삼성전자·HP 및 어떠한 기관·단체와도 관련이 없습니다.\n\n"
            + "제3조 (이용자의 책임)\n① 앱을 어떤 장비와 어떤 환경에서 사용할지는 전적으로 이용자가 판단합니다.\n"
            + "② 각 장소·기관의 장비 사용 규정 및 보안 규정을 확인하고 지킬 책임은 이용자에게 있습니다.\n"
            + "③ 본인 소유가 아닌 장비는 관리자의 허가를 받은 경우에만 연결해야 합니다.\n\n"
            + "제4조 (면책)\n제작자는 앱 사용으로 발생하는 기기 고장, 데이터 손실, 용지·토너 소모, 보안사고, 규정 위반에 따른 불이익 등 "
            + "모든 직접·간접 손해에 대하여 책임을 지지 않습니다.\n\n"
            + "제5조 (보증의 부인)\n앱은 \"있는 그대로\" 제공되며, 정상 작동이나 특정 목적에의 적합성을 보증하지 않습니다.\n\n"
            + "제6조 (개인정보)\n앱은 인터넷 권한이 없으며, 선택한 파일과 기록을 기기 밖으로 전송하지 않습니다.\n\n"
            + "제7조 (약관의 변경)\n약관은 앱 업데이트를 통해 변경될 수 있으며, 변경 후 앱을 계속 사용하면 변경된 약관에 동의한 것으로 봅니다.";

    private static final String CAUTIONS =
            "• 인쇄 중에는 케이블이나 젠더를 뽑지 마세요. 프린터에 작업이 남아 엉뚱한 출력이 나올 수 있습니다.\n"
            + "• 보안이 필요한 문서는 인쇄 후 프린터에 남은 출력물이 없는지 확인하세요.\n"
            + "• 앱은 공식 배포 링크에서만 받으세요. 출처를 알 수 없는 수정본은 설치하지 마세요.\n"
            + "• 사용이 끝나면 케이블을 정리하고 프린터를 원래 상태로 돌려 두세요.\n"
            + "• 대량 인쇄 전에는 미리보기와 1장 시험 인쇄로 먼저 확인하세요.";

    private void showTermsDialog() {
        ScrollView sv = new ScrollView(this);
        TextView t = body("앱을 사용하기 전에 아래 내용을 확인해 주세요.\n\n" + TERMS + "\n\n[주의사항]\n" + CAUTIONS);
        t.setPadding(dp(24), dp(8), dp(24), dp(8));
        sv.addView(t);
        new AlertDialog.Builder(this)
                .setTitle("이용 약관 및 주의사항")
                .setView(sv)
                .setCancelable(false)
                .setPositiveButton("동의하고 시작", (d, w) -> prefs().edit().putBoolean(TERMS_KEY, true).apply())
                .setNegativeButton("동의 안 함 (종료)", (d, w) -> finish())
                .show();
    }

    // ---------------- 공통 위젯 ----------------

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(0, 0, 0, dp(8));
        return l;
    }

    private ScrollView scroll(View v) {
        ScrollView s = new ScrollView(this);
        s.setFillViewport(true);
        s.setClipToPadding(false);
        s.addView(v);
        return s;
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(round(C_CARD, dp(16), C_LINE));
        c.setElevation(dp(1));
        c.setPadding(dp(16), dp(14), dp(16), dp(16));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(dp(4), dp(12), dp(4), 0);
        c.setLayoutParams(lp);
        return c;
    }

    private GradientDrawable round(int color, int radius, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radius);
        if (stroke != 0) g.setStroke(dp(1), stroke);
        return g;
    }

    private View sectionTitle(String num, String text) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        TextView badge = label(num, 14, Color.WHITE, true);
        badge.setGravity(Gravity.CENTER);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(C_PRIMARY);
        badge.setBackground(circle);
        r.addView(badge, new LinearLayout.LayoutParams(dp(26), dp(26)));
        TextView t = label(text, 18, C_TEXT, true);
        t.setPadding(dp(10), 0, 0, 0);
        r.addView(t);
        return r;
    }

    private TextView h2(String s) {
        TextView t = label(s, 18, C_TEXT, true);
        t.setPadding(0, 0, 0, dp(8));
        return t;
    }

    private TextView body(String s) {
        TextView t = label(s, 15, C_TEXT, false);
        t.setLineSpacing(0, 1.3f);
        return t;
    }

    private View qa(String q, String a) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(0, dp(6), 0, dp(6));
        l.addView(label("Q. " + q, 15, C_TEXT, true));
        TextView at = label(a, 14, C_SUB, false);
        at.setLineSpacing(0, 1.25f);
        at.setPadding(0, dp(2), 0, 0);
        l.addView(at);
        return l;
    }

    private TextView label(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private TextView fieldLabel(String s) {
        TextView t = label(s, 14, C_SUB, true);
        t.setPadding(0, dp(12), 0, dp(2));
        return t;
    }

    private View divider() {
        View v = new View(this);
        v.setBackgroundColor(C_LINE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(1));
        lp.setMargins(0, dp(10), 0, dp(4));
        v.setLayoutParams(lp);
        return v;
    }

    private interface BoolCb { void on(boolean v); }

    /** 줄 전체를 눌러도 켜지고 꺼지는 스위치 행 (터치 영역 48dp 이상) */
    private View switchRow(String title, String sub, boolean value, BoolCb cb) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(dp(56));
        r.setPadding(0, dp(4), 0, dp(4));
        LinearLayout tx = new LinearLayout(this);
        tx.setOrientation(LinearLayout.VERTICAL);
        tx.addView(label(title, 16, C_TEXT, false));
        tx.addView(label(sub, 13, C_SUB, false));
        r.addView(tx, new LinearLayout.LayoutParams(0, -2, 1));
        Switch sw = new Switch(this);
        sw.setChecked(value);
        sw.setContentDescription(title);
        sw.setOnCheckedChangeListener((b, v) -> cb.on(v));
        r.addView(sw);
        r.setOnClickListener(v -> sw.toggle());
        return r;
    }

    private Button baseButton(String s) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(16);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setStateListAnimator(null);
        b.setMinHeight(dp(52));
        return b;
    }

    private Button filledButton(String s, int color) {
        Button b = baseButton(s);
        b.setBackground(round(color, dp(12), 0));
        b.setTextColor(Color.WHITE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(52));
        lp.topMargin = dp(8);
        b.setLayoutParams(lp);
        return b;
    }

    private Button tonalButton(String s, int fg, int bg) {
        Button b = baseButton(s);
        b.setBackground(round(bg, dp(12), 0));
        b.setTextColor(fg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(52));
        lp.topMargin = dp(8);
        b.setLayoutParams(lp);
        return b;
    }

    private Button outlinedButton(String s, int color) {
        Button b = baseButton(s);
        GradientDrawable g = round(Color.WHITE, dp(12), 0);
        g.setStroke(dp(2), color);
        b.setBackground(g);
        b.setTextColor(color);
        return b;
    }

    private Button stepButton(String s) {
        Button b = baseButton(s);
        b.setTextSize(22);
        b.setPadding(0, 0, 0, 0);
        b.setMinHeight(0);
        b.setMinWidth(0);
        b.setBackground(round(C_PRIMARY_SOFT, dp(24), 0));
        b.setTextColor(C_PRIMARY);
        return b;
    }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    // ======================================================================
    // USB
    // ======================================================================

    private void refreshPrinter() {
        UsbDevice d = UsbPrinter.findPrinter(usbManager);
        if (d == null) printerState = 0;
        else if (!usbManager.hasPermission(d)) printerState = 1;
        else {
            printerState = 2;
            printerName = d.getProductName() != null ? d.getProductName() : "USB 프린터";
        }
        applyPrinterState();
        applyActions();
    }

    private void applyPrinterState() {
        if (statusDot == null) return;
        int color;
        if (printerState == 0) {
            color = C_ERR;
            statusTitle.setText("프린터가 연결되지 않았어요");
            statusSub.setText("OTG 젠더와 케이블 연결을 확인하세요");
        } else if (printerState == 1) {
            color = C_WARN;
            statusTitle.setText("프린터 감지됨 · 권한 필요");
            statusSub.setText("아래 [USB 권한 허용]을 눌러 주세요");
        } else {
            color = C_OK;
            statusTitle.setText("연결됨");
            statusSub.setText(printerName);
        }
        GradientDrawable dot = new GradientDrawable();
        dot.setShape(GradientDrawable.OVAL);
        dot.setColor(color);
        statusDot.setBackground(dot);
        permBtn.setVisibility(printerState == 1 ? View.VISIBLE : View.GONE);
        // 연결이 안 된 상태면 연결 방법 버튼을 더 강조
        guideBtn.setBackground(round(printerState == 0 ? C_ACCENT : C_ACCENT_SOFT, dp(12), 0));
        guideBtn.setTextColor(printerState == 0 ? Color.WHITE : C_ACCENT);
    }

    /** 권한이 있으면 장치를 돌려주고, 없으면 권한을 요청하고 null */
    private UsbDevice deviceWithPermission() {
        UsbDevice d = UsbPrinter.findPrinter(usbManager);
        if (d == null) {
            say("프린터가 연결되어 있지 않습니다. 연결 방법을 확인하세요.", C_ERR);
            if (!guideShown && tab == 0) { guideShown = true; applyGuide(); }
            return null;
        }
        if (usbManager.hasPermission(d)) return d;
        Intent i = new Intent(ACTION_USB_PERMISSION).setPackage(getPackageName());
        int flags = Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;
        usbManager.requestPermission(d, PendingIntent.getBroadcast(this, 0, i, flags));
        say("USB 사용 권한 창에서 [확인]을 눌러 주세요.", C_WARN);
        return null;
    }

    // ======================================================================
    // 파일
    // ======================================================================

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

    @SuppressWarnings("deprecation")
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

    private String displayName(Uri u) {
        try (Cursor c = getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) return c.getString(0);
        } catch (Exception ignored) { }
        String s = u.getLastPathSegment();
        return s != null ? s : "파일";
    }

    private void loadUris(List<Uri> uris) {
        pages.clear();
        StringBuilder sb = new StringBuilder();
        ContentResolver cr = getContentResolver();
        boolean failed = false;
        for (Uri u : uris) {
            String type = cr.getType(u);
            String name = displayName(u);
            boolean pdf = (type != null && type.contains("pdf")) || name.toLowerCase().endsWith(".pdf");
            if (pdf) {
                try (ParcelFileDescriptor fd = cr.openFileDescriptor(u, "r");
                     PdfRenderer r = new PdfRenderer(fd)) {
                    int n = r.getPageCount();
                    for (int p = 0; p < n; p++) pages.add(new PageRef(u, true, p));
                    sb.append("📄 ").append(name).append("  (").append(n).append("쪽)\n");
                } catch (Exception e) {
                    failed = true;
                    appendLog("PDF 열기 실패: " + name + " / " + e.getMessage());
                    sb.append("⚠ ").append(name).append("  (열 수 없음)\n");
                }
            } else {
                pages.add(new PageRef(u, false, 0));
                sb.append("🖼 ").append(name).append('\n');
            }
        }
        fileNames = sb.toString().trim();
        range = "";
        if (tab == 0) showTab(0); else applyActions();
        if (failed) say("일부 파일을 열지 못했습니다. 암호가 걸린 PDF는 인쇄할 수 없어요.", C_ERR);
        else { msg = ""; applyActions(); }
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

    // ======================================================================
    // 인쇄
    // ======================================================================

    private void startPrint() {
        if (printing || pages.isEmpty()) return;
        final List<Integer> sel;
        try {
            sel = parseRange(range, pages.size());
        } catch (NumberFormatException e) {
            say("페이지 범위 형식이 잘못되었습니다. 예: 1-3, 5", C_ERR);
            return;
        }
        if (sel.isEmpty()) { say("인쇄할 페이지가 없습니다.", C_ERR); return; }
        final UsbDevice dev = deviceWithPermission();
        if (dev == null) return;

        final int nCopies = copies;
        final boolean dup = duplex, ph = photo;
        final int threshold = dark ? 215 : 175;
        final float gamma = gamma();

        printing = true;
        cancelled = false;
        progCur = 0;
        progTotal = sel.size() * nCopies;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        say("인쇄 준비 중…", C_PRIMARY);

        new Thread(() -> {
            Bitmap bmp = null;
            String result;
            int color;
            try (UsbPrinter usb = UsbPrinter.open(usbManager, dev)) {
                PclWriter pcl = new PclWriter(usb);
                bmp = Bitmap.createBitmap(PclWriter.PAGE_W, PclWriter.PAGE_H, Bitmap.Config.ARGB_8888);
                pcl.beginJob(dup);
                outer:
                for (int c = 0; c < nCopies; c++) {
                    for (int idx : sel) {
                        if (cancelled) break outer;
                        final int now = progCur + 1;
                        say("전송 중… " + now + " / " + progTotal + "쪽", C_PRIMARY);
                        render(pages.get(idx), bmp);
                        pcl.page(bmp, ph, threshold, gamma, () -> cancelled);
                        runOnUiThread(() -> { progCur = now; applyActions(); });
                    }
                    // 양면 + 여러 부: 다음 부가 새 용지에서 시작하도록
                    if (dup && nCopies > 1 && sel.size() % 2 == 1 && c < nCopies - 1) pcl.blankPage();
                }
                pcl.endJob();
                if (cancelled) { result = "인쇄를 중지했습니다. 이미 보낸 페이지는 인쇄됩니다."; color = C_WARN; }
                else { result = "✔ 전송 완료! 프린터에서 출력물을 확인하세요."; color = C_OK; }
            } catch (Exception e) {
                result = "오류: " + e.getMessage() + " — 케이블 연결을 확인하고 다시 시도하세요.";
                color = C_ERR;
            } catch (OutOfMemoryError e) {
                result = "메모리가 부족합니다. 다른 앱을 종료하고 다시 시도하세요.";
                color = C_ERR;
            } finally {
                if (bmp != null) bmp.recycle();
            }
            final String r = result;
            final int col = color;
            runOnUiThread(() -> {
                printing = false;
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                say(r, col);
            });
        }).start();
    }

    // ======================================================================
    // 미리보기
    // ======================================================================

    private void showPreview() {
        if (printing || pages.isEmpty()) return;
        final List<Integer> sel;
        try {
            sel = parseRange(range, pages.size());
        } catch (NumberFormatException e) {
            say("페이지 범위 형식이 잘못되었습니다. 예: 1-3, 5", C_ERR);
            return;
        }
        if (sel.isEmpty()) return;
        final boolean ph = photo;
        final int threshold = dark ? 215 : 175;
        final float gamma = gamma();

        final Dialog dlg = new Dialog(this, android.R.style.Theme_Material_Light_NoActionBar);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(0xFF3A3F47);

        // 상단: 닫기 + 페이지 표시
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(8), dp(8), dp(16), dp(8));
        Button close = baseButton("✕");
        close.setTextColor(Color.WHITE);
        close.setBackground(null);
        close.setContentDescription("미리보기 닫기");
        top.addView(close, new LinearLayout.LayoutParams(dp(52), dp(52)));
        final TextView label = label("", 17, Color.WHITE, true);
        top.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
        box.addView(top);

        // 가운데: 종이 + 로딩 표시
        FrameLayout stage = new FrameLayout(this);
        final ImageView img = new ImageView(this);
        img.setScaleType(ImageView.ScaleType.FIT_CENTER);
        img.setAdjustViewBounds(true);
        img.setBackgroundColor(Color.WHITE);
        img.setElevation(dp(6));
        FrameLayout.LayoutParams ip = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER);
        stage.addView(img, ip);
        final ProgressBar spin = new ProgressBar(this);
        stage.addView(spin, new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.CENTER));
        stage.setPadding(dp(16), dp(4), dp(16), dp(4));
        box.addView(stage, new LinearLayout.LayoutParams(-1, 0, 1));

        TextView note = label("실제 인쇄될 흑백 점 그대로 표시합니다. 실제 출력은 화면보다 조금 더 진하게 나와요.", 13, 0xFFD5D9DF, false);
        note.setGravity(Gravity.CENTER);
        note.setPadding(dp(16), dp(8), dp(16), dp(4));
        box.addView(note);

        // 하단: 이전 / 다음 / 인쇄
        LinearLayout bar = new LinearLayout(this);
        bar.setPadding(dp(12), dp(8), dp(12), dp(12));
        final Button prev = outlinedButton("◀ 이전", Color.WHITE);
        final Button next = outlinedButton("다음 ▶", Color.WHITE);
        prev.setBackground(round(0x00000000, dp(12), 0xFFFFFFFF));
        next.setBackground(round(0x00000000, dp(12), 0xFFFFFFFF));
        final Button go = filledButton("🖨  이대로 인쇄", C_PRIMARY);
        LinearLayout.LayoutParams l1 = new LinearLayout.LayoutParams(0, dp(52), 1);
        l1.rightMargin = dp(8);
        LinearLayout.LayoutParams l2 = new LinearLayout.LayoutParams(0, dp(52), 1);
        l2.rightMargin = dp(8);
        bar.addView(prev, l1);
        bar.addView(next, l2);
        bar.addView(go, new LinearLayout.LayoutParams(0, dp(52), 1.4f));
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
            label.setText((k + 1) + " / " + sel.size() + "  ·  " + (sel.get(k) + 1) + "쪽");
            spin.setVisibility(View.VISIBLE);
            img.setAlpha(0.4f);
            prev.setEnabled(false);
            next.setEnabled(false);
            new Thread(() -> {
                Bitmap small = null;
                String err = null;
                try {
                    Bitmap full = Bitmap.createBitmap(PclWriter.PAGE_W, PclWriter.PAGE_H, Bitmap.Config.ARGB_8888);
                    render(pages.get(sel.get(k)), full);
                    PclWriter.binarizeInPlace(full, ph, threshold, gamma);
                    small = Bitmap.createScaledBitmap(full, PclWriter.PAGE_W / 2, PclWriter.PAGE_H / 2, true);
                    full.recycle();
                } catch (Exception e) {
                    err = e.getMessage();
                } catch (OutOfMemoryError e) {
                    err = "메모리 부족";
                }
                final Bitmap fs = small;
                final String fe = err;
                runOnUiThread(() -> {
                    loading[0] = false;
                    if (!dlg.isShowing()) { if (fs != null) fs.recycle(); return; }
                    spin.setVisibility(View.GONE);
                    img.setAlpha(1f);
                    if (fs != null) {
                        img.setImageBitmap(fs);
                        if (shown[0] != null) shown[0].recycle();
                        shown[0] = fs;
                    }
                    if (fe != null) label.setText("미리보기 실패: " + fe);
                    prev.setEnabled(cur[0] > 0);
                    next.setEnabled(cur[0] < sel.size() - 1);
                    prev.setAlpha(cur[0] > 0 ? 1f : 0.35f);
                    next.setAlpha(cur[0] < sel.size() - 1 ? 1f : 0.35f);
                });
            }).start();
        };
        prev.setOnClickListener(v -> { if (cur[0] > 0) { cur[0]--; load[0].run(); } });
        next.setOnClickListener(v -> { if (cur[0] < sel.size() - 1) { cur[0]++; load[0].run(); } });
        close.setOnClickListener(v -> dlg.dismiss());
        go.setOnClickListener(v -> { dlg.dismiss(); startPrint(); });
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
                say("리셋 명령을 보냈습니다. 계속 인쇄되면 프린터의 취소(X) 버튼을 길게 누르세요.", C_OK);
            } catch (Exception e) {
                say("오류: " + e.getMessage(), C_ERR);
            }
        }).start();
    }

    // ======================================================================
    // 렌더링
    // ======================================================================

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
            new Canvas(bmp).drawBitmap(img, m, new Paint(Paint.FILTER_BITMAP_FLAG));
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
