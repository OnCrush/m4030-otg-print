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
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.pdf.PdfRenderer;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {
    private static final String ACTION_USB_PERMISSION = "com.otgprint.m4030.USB_PERMISSION";
    private static final int REQ_PICK = 1;
    private static final String TERMS_KEY = "agreed_terms_v2";   // 약관이 바뀌면 숫자를 올려 다시 동의받음

    // ---- 색상 ----
    private static final int C_VIEW_BG = 0xFFE6E9EE, C_BG = 0xFFF3F5F8, C_CARD = 0xFFFFFFFF, C_TEXT = 0xFF1C1F24,
            C_SUB = 0xFF5B6270, C_LINE = 0xFFE1E5EB, C_PRIMARY = 0xFF1565C0, C_PRIMARY_SOFT = 0xFFE5EEFA,
            C_ACCENT = 0xFFE65100, C_OK = 0xFF2E7D32, C_WARN = 0xFFB26A00, C_ERR = 0xFFC62828,
            C_ERR_SOFT = 0xFFFDECEC, C_SEG = 0xFFEDF0F4;

    // ================= 상태 (화면 회전에도 유지) =================
    private UsbManager usbManager;
    private PreviewEngine previewEngine;
    private ViewerEngine viewerEngine;
    private final PrintOptions opts = new PrintOptions();
    private final List<SheetRenderer.PageRef> pages = new ArrayList<>();
    private final List<Float> aspects = new ArrayList<>();
    private List<int[]> sheets = new ArrayList<>();
    private boolean rangeError = false;
    private String docTitle = "";
    private int printerState = 0;        // 0 없음, 1 권한 필요, 2 준비됨
    private String printerName = "";
    private String deviceId = "", deviceIdFor = "", promptedFor = "";
    private boolean ippAvail = false, ippColor = false;
    private String usbKey = "", appliedKey = "";
    private String ippInfo = "";
    private TextView labsInfo;
    private String msg = "";
    private int msgColor = C_SUB;
    private int progCur = 0, progTotal = 0;
    private int previewIndex = 0;
    private boolean advancedShown, barShown = true;
    private final StringBuilder logBuf = new StringBuilder();
    private volatile boolean cancelled = false, printing = false, resetAfter = false;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable previewRefresh = this::refreshPreview;
    private final Runnable hideIndicator = () -> { if (this.pageInd != null) this.pageInd.animate().alpha(0).setDuration(250); };

    // ================= 메인 화면 뷰 =================
    private DocumentView docView;
    private LinearLayout topBar;
    private TextView statusChip, guideChip, printerSub, pageInd, fab;
    private View titleRow;
    private String usbInfo = "";

    // ================= 인쇄 진행 창 =================
    private Dialog progDlg;
    private TextView pdTitle, pdText, pdIcon;
    private ProgressBar pdBar;
    private LinearLayout pdRunButtons;
    private Button pdClose;
    private String lastResult = "";
    private int lastResultColor = C_OK;

    // ================= 인쇄 화면 뷰 =================
    private Dialog printDlg;
    private PreviewPager pager;
    private View spDot;
    private TextView spTitle, spAction, copiesText, brightText, msgText, rangeErr, previewInfo, advToggle;
    private Button printBtn, cancelBtn;
    private ProgressBar progressBar;
    private LinearLayout advancedBox;
    private Switch collateSwitch;

    // ================= 연결 시트 / 정보 =================
    private Dialog connectDlg;
    private View cDot;
    private TextView cTitle, cSub;
    private Button cPerm;
    private TextView logText;

    private final BroadcastReceiver usbReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (ACTION_USB_PERMISSION.equals(i.getAction())
                    && !i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) {
                say("USB 권한이 거부되었어요. 다시 허용해 주세요.", C_ERR);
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
        opts.load(prefs());
        previewEngine = new PreviewEngine(getContentResolver());
        previewEngine.setListener(i -> { if (pager != null) pager.invalidate(); });
        viewerEngine = new ViewerEngine(getContentResolver());
        viewerEngine.setListener(i -> { if (docView != null) docView.invalidate(); });
        buildMain();

        IntentFilter f = new IntentFilter(ACTION_USB_PERMISSION);
        f.addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED);
        f.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(usbReceiver, f, Context.RECEIVER_EXPORTED);
        else registerReceiver(usbReceiver, f);

        if (!prefs().getBoolean(TERMS_KEY, false)) showTermsDialog();
        else {
            if (!NOTES_ID.equals(prefs().getString("seen_notes", ""))) showUpdateNotes();
            askNotificationPermission();
        }
        handleIntent(getIntent());
    }

    @Override
    public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        boolean reopenPrint = printDlg != null && printDlg.isShowing();
        if (reopenPrint) printDlg.dismiss();
        buildMain();
        // 휴대폰 화면에서는 인쇄 화면을 다시 열고, 넓은 화면에서는 메인에 이미 함께 보임
        if (reopenPrint && !isWide()) showPrintScreen();
        if (connectDlg != null && connectDlg.isShowing()) { connectDlg.dismiss(); showConnectSheet(); }
    }

    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); handleIntent(i); }
    @Override protected void onResume() { super.onResume(); refreshPrinter(); }

    @Override
    protected void onDestroy() {
        unregisterReceiver(usbReceiver);
        previewEngine.shutdown();
        viewerEngine.shutdown();
        super.onDestroy();
    }

    private SharedPreferences prefs() { return getSharedPreferences("settings", MODE_PRIVATE); }

    @SuppressWarnings("deprecation")
    private void styleSystemBars(Window w, int color, boolean light) {
        w.setStatusBarColor(color);
        w.setNavigationBarColor(light ? C_VIEW_BG : 0xFF15181C);
        int flags = 0;
        if (light && Build.VERSION.SDK_INT >= 23) flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        if (light && Build.VERSION.SDK_INT >= 26) flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        w.getDecorView().setSystemUiVisibility(flags);
    }

    @SuppressWarnings("deprecation")
    private static void setResize(Window w) { w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE); }

    private boolean isWide() { return getResources().getConfiguration().screenWidthDp >= 720; }

    // ======================================================================
    // 메인 화면 (문서 보기)
    // ======================================================================

    private static final int C_BAR = 0xF5FFFFFF;

    private void buildMain() {
        pager = null; printBtn = null; spDot = null; docView = null; fab = null; pageInd = null;
        styleSystemBars(getWindow(), Color.WHITE, true);
        if (isWide()) { buildWide(); return; }

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(C_VIEW_BG);

        if (pages.isEmpty()) {
            root.addView(emptyState(), new FrameLayout.LayoutParams(-1, -1));
        } else {
            docView = new DocumentView(this, viewerEngine);
            docView.setInsets(dp(100), dp(96));
            docView.setPages(aspects);
            docView.setListener(new DocumentView.Listener() {
                @Override public void onScrolled(float dy, float y) {
                    if (y < dp(20)) showBar(true);
                    else if (dy > dp(2)) showBar(false);
                    else if (dy < -dp(6)) showBar(true);
                }
                @Override public void onPageChanged(int page, int count) {
                    pageInd.setText((page + 1) + " / " + count);
                    pageInd.animate().alpha(1).setDuration(120);
                    ui.removeCallbacks(hideIndicator);
                    ui.postDelayed(hideIndicator, 1300);
                }
            });
            root.addView(docView, new FrameLayout.LayoutParams(-1, -1));
        }

        // 상단 바: 화면 폭 전체, 칸 구분 없는 한 줄 (스크롤하면 숨김)
        topBar = buildTopBar();
        root.addView(topBar, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        barShown = true;

        pageInd = label("", 13, Color.WHITE, true);
        pageInd.setGravity(Gravity.CENTER);
        pageInd.setPadding(dp(12), dp(5), dp(12), dp(5));
        pageInd.setBackground(round(0xB31C1F24, dp(14), 0));
        pageInd.setAlpha(0);
        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START);
        plp.setMargins(dp(16), 0, 0, dp(30));
        root.addView(pageInd, plp);

        fab = label("", 16, Color.WHITE, true);
        fab.setGravity(Gravity.CENTER);
        fab.setPadding(dp(24), 0, dp(26), 0);
        fab.setBackground(round(C_PRIMARY, dp(28), 0));
        fab.setElevation(dp(6));
        fab.setOnClickListener(v -> { if (printing) showProgressWindow(); else showPrintScreen(); });
        FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(-2, dp(56), Gravity.BOTTOM | Gravity.END);
        flp.setMargins(0, 0, dp(18), dp(22));
        root.addView(fab, flp);

        setContentView(root);
        applyPrinterState();
        applyFab();
        refreshPreview();
    }

    /** 넓은 화면(태블릿 가로): 상단 바 + 왼쪽 미리보기 / 오른쪽 연결·파일·옵션·인쇄 버튼을 한 화면에 */
    private void buildWide() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.WHITE);
        topBar = buildTopBar();
        root.addView(topBar, new LinearLayout.LayoutParams(-1, -2));
        root.addView(buildPanel(true), new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
        applyPrinterState();
        refreshPreview();
    }

    /**
     * 상단: 제목 줄(앱 이름 · 파일 · 현재 프린터 · ⓘ) + 얇은 도구 모음.
     * 휴대폰에서 스크롤하면 제목 줄만 숨고 도구 모음은 남는다.
     */
    private LinearLayout buildTopBar() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(C_BAR);
        box.setElevation(dp(2));

        // 제목 줄
        LinearLayout title = new LinearLayout(this);
        title.setGravity(Gravity.CENTER_VERTICAL);
        title.setPadding(dp(16), 0, dp(4), 0);
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout l1 = new LinearLayout(this);
        l1.setGravity(Gravity.CENTER_VERTICAL);
        l1.addView(label("OTG 인쇄", 17, C_TEXT, true));
        TextView file = label(pages.isEmpty() ? "" : "  ·  " + docTitle, 13, C_SUB, false);
        file.setSingleLine(true);
        file.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        l1.addView(file, new LinearLayout.LayoutParams(0, -2, 1));
        texts.addView(l1);
        printerSub = label("", 12, C_SUB, false);
        printerSub.setSingleLine(true);
        printerSub.setEllipsize(TextUtils.TruncateAt.END);
        printerSub.setOnClickListener(v -> showPrinterPicker());
        texts.addView(printerSub);
        title.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
        TextView info = iconButton("ⓘ", "정보 및 이용 약관");
        info.setTextColor(C_SUB);
        info.setOnClickListener(v -> showInfo());
        title.addView(info, new LinearLayout.LayoutParams(dp(44), dp(44)));
        titleRow = title;
        box.addView(title, new LinearLayout.LayoutParams(-1, dp(54)));

        // 도구 모음: 왼쪽은 가로로 밀리는 칩, 오른쪽은 고정 버튼
        LinearLayout tools = new LinearLayout(this);
        tools.setGravity(Gravity.CENTER_VERTICAL);
        tools.setPadding(dp(8), 0, dp(8), dp(6));
        LinearLayout chips = new LinearLayout(this);
        chips.setGravity(Gravity.CENTER_VERTICAL);
        chips.addView(chip("📂 열기", C_PRIMARY, C_PRIMARY_SOFT, v -> { if (!printing) pickFiles(); }));
        statusChip = chip("", C_TEXT, C_SEG, v -> {
            if (printerState == 1) deviceWithPermission(); else showConnectSheet();
        });
        chips.addView(statusChip);
        guideChip = chip("🔌 연결 방법", C_TEXT, 0, v -> showConnectSheet());
        chips.addView(guideChip);
        chips.addView(chip("🖨 프린터 변경", C_TEXT, 0, v -> showPrinterPicker()));
        chips.addView(chip("📑 HWP·Office 인쇄", C_TEXT, 0, v -> showOfficeGuide(null)));
        chips.setPadding(0, 0, dp(28), 0);   // 끝에 여유를 둬서 마지막 칩이 화살표에 가리지 않게

        // 가로 스크롤 + 오른쪽 끝 흐림 + '›' 표시 (더 있다는 것을 알려 줌)
        final android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
        hs.addView(chips);
        FrameLayout scrollBox = new FrameLayout(this);
        scrollBox.addView(hs, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL));
        final TextView more = label("›", 20, C_PRIMARY, true);
        more.setGravity(Gravity.CENTER);
        more.setPadding(dp(14), 0, dp(2), dp(2));
        more.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{0x00FFFFFF, 0xF2FFFFFF, C_BAR}));
        more.setContentDescription("도구 더 보기");
        more.setOnClickListener(v -> hs.smoothScrollBy(dp(160), 0));
        scrollBox.addView(more, new FrameLayout.LayoutParams(dp(34), -1, Gravity.END));
        final TextView less = label("‹", 20, C_PRIMARY, true);
        less.setGravity(Gravity.CENTER);
        less.setPadding(dp(2), 0, dp(14), dp(2));
        less.setBackground(new GradientDrawable(GradientDrawable.Orientation.RIGHT_LEFT, new int[]{0x00FFFFFF, 0xF2FFFFFF, C_BAR}));
        less.setOnClickListener(v -> hs.smoothScrollBy(-dp(160), 0));
        less.setVisibility(View.GONE);
        scrollBox.addView(less, new FrameLayout.LayoutParams(dp(30), -1, Gravity.START));
        final Runnable edges = () -> {
            more.setVisibility(hs.canScrollHorizontally(1) ? View.VISIBLE : View.GONE);
            less.setVisibility(hs.canScrollHorizontally(-1) ? View.VISIBLE : View.GONE);
        };
        hs.getViewTreeObserver().addOnScrollChangedListener(edges::run);
        hs.addOnLayoutChangeListener((v, a, b, c, d, e, f, g, h) -> edges.run());
        // 처음 몇 번은 살짝 밀었다 돌아와서 옆으로 넘길 수 있음을 보여 줌
        int hints = prefs().getInt("toolbar_hint", 0);
        if (hints < 3) {
            prefs().edit().putInt("toolbar_hint", hints + 1).apply();
            ui.postDelayed(() -> { if (hs.canScrollHorizontally(1)) hs.smoothScrollTo(dp(70), 0); }, 900);
            ui.postDelayed(() -> hs.smoothScrollTo(0, 0), 1600);
        }
        tools.addView(scrollBox, new LinearLayout.LayoutParams(0, -2, 1));

        // 오른쪽 고정: 작게
        TextView stop = chip("■ 정지", C_ERR, C_ERR_SOFT, v -> emergencyStop());
        stop.setPadding(dp(9), 0, dp(9), 0);
        tools.addView(stop);
        TextView opt = isWide() ? chip("🖨 인쇄", Color.WHITE, C_PRIMARY, v -> startPrint())
                : chip("⚙ 옵션", Color.WHITE, C_PRIMARY, v -> showPrintScreen());
        opt.setPadding(dp(10), 0, dp(10), 0);
        opt.setContentDescription("인쇄 옵션");
        tools.addView(opt);
        box.addView(tools, new LinearLayout.LayoutParams(-1, dp(40)));
        return box;
    }

    /** 얇은 알약 모양 도구 버튼 */
    private TextView chip(String text, int fg, int bg, View.OnClickListener l) {
        TextView t = label(text, 12, fg, true);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setPadding(dp(11), 0, dp(11), 0);
        if (bg != 0) t.setBackground(round(bg, dp(16), 0));
        else t.setBackground(new android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(0x22000000), null, round(Color.WHITE, dp(16), 0)));
        t.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(30));
        lp.leftMargin = dp(4);
        t.setLayoutParams(lp);
        return t;
    }

    private void showBar(boolean show) {
        if (topBar == null || titleRow == null || show == barShown) return;
        barShown = show;
        topBar.animate().translationY(show ? 0 : -titleRow.getHeight())
                .setDuration(200).setInterpolator(new DecelerateInterpolator());
    }

    private View emptyState() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(dp(32), dp(110), dp(32), dp(32));

        TextView icon = label("📄", 56, C_TEXT, false);
        icon.setGravity(Gravity.CENTER);
        box.addView(icon);
        TextView t = label("인쇄할 PDF를 열어 주세요", 20, C_TEXT, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, dp(12), 0, dp(6));
        box.addView(t);
        TextView s = label("다른 앱의 [공유] 메뉴에서 이 앱을 골라도 돼요.", 14, C_SUB, false);
        s.setGravity(Gravity.CENTER);
        box.addView(s);
        Button open = filledButton("PDF 열기", C_PRIMARY);
        open.setOnClickListener(v -> pickFiles());
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(dp(220), dp(52));
        olp.topMargin = dp(24);
        box.addView(open, olp);
        TextView guide = label("🔌  프린터 연결 방법 보기", 14, C_ACCENT, true);
        guide.setGravity(Gravity.CENTER);
        guide.setMinHeight(dp(48));
        guide.setPadding(dp(12), dp(14), dp(12), 0);
        guide.setOnClickListener(v -> showConnectSheet());
        box.addView(guide);
        TextView office = label("HWP · Word · PPT · Excel 인쇄 방법", 14, C_PRIMARY, true);
        office.setGravity(Gravity.CENTER);
        office.setMinHeight(dp(48));
        office.setPadding(dp(12), dp(4), dp(12), 0);
        office.setOnClickListener(v -> showOfficeGuide(null));
        box.addView(office);
        return box;
    }

    private void applyFab() {
        if (fab == null) return;
        fab.setVisibility(pages.isEmpty() && !printing ? View.GONE : View.VISIBLE);
        if (printing) {
            fab.setText("인쇄 중  " + progCur + " / " + progTotal);
            fab.setBackground(round(0xFF37474F, dp(28), 0));
        } else {
            fab.setText("🖨  인쇄");
            fab.setBackground(round(C_PRIMARY, dp(28), 0));
        }
    }

    // ======================================================================
    // 인쇄 화면 (미리보기 + 옵션)
    // ======================================================================

    /** 휴대폰: [인쇄]를 누르면 열리는 전체 화면 (위 미리보기 / 아래 옵션) */
    private void showPrintScreen() {
        if (isWide()) return;
        refreshPreview();
        final Dialog dlg = new Dialog(this, android.R.style.Theme_Material_Light_NoActionBar);
        printDlg = dlg;
        if (dlg.getWindow() != null) styleSystemBars(dlg.getWindow(), Color.WHITE, true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.WHITE);

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(4), dp(4), dp(16), dp(4));
        TextView close = iconButton("✕", "닫기");
        close.setOnClickListener(v -> dlg.dismiss());
        head.addView(close, new LinearLayout.LayoutParams(dp(48), dp(48)));
        head.addView(label("인쇄", 18, C_TEXT, true), new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(head);
        root.addView(buildPanel(false), new LinearLayout.LayoutParams(-1, 0, 1));

        dlg.setContentView(root);
        if (dlg.getWindow() != null) setResize(dlg.getWindow());
        dlg.setOnDismissListener(d -> {
            if (printDlg == dlg) { printDlg = null; pager = null; printBtn = null; spDot = null; previewInfo = null; }
        });
        dlg.show();
        applyPrinterState();
        applyActions();
    }

    /**
     * 미리보기 + 옵션 + 인쇄 버튼 묶음.
     * @param inline true = 넓은 화면 메인에 바로 표시 (파일 줄 포함), false = 휴대폰 인쇄 화면
     */
    private View buildPanel(boolean inline) {
        // 미리보기 영역
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setBackgroundColor(C_VIEW_BG);
        LinearLayout ph = new LinearLayout(this);
        ph.setGravity(Gravity.CENTER_VERTICAL);
        ph.setPadding(dp(16), dp(10), dp(16), 0);
        ph.addView(label("미리보기", 14, C_TEXT, true), new LinearLayout.LayoutParams(0, -2, 1));
        previewInfo = label("", 12, C_SUB, false);
        ph.addView(previewInfo);
        // 보기 방식: 좌우로 넘기기 / 위아래 스크롤
        final boolean vert = prefs().getBoolean("preview_vertical", isWide());
        final TextView[] modes = new TextView[2];
        LinearLayout seg = new LinearLayout(this);
        seg.setBackground(round(0xFFDDE2E8, dp(14), 0));
        seg.setPadding(dp(2), dp(2), dp(2), dp(2));
        String[] ml = {"↔ 넘기기", "↕ 스크롤"};
        for (int k = 0; k < 2; k++) {
            final int idx = k;
            TextView t = label(ml[k], 12, C_SUB, true);
            t.setGravity(Gravity.CENTER);
            t.setPadding(dp(10), 0, dp(10), 0);
            t.setContentDescription(k == 0 ? "미리보기를 좌우로 넘기기" : "미리보기를 위아래로 스크롤");
            t.setOnClickListener(v -> {
                prefs().edit().putBoolean("preview_vertical", idx == 1).apply();
                for (int j = 0; j < 2; j++) segStyle(modes[j], j == idx);
                if (pager != null) pager.setVertical(idx == 1);
            });
            modes[k] = t;
            seg.addView(t, new LinearLayout.LayoutParams(-2, dp(28)));
            segStyle(t, (k == 1) == vert);
        }
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-2, -2);
        slp.leftMargin = dp(10);
        ph.addView(seg, slp);
        left.addView(ph);
        pager = new PreviewPager(this, previewEngine, false);
        pager.setVertical(vert);
        pager.setIndex(previewIndex);
        pager.setFaceLabel(this::faceLabel);
        pager.setListener(new PreviewPager.Listener() {
            @Override public void onPageChanged(int i) { previewIndex = i; }
            @Override public void onTap(int i) { }
            @Override public void onEmptyTap() { if (pages.isEmpty() && !printing) pickFiles(); }
        });
        if (pages.isEmpty()) pager.setEmptyText("PDF 파일 열기", "여기를 눌러 인쇄할 파일을 고르세요");
        else pager.setEmptyText("인쇄할 면이 없어요", "페이지 범위나 [인쇄할 면]을 확인하세요");
        left.addView(pager, new LinearLayout.LayoutParams(-1, 0, 1));

        // 옵션
        LinearLayout optCol = new LinearLayout(this);
        optCol.setOrientation(LinearLayout.VERTICAL);
        optCol.setPadding(dp(16), dp(4), dp(16), dp(20));
        optCol.addView(printerRow());
        if (inline) optCol.addView(fileRow());
        buildOptions(optCol);
        ScrollView optScroll = new ScrollView(this);
        optScroll.setBackgroundColor(Color.WHITE);
        optScroll.addView(optCol);
        View bar = printBar();

        if (isWide()) {
            LinearLayout row = new LinearLayout(this);
            row.addView(left, new LinearLayout.LayoutParams(0, -1, 1.2f));
            View vline = new View(this);
            vline.setBackgroundColor(C_LINE);
            row.addView(vline, new LinearLayout.LayoutParams(dp(1), -1));
            LinearLayout right = new LinearLayout(this);
            right.setOrientation(LinearLayout.VERTICAL);
            right.setBackgroundColor(Color.WHITE);
            right.addView(optScroll, new LinearLayout.LayoutParams(-1, 0, 1));
            right.addView(bar);
            row.addView(right, new LinearLayout.LayoutParams(0, -1, 1));
            return row;
        }
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        int h = (int) (getResources().getDisplayMetrics().heightPixels * 0.42f);
        col.addView(left, new LinearLayout.LayoutParams(-1, h));
        View sep = new View(this);
        sep.setBackgroundColor(C_LINE);
        col.addView(sep, new LinearLayout.LayoutParams(-1, dp(1)));
        col.addView(optScroll, new LinearLayout.LayoutParams(-1, 0, 1));
        col.addView(bar);
        return col;
    }

    /** 넓은 화면용 파일 줄 */
    private View fileRow() {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12), dp(8), dp(8), dp(8));
        row.setBackground(round(C_SEG, dp(12), 0));
        TextView t = label(pages.isEmpty() ? "선택된 파일 없음" : "📄 " + docTitle + "  ·  " + pages.size() + "쪽", 14,
                pages.isEmpty() ? C_SUB : C_TEXT, !pages.isEmpty());
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        row.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        TextView b = label(pages.isEmpty() ? "PDF 열기" : "변경", 13, Color.WHITE, true);
        b.setPadding(dp(14), dp(8), dp(14), dp(8));
        b.setBackground(round(C_PRIMARY, dp(16), 0));
        b.setOnClickListener(v -> { if (!printing) pickFiles(); });
        row.addView(b);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(8);
        row.setLayoutParams(lp);
        return row;
    }

    /** 인쇄 화면 안의 작은 프린터 상태 줄 */
    private View printerRow() {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12), dp(8), dp(8), dp(8));
        row.setBackground(round(C_SEG, dp(12), 0));
        spDot = new View(this);
        row.addView(spDot, new LinearLayout.LayoutParams(dp(10), dp(10)));
        spTitle = label("", 14, C_TEXT, true);
        spTitle.setPadding(dp(10), 0, 0, 0);
        row.addView(spTitle, new LinearLayout.LayoutParams(0, -2, 1));
        spAction = label("", 13, C_PRIMARY, true);
        spAction.setPadding(dp(12), dp(8), dp(12), dp(8));
        spAction.setBackground(round(Color.WHITE, dp(16), 0));
        spAction.setOnClickListener(v -> {
            if (printerState == 1) deviceWithPermission();
            else if (printerState == 2) showPrinterPicker();
            else showConnectSheet();
        });
        row.addView(spAction);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(12);
        row.setLayoutParams(lp);
        return row;
    }

    private void buildOptions(LinearLayout c) {
        // 부수
        LinearLayout cp = new LinearLayout(this);
        cp.setGravity(Gravity.CENTER_VERTICAL);
        cp.setPadding(0, dp(14), 0, dp(2));
        cp.addView(label("부수", 15, C_TEXT, true), new LinearLayout.LayoutParams(0, -2, 1));
        Button minus = stepButton("−"), plus = stepButton("+");
        minus.setContentDescription("부수 줄이기");
        plus.setContentDescription("부수 늘리기");
        copiesText = label("", 18, C_TEXT, true);
        copiesText.setGravity(Gravity.CENTER);
        minus.setOnClickListener(v -> { if (opts.copies > 1 && !printing) { opts.copies--; applyCopies(); } });
        plus.setOnClickListener(v -> { if (opts.copies < 99 && !printing) { opts.copies++; applyCopies(); } });
        cp.addView(minus, new LinearLayout.LayoutParams(dp(40), dp(40)));
        cp.addView(copiesText, new LinearLayout.LayoutParams(dp(48), -2));
        cp.addView(plus, new LinearLayout.LayoutParams(dp(40), dp(40)));
        c.addView(cp);
        applyCopies();

        c.addView(fieldLabel("페이지 범위"));
        EditText range = new EditText(this);
        range.setInputType(InputType.TYPE_CLASS_PHONE);
        range.setHint("전체  (예: 1-3, 5)");
        range.setText(opts.range);
        range.setTextSize(15);
        range.setSingleLine(true);
        range.setPadding(dp(14), dp(8), dp(14), dp(8));
        range.setBackground(round(C_SEG, dp(10), 0));
        range.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int d) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int d) { }
            @Override public void afterTextChanged(Editable s) {
                opts.range = s.toString();
                ui.removeCallbacks(previewRefresh);
                ui.postDelayed(previewRefresh, 450);
            }
        });
        c.addView(range, new LinearLayout.LayoutParams(-1, dp(44)));
        rangeErr = label("형식을 확인해 주세요. 예: 1-3, 5", 12, C_ERR, false);
        rangeErr.setPadding(dp(4), dp(4), 0, 0);
        c.addView(rangeErr);

        addDuplexOption(c);
        c.addView(fieldLabel("용지"));
        c.addView(segmented(PrintOptions.PAPER_NAMES, opts.paper, v -> { opts.paper = v; onOptionChanged(); }));
        if (labsOn()) {
            // 실험실: 출력 방식을 인쇄 화면에서 바로 바꿀 수 있게
            c.addView(fieldLabel("출력 방식  🧪   지금: " + profile().langName()));
            c.addView(segmented(new String[]{"자동", "PCL", "PS", "IPP"}, prefs().getInt(PrinterProfile.PREF_LANG, 0), v -> setOutputMethod(v)));
        }
        addColorOption(c);
        c.addView(fieldLabel("모아찍기 (한 면에 여러 쪽)"));
        c.addView(segmented(new String[]{"1쪽", "2쪽", "4쪽"}, opts.nup == 4 ? 2 : opts.nup - 1, v -> {
            opts.nup = v == 2 ? 4 : v + 1;
            onOptionChanged();
        }));

        advToggle = label("", 14, C_PRIMARY, true);
        advToggle.setGravity(Gravity.CENTER_VERTICAL);
        advToggle.setMinHeight(dp(48));
        advToggle.setPadding(0, dp(10), 0, 0);
        advToggle.setOnClickListener(v -> { advancedShown = !advancedShown; applyAdvanced(); });
        c.addView(advToggle);

        advancedBox = new LinearLayout(this);
        advancedBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout a = advancedBox;
        a.addView(fieldLabel("방향"));
        a.addView(segmented(new String[]{"자동", "세로", "가로"}, opts.orientation, v -> { opts.orientation = v; onOptionChanged(); }));
        a.addView(fieldLabel("크기"));
        a.addView(segmented(new String[]{"용지에 맞춤", "실제 크기"}, opts.scale, v -> { opts.scale = v; onOptionChanged(); }));
        a.addView(fieldLabel("인쇄할 면"));
        a.addView(segmented(new String[]{"전체", "홀수 면만", "짝수 면만"}, opts.parity, v -> { opts.parity = v; onOptionChanged(); }));
        a.addView(divider());
        a.addView(switchRow("역순으로 인쇄", "마지막 면부터 인쇄", opts.reverse, v -> { opts.reverse = v; onOptionChanged(); }));
        View collateRow = switchRow("한 부씩 인쇄", "", opts.collate, v -> { opts.collate = v; onOptionChanged(); });
        collateSwitch = (Switch) ((LinearLayout) collateRow).getChildAt(1);
        a.addView(collateRow);
        boolean ipp = profile().isIpp();
        if (!ipp) {
        a.addView(switchRow("토너 절약", "검은 부분을 옅게 찍어 토너를 아껴요", opts.tonerSave, v -> { opts.tonerSave = v; onOptionChanged(); }));
        a.addView(switchRow("사진 모드", "스캔본·사진 위주 PDF (전체를 망점으로 표현)", opts.photo, v -> { opts.photo = v; onOptionChanged(); }));
        a.addView(switchRow("글자 진하게", "흐린 글씨나 얇은 선이 잘 안 보일 때", opts.dark, v -> { opts.dark = v; onOptionChanged(); }));
        a.addView(divider());
        }
        brightText = fieldLabel("");
        if (ipp) brightText.setVisibility(View.GONE);
        a.addView(brightText);
        LinearLayout br = new LinearLayout(this);
        br.setGravity(Gravity.CENTER_VERTICAL);
        br.addView(label("어둡게", 12, C_SUB, false));
        SeekBar bar = new SeekBar(this);
        bar.setMax(PclWriter.GAMMAS.length - 1);
        bar.setProgress(opts.bright);
        bar.setContentDescription("그림과 사진 밝기");
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int v, boolean user) { opts.bright = v; applyBright(); }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { onOptionChanged(); }
        });
        br.addView(bar, new LinearLayout.LayoutParams(0, dp(48), 1));
        br.addView(label("밝게", 12, C_SUB, false));
        if (ipp) br.setVisibility(View.GONE);
        a.addView(br);
        TextView reset = label("고급 옵션 기본값으로 되돌리기", 14, C_PRIMARY, true);
        reset.setMinHeight(dp(48));
        reset.setGravity(Gravity.CENTER_VERTICAL);
        reset.setOnClickListener(v -> {
            if (printing) return;
            opts.resetAdvanced();
            opts.save(prefs());
            advancedShown = true;
            // 화면에 남아 있는 스위치·버튼도 새 값으로 다시 그림 (태블릿 한 화면 / 휴대폰 인쇄 화면 모두)
            if (isWide()) buildMain();
            else if (printDlg != null && printDlg.isShowing()) { printDlg.dismiss(); showPrintScreen(); }
            else refreshPreview();
            say("고급 옵션을 기본값으로 되돌렸어요.", C_OK);
        });
        a.addView(reset);
        c.addView(a);
        applyBright();
        applyCollate();
        applyAdvanced();
    }

    private View printBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setBackgroundColor(C_CARD);
        bar.setElevation(dp(10));
        bar.setPadding(dp(16), dp(10), dp(16), dp(12));
        msgText = label("", 13, C_SUB, false);
        msgText.setPadding(dp(2), 0, 0, dp(8));
        bar.addView(msgText);
        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setProgressTintList(ColorStateList.valueOf(C_PRIMARY));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-1, dp(6));
        plp.bottomMargin = dp(8);
        bar.addView(progressBar, plp);
        printBtn = filledButton("", C_PRIMARY);
        printBtn.setTextSize(17);
        printBtn.setOnClickListener(v -> startPrint());
        bar.addView(printBtn, new LinearLayout.LayoutParams(-1, dp(54)));
        cancelBtn = filledButton("■  인쇄 중지", C_ERR);
        cancelBtn.setTextSize(17);
        cancelBtn.setOnClickListener(v -> {
            cancelled = true;
            say("중지하는 중… 지금 보내는 면까지만 인쇄돼요.", C_WARN);
        });
        bar.addView(cancelBtn, new LinearLayout.LayoutParams(-1, dp(54)));
        return bar;
    }

    /** 미리보기 면 아래 표시: "3 / 7", 양면이면 "3 / 7  ·  2장 앞면" */
    private String faceLabel(int i, int n) {
        String s = (i + 1) + " / " + n;
        if (opts.duplex != 0 && opts.parity == 0) s += "  ·  " + (i / 2 + 1) + "장 " + (i % 2 == 0 ? "앞면" : "뒷면");
        return s;
    }

    /** 색상: 컬러 프린터면 선택, 흑백 전용이면 '흑백'으로 잠긴 채 보여줌 */
    /** 화면에 그려진 옵션이 컬러·양면 가능 상태였는지 (바뀌면 옵션을 다시 그림) */
    private Boolean shownColorCap = null, shownDuplexCap = null;

    private void syncColorOption() {
        PrinterProfile p = profile();
        rememberColorCap();
        boolean changed = (shownColorCap != null && shownColorCap != p.color)
                || (shownDuplexCap != null && shownDuplexCap != p.duplex);
        if (changed && !printing) {
            shownColorCap = p.color;
            shownDuplexCap = p.duplex;
            ui.post(this::rebuildPrintUi);    // 프린터 확인 결과에 맞게 잠금을 풀거나 잠금
        }
    }

    /** 양면: 지원하면 선택, 안 되면 '단면'으로 잠긴 채 보여줌 */
    private void addDuplexOption(LinearLayout c) {
        PrinterProfile p = profile();
        shownDuplexCap = p.duplex;
        if (p.duplex) {
            c.addView(fieldLabel("양면"));
            c.addView(segmented(new String[]{"단면", "긴 쪽 넘김", "짧은 쪽 넘김"}, opts.duplex, v -> {
                opts.duplex = v;
                applyCollate();
                onOptionChanged();
            }));
            if (p.duplexForced) c.addView(smallLink("직접 '양면 지원'으로 표시했어요 · 해제", v -> setForceDuplex(false)));
            return;
        }
        if (opts.duplex != 0) opts.duplex = 0;
        c.addView(fieldLabel("양면  ·  이 프린터는 양면 인쇄를 못 하는 것 같아요"));
        View seg = segmented(new String[]{"단면", "🔒 긴 쪽", "🔒 짧은 쪽"}, 0, v -> { });
        seg.setAlpha(0.5f);
        LinearLayout row = (LinearLayout) seg;
        for (int i = 0; i < row.getChildCount(); i++)
            row.getChildAt(i).setOnClickListener(v -> toast("양면이 안 되는 프린터라 단면으로만 인쇄돼요"));
        c.addView(seg);
        TextView tip = label("손으로 양면: [더 보기]의 '홀수 면만'으로 인쇄 → 종이를 뒤집어 넣고 '짝수 면만'", 12, C_SUB, false);
        tip.setPadding(dp(2), dp(6), 0, 0);
        c.addView(tip);
        if (labsOn() && !deviceId.isEmpty())
            c.addView(smallLink("양면 되는 프린터인데 막혀 있나요?  양면 지원으로 표시 ›", v -> setForceDuplex(true)));
    }

    private void setForceDuplex(boolean on) {
        if (printing) return;
        prefs().edit().putBoolean(PrinterProfile.forceDuplexKey(deviceId), on).apply();
        rememberColorCap();
        rebuildPrintUi();
        toast(on ? "양면 지원으로 표시했어요. 시험 인쇄로 확인해 보세요." : "자동 감지로 되돌렸어요");
    }

    private void toast(String s) { android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show(); }

    private void addColorOption(LinearLayout c) {
        PrinterProfile p = profile();
        shownColorCap = p.color;
        if (p.color) {
            c.addView(fieldLabel("색상" + (labsOn() ? "  🧪" : "")));
            c.addView(segmented(new String[]{"🎨 컬러", "흑백"}, opts.color ? 0 : 1, v -> { opts.color = v == 0; onOptionChanged(); }));
            if (p.colorForced) c.addView(smallLink("직접 '컬러 프린터'로 표시했어요 · 해제", v -> setForceColor(false)));
            return;
        }
        String why = !labsOn() ? "M4030ND는 흑백 프린터예요"
                : printerState != 2 ? "프린터를 연결하면 컬러 지원 여부를 확인해요" : "이 프린터는 흑백 전용으로 보여요";
        c.addView(fieldLabel("색상  ·  " + why));
        View seg = segmented(new String[]{"🔒 컬러", "흑백"}, 1, v -> { });
        seg.setAlpha(0.5f);
        // 잠금: 눌러도 바뀌지 않고 이유만 알려줌
        LinearLayout row = (LinearLayout) seg;
        for (int i = 0; i < row.getChildCount(); i++)
            row.getChildAt(i).setOnClickListener(v -> toast("흑백 전용 프린터라 흑백으로만 인쇄돼요"));
        c.addView(seg);
        if (labsOn() && printerState == 2 && !deviceId.isEmpty())
            c.addView(smallLink("컬러 프린터인데 막혀 있나요?  컬러 지원으로 표시 ›", v -> setForceColor(true)));
    }

    private TextView smallLink(String s, View.OnClickListener l) {
        TextView t = label(s, 12, C_PRIMARY, false);
        t.setPadding(dp(2), dp(8), 0, dp(4));
        t.setMinHeight(dp(36));
        t.setOnClickListener(l);
        return t;
    }

    private void setForceColor(boolean on) {
        if (printing) return;
        prefs().edit().putBoolean(PrinterProfile.forceColorKey(deviceId), on).apply();
        if (on) opts.color = true;
        rememberColorCap();
        rebuildPrintUi();
        toast(on ? "컬러 프린터로 표시했어요. 시험 인쇄로 확인해 보세요." : "자동 감지로 되돌렸어요");
    }

    /** 안드로이드 인쇄 서비스가 쓸 수 있게 이 프린터의 컬러 지원 여부를 저장 */
    private void rememberColorCap() {
        if (usbKey.isEmpty() || printerState != 2 || deviceId.isEmpty()) return;
        PrinterProfile p = profile();
        if (prefs().getBoolean("color_cap:" + usbKey, false) != p.color
                || prefs().getBoolean("duplex_cap:" + usbKey, true) != p.duplex)
            prefs().edit().putBoolean("color_cap:" + usbKey, p.color).putBoolean("duplex_cap:" + usbKey, p.duplex).apply();
    }

    /** 출력 방식 변경 (0 자동, 1 PCL, 2 PS, 3 IPP): 저장된 프린터에도 반영하고 옵션 화면을 다시 그림 */
    private void setOutputMethod(int lang) {
        prefs().edit().putBoolean(PrinterProfile.PREF_LABS, true).putInt(PrinterProfile.PREF_LANG, lang).apply();
        if (savedPrinter(usbKey) != null && printerState == 2) saveCurrentPrinter();
        applyPrinterState();
        rebuildPrintUi();
    }

    private void rebuildPrintUi() {
        if (isWide()) buildMain();
        else if (printDlg != null && printDlg.isShowing()) { printDlg.dismiss(); showPrintScreen(); }
        else refreshPreview();
    }

    /** IPP 인쇄가 실패하면 PCL / PostScript 로 다시 해 볼 수 있게 */
    private void offerFallback(String error) {
        if (isFinishing()) return;
        if (progDlg != null) progDlg.dismiss();
        new AlertDialog.Builder(this)
                .setTitle("IPP 인쇄에 실패했어요")
                .setMessage(error + "\n\n다른 방식으로 다시 인쇄해 볼까요? 레이저 프린터는 PCL, 일부 고급 프린터는 PostScript가 잘 돼요. (컬러 프린터면 컬러도 돼요)")
                .setPositiveButton("PCL로 다시 인쇄", (d, w) -> { setOutputMethod(1); startPrint(); })
                .setNeutralButton("PostScript로", (d, w) -> { setOutputMethod(2); startPrint(); })
                .setNegativeButton("닫기", null)
                .show();
    }

    private void applyAdvanced() {
        advancedBox.setVisibility(advancedShown ? View.VISIBLE : View.GONE);
        advToggle.setText(advancedShown ? "옵션 접기  ▲" : "더 보기  ▼   방향 · 크기 · 홀짝 · 토너 절약 · 밝기 …");
    }

    private void applyCollate() {
        if (collateSwitch == null) return;
        boolean dup = opts.duplex != 0;
        collateSwitch.setEnabled(!dup);
        LinearLayout row = (LinearLayout) collateSwitch.getParent();
        row.setAlpha(dup ? 0.5f : 1f);
        TextView sub = (TextView) ((LinearLayout) row.getChildAt(0)).getChildAt(1);
        sub.setText(dup ? "양면 인쇄 중에는 항상 한 부씩 인쇄돼요" : "끄면 같은 면을 부수만큼 연속으로 인쇄");
    }

    private void applyCopies() {
        if (copiesText != null) copiesText.setText(String.valueOf(opts.copies));
        applyActions();
    }

    private void applyBright() {
        int d = opts.bright - PclWriter.DEFAULT_LEVEL;
        brightText.setText("그림·사진 밝기: " + (d == 0 ? "기본" : d > 0 ? "밝게 +" + d : "어둡게 " + d));
    }

    private void onOptionChanged() {
        opts.save(prefs());
        refreshPreview();
    }

    private int paperSheets() {
        return opts.duplex != 0 ? (sheets.size() + 1) / 2 * opts.copies : sheets.size() * opts.copies;
    }

    /** 인쇄 화면 아래 영역 + 떠 있는 버튼 갱신 (UI 스레드) */
    private void applyActions() {
        applyFab();
        applyProgressWindow();
        if (printBtn == null) return;
        printBtn.setVisibility(printing ? View.GONE : View.VISIBLE);
        cancelBtn.setVisibility(printing ? View.VISIBLE : View.GONE);
        progressBar.setVisibility(printing ? View.VISIBLE : View.GONE);
        if (printing) {
            progressBar.setMax(Math.max(1, progTotal));
            progressBar.setProgress(progCur);
        }
        if (rangeErr != null) rangeErr.setVisibility(rangeError ? View.VISIBLE : View.GONE);

        boolean ready = !pages.isEmpty() && !sheets.isEmpty();
        printBtn.setEnabled(ready);
        printBtn.setAlpha(ready ? 1f : 0.4f);
        printBtn.setText(ready ? "🖨  인쇄  ·  종이 " + paperSheets() + "장" : "🖨  인쇄");

        String dupName = opts.duplex == 0 ? "단면" : "양면";
        if (previewInfo != null) {
            previewInfo.setText(PrintOptions.PAPER_NAMES[opts.paper] + " · " + dupName + " · " + sheets.size() + "면"
                    + (opts.nup > 1 ? " (" + opts.nup + "쪽 모아)" : ""));
        }

        String m = msg;
        int col = msgColor;
        if (m.isEmpty()) {
            if (pages.isEmpty()) { m = "PDF 파일을 열면 인쇄할 수 있어요."; col = C_SUB; }
            else if (rangeError) { m = "페이지 범위 형식을 확인해 주세요. (예: 1-3, 5)"; col = C_ERR; }
            else if (sheets.isEmpty()) { m = "인쇄할 면이 없어요. 페이지 범위나 [인쇄할 면]을 확인하세요."; col = C_ERR; }
            else if (printerState != 2) { m = "프린터를 연결하면 바로 인쇄할 수 있어요."; col = C_WARN; }
            else { m = "준비 완료 · " + opts.copies + "부"; col = C_OK; }
        }
        msgText.setText(m);
        msgText.setTextColor(col);
    }

    private void say(String s, int color) {
        runOnUiThread(() -> {
            msg = s;
            msgColor = color;
            appendLog(s);
            applyActions();
            // 인쇄 화면이 닫혀 있으면 짧은 알림으로
            if (printDlg == null && !isWide() && !s.startsWith("전송 중")) android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_LONG).show();
        });
    }

    private void appendLog(String s) {
        String time = new SimpleDateFormat("HH:mm:ss", Locale.KOREA).format(new Date());
        logBuf.append(time).append("  ").append(s).append('\n');
        if (logBuf.length() > 20000) logBuf.delete(0, logBuf.length() - 15000);
        if (logText != null) logText.setText(logBuf);
    }

    private void refreshPreview() {
        PrinterProfile pp = profile();
        if (!pp.duplex && opts.duplex != 0) opts.duplex = 0;     // 양면 안 되는 프린터: 미리보기·장수도 단면 기준
        // 컬러로 인쇄될 때만 컬러 미리보기, 흑백이면 실제 출력처럼 (IPP 는 회색조, PCL·PS 는 흑백 점)
        opts.previewMode = opts.color && pp.color ? 2 : pp.isIpp() ? 1 : 0;
        try {
            List<Integer> sel = SheetRenderer.parseRange(opts.range, pages.size());
            rangeError = false;
            sheets = SheetRenderer.buildSheets(sel, opts);
        } catch (NumberFormatException e) {
            rangeError = true;
            sheets = new ArrayList<>();
        }
        previewEngine.update(pages, sheets, opts);
        previewIndex = Math.max(0, Math.min(previewIndex, sheets.size() - 1));
        if (pager != null) pager.setIndex(previewIndex);
        if (!printing) msg = "";
        applyActions();
    }

    // ======================================================================
    // 연결 시트 (아래에서 올라오는 작은 창)
    // ======================================================================

    /**
     * 안내 창 공통 틀: 내용이 길면 스크롤되고(가장자리 흐림 + 스크롤 막대 + '아래로 더 있어요' 표시),
     * footer 버튼은 항상 아래에 고정되어 보인다.
     */
    private View stickySheet(final LinearLayout content, View footer, float maxFraction) {
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setBackground(content.getBackground());
        content.setBackground(null);
        content.setPadding(content.getPaddingLeft(), content.getPaddingTop(), content.getPaddingRight(), dp(8));
        final int maxH = (int) (getResources().getDisplayMetrics().heightPixels * maxFraction) - (footer == null ? 0 : dp(96));
        final ScrollView sv = new ScrollView(this) {
            @Override protected void onMeasure(int w, int h) {
                super.onMeasure(w, View.MeasureSpec.makeMeasureSpec(maxH, View.MeasureSpec.AT_MOST));
            }
        };
        sv.setVerticalFadingEdgeEnabled(true);
        sv.setFadingEdgeLength(dp(40));
        sv.setScrollbarFadingEnabled(false);      // 스크롤 막대가 사라지지 않게
        sv.setVerticalScrollBarEnabled(true);
        sv.addView(content);
        outer.addView(sv, new LinearLayout.LayoutParams(-1, -2));
        final TextView hint = label("⌄  아래로 내리면 더 있어요", 12, C_PRIMARY, true);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(0, dp(4), 0, dp(4));
        hint.setOnClickListener(v -> sv.smoothScrollBy(0, sv.getHeight() * 2 / 3));
        hint.setVisibility(View.GONE);
        outer.addView(hint, new LinearLayout.LayoutParams(-1, -2));
        final Runnable update = () -> hint.setVisibility(sv.canScrollVertically(1) ? View.VISIBLE : View.GONE);
        sv.getViewTreeObserver().addOnScrollChangedListener(update::run);
        sv.addOnLayoutChangeListener((v, a, b, c2, d, e, f, g, h) -> sv.post(update));
        if (footer != null) {
            LinearLayout foot = new LinearLayout(this);
            foot.setOrientation(LinearLayout.VERTICAL);
            foot.setPadding(dp(20), dp(4), dp(20), dp(16));
            if (footer.getParent() != null) ((ViewGroup) footer.getParent()).removeView(footer);
            foot.addView(footer);
            outer.addView(foot, new LinearLayout.LayoutParams(-1, -2));
        }
        return outer;
    }

    private void showConnectSheet() {
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        connectDlg = dlg;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(10), dp(20), dp(20));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.WHITE);
        float r = dp(22);
        bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        box.setBackground(bg);

        View handle = new View(this);
        handle.setBackground(round(0xFFD0D5DC, dp(3), 0));
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(dp(40), dp(5));
        hlp.gravity = Gravity.CENTER_HORIZONTAL;
        hlp.bottomMargin = dp(12);
        box.addView(handle, hlp);

        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        cDot = new View(this);
        row.addView(cDot, new LinearLayout.LayoutParams(dp(12), dp(12)));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(12), 0, 0, 0);
        cTitle = label("", 17, C_TEXT, true);
        cSub = label("", 13, C_SUB, false);
        texts.addView(cTitle);
        texts.addView(cSub);
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
        TextView x = iconButton("✕", "닫기");
        x.setOnClickListener(v -> dlg.dismiss());
        row.addView(x, new LinearLayout.LayoutParams(dp(44), dp(44)));
        box.addView(row);

        cPerm = filledButton("USB 권한 허용", C_PRIMARY);
        cPerm.setOnClickListener(v -> deviceWithPermission());
        box.addView(cPerm);

        ConnectGuideView guide = new ConnectGuideView(this);
        guide.setContentDescription("프린터 케이블에 OTG 젠더를 끼우고 휴대폰에 꽂는 방법 애니메이션");
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(-1, -2);
        glp.topMargin = dp(14);
        box.addView(guide, glp);
        TextView labs = label("🧪  M4030ND가 아닌 프린터인가요? 실험실 기능", 14, C_PRIMARY, true);
        labs.setGravity(Gravity.CENTER);
        labs.setMinHeight(dp(48));
        labs.setPadding(0, dp(8), 0, 0);
        labs.setOnClickListener(v -> showPrinterPicker());
        box.addView(labs);

        Button closeBtn = baseButton("닫기");
        closeBtn.setTextColor(C_TEXT);
        closeBtn.setBackground(round(C_SEG, dp(14), 0));
        closeBtn.setOnClickListener(v -> dlg.dismiss());
        closeBtn.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(48)));
        dlg.setContentView(stickySheet(box, closeBtn, 0.92f));


        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setGravity(Gravity.BOTTOM);
            int width = isWide() ? Math.min(dp(560), getResources().getDisplayMetrics().widthPixels) : ViewGroup.LayoutParams.MATCH_PARENT;
            w.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
            w.setWindowAnimations(android.R.style.Animation_InputMethod);
        }
        dlg.setOnDismissListener(d -> { if (connectDlg == dlg) { connectDlg = null; cDot = null; } });
        dlg.show();
        applyPrinterState();
    }

    // ======================================================================
    // 실험실 (다른 프린터)
    // ======================================================================

    /** 프린터 선택: M4030ND(기본) / 다른 USB 프린터(실험실) */
    private void showPrinterPicker() {
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(20), dp(20), dp(16));
        box.setBackground(round(Color.WHITE, dp(24), 0));

        box.addView(label("프린터 선택", 19, C_TEXT, true));
        TextView conn = label(printerSummary().replace("  ›", ""), 13, C_SUB, false);
        conn.setPadding(0, dp(4), 0, dp(6));
        box.addView(conn);

        // 저장된 프린터
        List<String[]> saved = savedPrinters();
        if (!saved.isEmpty()) {
            box.addView(fieldLabel("저장된 프린터"));
            for (String[] f : saved) {
                LinearLayout row = new LinearLayout(this);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(12), dp(8), dp(4), dp(8));
                boolean here = f[0].equals(usbKey) && printerState != 0;
                row.setBackground(round(here ? 0xFFE8F5E9 : C_SEG, dp(12), 0));
                LinearLayout tx = new LinearLayout(this);
                tx.setOrientation(LinearLayout.VERTICAL);
                tx.addView(label((here ? "● " : "") + f[1], 14, here ? C_OK : C_TEXT, true));
                tx.addView(label(modeName(f[2], f[3]) + (here ? "  ·  지금 연결됨" : ""), 12, C_SUB, false));
                row.addView(tx, new LinearLayout.LayoutParams(0, -2, 1));
                TextView del = iconButton("✕", "목록에서 지우기");
                del.setTextColor(C_SUB);
                del.setTextSize(16);
                del.setOnClickListener(v -> {
                    removeSavedPrinter(f[0]);
                    dlg.dismiss();
                    showPrinterPicker();
                });
                row.addView(del, new LinearLayout.LayoutParams(dp(40), dp(40)));
                row.setOnClickListener(v -> {     // 이 프린터의 설정 적용
                    prefs().edit().putBoolean(PrinterProfile.PREF_LABS, "1".equals(f[2]))
                            .putInt(PrinterProfile.PREF_LANG, parseInt(f[3])).apply();
                    dlg.dismiss();
                    showPrinterPicker();
                });
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
                rlp.topMargin = dp(6);
                box.addView(row, rlp);
            }
            box.addView(fieldLabel("출력 방식"));
        }
        if (printerState == 2) {
            boolean isSaved = savedPrinter(usbKey) != null;
            Button save = baseButton(isSaved ? "✓ 저장됨 · " + printerDisplayName() : "💾 이 프린터 저장 · " + printerDisplayName());
            save.setTextSize(13);
            save.setTextColor(isSaved ? C_OK : C_PRIMARY);
            save.setBackground(round(isSaved ? 0xFFE8F5E9 : C_PRIMARY_SOFT, dp(14), 0));
            save.setSingleLine(true);
            save.setEllipsize(TextUtils.TruncateAt.END);
            save.setOnClickListener(v -> {
                saveCurrentPrinter();
                say("'" + printerDisplayName() + "'을(를) 프린터 목록에 저장했어요.", C_OK);
                dlg.dismiss();
                showPrinterPicker();
            });
            LinearLayout.LayoutParams svlp = new LinearLayout.LayoutParams(-1, dp(44));
            svlp.topMargin = dp(8);
            box.addView(save, svlp);
        }

        final LinearLayout more = new LinearLayout(this);
        more.setOrientation(LinearLayout.VERTICAL);
        final View[] cards = new View[2];
        cards[0] = choiceCard("Samsung M4030ND", "기본 · 바로 사용 가능", !labsOn(), v -> {
            prefs().edit().putBoolean(PrinterProfile.PREF_LABS, false).apply();
            styleChoice(cards[0], true); styleChoice(cards[1], false);
            more.setVisibility(View.GONE);
            applyPrinterState();
        });
        cards[1] = choiceCard("다른 USB 프린터  🧪 베타", "레이저(PCL·PostScript, 컬러 포함) · 잉크젯 등 IPP 프린터", labsOn(), v -> {
            prefs().edit().putBoolean(PrinterProfile.PREF_LABS, true).apply();
            styleChoice(cards[0], false); styleChoice(cards[1], true);
            more.setVisibility(View.VISIBLE);
            applyLabsInfo();
            applyPrinterState();
        });
        box.addView(cards[0]);
        box.addView(cards[1]);

        more.addView(fieldLabel("출력 방식"));
        more.addView(segmented(new String[]{"자동", "PCL", "PS", "IPP"}, prefs().getInt(PrinterProfile.PREF_LANG, 0), v -> {
            prefs().edit().putInt(PrinterProfile.PREF_LANG, v).apply();
            applyLabsInfo();
            applyPrinterState();
        }));
        labsInfo = label("", 13, C_TEXT, false);
        labsInfo.setLineSpacing(0, 1.3f);
        labsInfo.setPadding(dp(12), dp(10), dp(12), dp(10));
        labsInfo.setBackground(round(C_SEG, dp(12), 0));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(-1, -2);
        ilp.topMargin = dp(12);
        more.addView(labsInfo, ilp);
        Button test = filledButton("🖨  시험 인쇄 (1장)", 0xFF6A1B9A);
        test.setOnClickListener(v -> testPrint());
        more.addView(test);
        TextView guide = label("• PCL·PostScript: 사무용 레이저 (HP·삼성·교세라·리코·제록스·브라더 등)\n"
                + "• IPP: 2015년 무렵 이후의 잉크젯·복합기 대부분 (에어프린트·Mopria 지원 기종). 드라이버 없이 컬러 인쇄\n"
                + "• 저가형 GDI 레이저와 오래된 잉크젯은 지원하지 않아요.\n"
                + "• 먼저 [시험 인쇄]로 확인하세요.", 12, C_SUB, false);
        guide.setLineSpacing(0, 1.3f);
        guide.setPadding(0, dp(12), 0, 0);
        more.addView(guide);
        more.setVisibility(labsOn() ? View.VISIBLE : View.GONE);
        box.addView(more);

        LinearLayout btns = new LinearLayout(this);
        btns.setPadding(0, dp(14), 0, 0);
        Button how = baseButton("🔌 연결 방법");
        how.setTextColor(C_ACCENT);
        how.setBackground(round(0xFFFFF1E5, dp(14), 0));
        how.setOnClickListener(v -> { dlg.dismiss(); showConnectSheet(); });
        Button close = baseButton("완료");
        close.setTextColor(Color.WHITE);
        close.setBackground(round(C_PRIMARY, dp(14), 0));
        close.setOnClickListener(v -> dlg.dismiss());
        LinearLayout.LayoutParams b1 = new LinearLayout.LayoutParams(0, dp(48), 1);
        b1.rightMargin = dp(8);
        btns.addView(how, b1);
        btns.addView(close, new LinearLayout.LayoutParams(0, dp(48), 1));
        // (버튼은 아래 고정 영역으로)

        dlg.setContentView(stickySheet(box, btns, 0.9f));


        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setLayout(Math.min(dp(480), (int) (getResources().getDisplayMetrics().widthPixels * 0.94f)),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        dlg.setOnDismissListener(d -> {
            labsInfo = null;
            if (savedPrinter(usbKey) != null && printerState == 2) saveCurrentPrinter();   // 바꾼 방식 기억
            applyPrinterState();
            // 출력 방식이 바뀌면 옵션 화면 구성도 바뀌므로 다시 그림
            if (isWide()) buildMain();
            else if (printDlg != null && printDlg.isShowing()) { printDlg.dismiss(); showPrintScreen(); }
            else refreshPreview();
        });
        dlg.show();
        applyLabsInfo();
        refreshPrinter();
    }

    private View choiceCard(String title, String sub, boolean selected, View.OnClickListener l) {
        LinearLayout c = new LinearLayout(this);
        c.setGravity(Gravity.CENTER_VERTICAL);
        c.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout tx = new LinearLayout(this);
        tx.setOrientation(LinearLayout.VERTICAL);
        tx.addView(label(title, 15, C_TEXT, true));
        tx.addView(label(sub, 12, C_SUB, false));
        c.addView(tx, new LinearLayout.LayoutParams(0, -2, 1));
        TextView check = label("✓", 18, C_PRIMARY, true);
        c.addView(check);
        c.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(8);
        c.setLayoutParams(lp);
        styleChoice(c, selected);
        return c;
    }

    private void styleChoice(View card, boolean on) {
        GradientDrawable g = round(on ? C_PRIMARY_SOFT : Color.WHITE, dp(14), 0);
        g.setStroke(dp(on ? 2 : 1), on ? C_PRIMARY : C_LINE);
        card.setBackground(g);
        ((LinearLayout) card).getChildAt(1).setVisibility(on ? View.VISIBLE : View.INVISIBLE);
    }

    private void applyLabsInfo() {
        if (labsInfo == null) return;
        if (printerState != 2) {
            labsInfo.setText(printerState == 1 ? "프린터가 감지됐어요. USB 권한을 허용하면 정보를 읽어요." : "프린터를 연결하면 정보를 읽어 와요.");
            return;
        }
        if (deviceId.isEmpty()) { labsInfo.setText("프린터 정보를 읽는 중…  (" + printerName + ")"); return; }
        PrinterProfile p = profile();
        StringBuilder sb = new StringBuilder();
        sb.append("감지된 프린터: ").append(printerDisplayName()).append('\n');
        sb.append("지원 언어: ").append(p.cmd.isEmpty() ? "(알려주지 않음)" : p.cmd).append('\n');
        sb.append("IPP-over-USB: ").append(ippAvail ? "지원 ✓ (드라이버 없이·컬러)" : "지원 안 함").append('\n');
        sb.append("사용할 방식: ").append(p.langName()).append(p.pjl && !p.isIpp() ? " + PJL" : "");
        sb.append("\n양면: ").append(p.duplex ? (p.duplexForced ? "지원 (직접 표시함)" : "지원 ✓") : "안 됨 (양면 옵션 잠금)");
        sb.append("\n컬러: ").append(p.color ? (p.colorForced ? "지원 (직접 표시함)" : "지원 ✓") : "흑백 전용 (색상 옵션 잠금)");
        if (ippAvail) {
            if (ippInfo.isEmpty()) {
                ippInfo = "IPP 정보 읽는 중…";
                final UsbDevice dev = UsbPrinter.findPrinter(usbManager);
                if (dev != null && !printing) new Thread(() -> {
                    String inf = PrintRunner.readIppInfo(usbManager, dev);
                    Boolean col = PrintRunner.cachedIppColor(dev);
                    runOnUiThread(() -> {
                        ippInfo = inf;
                        ippColor = col != null && col;
                        applyLabsInfo();
                        applyPrinterState();
                    });
                }).start();
            }
            if (prefs().getInt(PrinterProfile.PREF_LANG, 0) == 0 && ippColor)
                sb.append("\n→ 컬러 프린터라서 [자동]이 IPP(컬러)를 골랐어요.");
            sb.append("\n\n[IPP] ").append(ippInfo);
        }
        if (!p.note.isEmpty()) sb.append("\n\n⚠ ").append(p.note);
        labsInfo.setText(sb.toString());
        labsInfo.setTextColor(p.note.isEmpty() ? C_TEXT : C_WARN);
    }

    private void testPrint() {
        if (printing) return;
        final UsbDevice dev = deviceWithPermission();
        if (dev == null) return;
        printing = true;
        say("시험 페이지를 보내는 중…", C_PRIMARY);
        new Thread(() -> {
            String r;
            int col;
            try {
                PrinterProfile p = PrintRunner.testPage(prefs(), usbManager, dev);
                r = "시험 페이지를 보냈어요 (" + p.langName() + "). 네 모서리 사각형과 회색 단계가 잘 나오는지 확인하세요.";
                col = C_OK;
            } catch (Exception e) {
                r = "시험 인쇄 실패: " + e.getMessage();
                col = C_ERR;
            }
            final String fr = r;
            final int fc = col;
            runOnUiThread(() -> { printing = false; say(fr, fc); });
        }).start();
    }

    /** HWP·Word·PPT·Excel 등은 해당 앱에서 안드로이드 인쇄 → 이 프린터 선택 */
    private void showOfficeGuide(List<String> names) {
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(20), dp(20), dp(16));
        box.setBackground(round(Color.WHITE, dp(24), 0));
        box.addView(label("HWP · Word · PPT · Excel 인쇄하기", 18, C_TEXT, true));
        if (names != null && !names.isEmpty()) {
            StringBuilder sb = new StringBuilder("이 앱에서 직접 열 수 없는 형식이에요: ");
            for (int k = 0; k < names.size(); k++) sb.append(k == 0 ? "" : ", ").append(names.get(k));
            TextView n = label(sb.toString(), 13, C_WARN, false);
            n.setPadding(0, dp(6), 0, 0);
            box.addView(n);
        }
        OfficePrintGuideView anim = new OfficePrintGuideView(this);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(-1, -2);
        alp.topMargin = dp(12);
        box.addView(anim, alp);
        TextView t = label(OFFICE_HOWTO, 13, C_TEXT, false);
        t.setLineSpacing(0, 1.3f);
        t.setPadding(0, dp(12), 0, 0);
        box.addView(t);
        LinearLayout btns = new LinearLayout(this);
        btns.setPadding(0, dp(14), 0, 0);
        Button set = baseButton("인쇄 서비스 설정");
        set.setTextColor(C_PRIMARY);
        set.setBackground(round(C_PRIMARY_SOFT, dp(14), 0));
        set.setOnClickListener(v -> openPrintSettings());
        Button ok = baseButton("확인");
        ok.setTextColor(Color.WHITE);
        ok.setBackground(round(C_PRIMARY, dp(14), 0));
        ok.setOnClickListener(v -> dlg.dismiss());
        LinearLayout.LayoutParams b1 = new LinearLayout.LayoutParams(0, dp(48), 1);
        b1.rightMargin = dp(8);
        btns.addView(set, b1);
        btns.addView(ok, new LinearLayout.LayoutParams(0, dp(48), 1));
        // (버튼은 아래 고정 영역으로)
        dlg.setContentView(stickySheet(box, btns, 0.9f));


        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setLayout(Math.min(dp(500), (int) (getResources().getDisplayMetrics().widthPixels * 0.94f)),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        dlg.show();
    }

    private static final String OFFICE_HOWTO =
            "이 앱은 안드로이드 기본 인쇄 서비스로도 동작해요.\n\n"
            + "1. 한컴오피스, MS Office, 폴라리스 오피스, 구글 문서 등에서 파일을 엽니다.\n"
            + "2. 메뉴에서 [인쇄]를 누릅니다.\n"
            + "3. 프린터 목록에서 'Samsung M4030ND (OTG)'를 고르고 인쇄합니다.\n\n"
            + "목록에 프린터가 없으면 [인쇄 서비스 설정]에서 'OTG 인쇄 (M4030ND)'를 켜 주세요.";

    private void openPrintSettings() {
        try {
            startActivity(new Intent(android.provider.Settings.ACTION_PRINT_SETTINGS));
        } catch (Exception e) {
            say("설정 > 연결 > 인쇄에서 'OTG 인쇄'를 켜 주세요.", C_WARN);
        }
    }

    // ======================================================================
    // 정보 · 약관
    // ======================================================================

    private void showInfo() {
        final Dialog dlg = new Dialog(this, android.R.style.Theme_Material_Light_NoActionBar);
        if (dlg.getWindow() != null) styleSystemBars(dlg.getWindow(), Color.WHITE, true);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(C_BG);

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setBackgroundColor(Color.WHITE);
        top.setPadding(dp(4), dp(4), dp(16), dp(4));
        TextView back = iconButton("←", "뒤로");
        back.setOnClickListener(v -> dlg.dismiss());
        top.addView(back, new LinearLayout.LayoutParams(dp(48), dp(48)));
        top.addView(label("정보 · 이용 약관", 18, C_TEXT, true));
        box.addView(top);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        int side = isWide() ? Math.max(dp(16), (getResources().getDisplayMetrics().widthPixels - dp(720)) / 2) : dp(12);
        col.setPadding(side, 0, side, dp(20));

        String ver = "";
        try { ver = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception ignored) { }
        LinearLayout about = infoCard("OTG 인쇄", "버전 " + ver + "\n제작: OnCrush\n"
                + "안드로이드 기기를 OTG로 프린터에 직접 연결해 인쇄하는 무료 앱입니다. "
                + "삼성 ProXpress M4030ND를 기본으로 지원하고, 실험실 기능으로 다른 USB 레이저 프린터도 시험해 볼 수 있어요.\n\n"
                + "개인이 만든 비공식 앱이며 삼성전자·HP 등 프린터 제조사와 관련이 없습니다.");
        Button gh = filledButton("소스 코드 · 최신 버전 (GitHub)", 0xFF24292F);
        gh.setOnClickListener(v -> openUrl(REPO_URL));
        about.addView(gh);
        col.addView(about);
        LinearLayout upd = infoCard("앱 업데이트", "지금 버전: v" + ver + "\n"
                + "새 버전을 받아 그대로 설치하면 설정과 저장된 프린터는 유지돼요. "
                + "(이 앱은 인터넷 권한이 없어서 새 버전을 자동으로 확인하지는 않아요)");
        Button dl = filledButton("⬇  최신 버전 받기", C_PRIMARY);
        dl.setOnClickListener(v -> openUrl(APK_URL));
        upd.addView(dl);
        Button rel = baseButton("변경 내역 보기 (GitHub)");
        rel.setTextColor(C_PRIMARY);
        rel.setBackground(round(C_PRIMARY_SOFT, dp(14), 0));
        rel.setOnClickListener(v -> openUrl(REPO_URL + "/releases"));
        LinearLayout.LayoutParams rlp2 = new LinearLayout.LayoutParams(-1, dp(46));
        rlp2.topMargin = dp(8);
        upd.addView(rel, rlp2);
        col.addView(upd);
        col.addView(infoCard("최근 업데이트", NOTES));
        col.addView(foldCard("주요 기능", FEATURES, false));
        col.addView(foldCard("사용 방법", HOWTO, true));

        LinearLayout other = infoCard("다른 앱에서 인쇄하기 (HWP · Word · PPT · Excel)", "");
        OfficePrintGuideView og = new OfficePrintGuideView(this);
        LinearLayout.LayoutParams oglp = new LinearLayout.LayoutParams(-1, -2);
        oglp.topMargin = dp(4);
        other.addView(og, oglp);
        TextView ot = label(OFFICE_HOWTO, 14, C_TEXT, false);
        ot.setLineSpacing(0, 1.35f);
        ot.setPadding(0, dp(10), 0, 0);
        other.addView(ot);
        Button ps = filledButton("인쇄 서비스 설정 열기", C_PRIMARY);
        ps.setOnClickListener(v -> openPrintSettings());
        other.addView(ps);
        col.addView(other);

        col.addView(foldCard("인쇄 옵션 설명", OPTIONS_HELP, false));
        LinearLayout lc = infoCard("🧪 다른 프린터 (실험실 · 베타)", "M4030ND가 아닌 USB 프린터를 꽂으면 자동으로 알려 드려요. "
                + "프린터가 알려 주는 지원 언어를 보고 PCL 또는 PostScript로 보냅니다.\n"
                + "• 잘 될 가능성이 높음: 사무용 레이저(PCL·PostScript), 2015년 무렵 이후 잉크젯·복합기(IPP, 컬러)\n"
                + "• 지원하지 않음: 저가형 GDI 레이저, 오래된 잉크젯");
        Button lb = filledButton("프린터 선택 열기", 0xFF6A1B9A);
        lb.setOnClickListener(v -> showPrinterPicker());
        lc.addView(lb);
        col.addView(lc);
        col.addView(foldCard("지원 환경", ENVIRONMENT, false));
        col.addView(foldCard("문제 해결", TROUBLE, false));
        col.addView(foldCard("주의사항", CAUTIONS, false));
        col.addView(foldCard("이용 약관", TERMS, false));
        col.addView(foldCard("개인정보 처리방침", PRIVACY, false));
        col.addView(foldCard("상표 · 라이선스", LEGAL_NOTICE, false));

        LinearLayout logCard = card();
        logCard.addView(label("진단 기록", 16, C_TEXT, true));
        logText = label(logBuf.length() == 0 ? "(기록 없음)" : logBuf.toString(), 12, C_SUB, false);
        logText.setTypeface(Typeface.MONOSPACE);
        logText.setTextIsSelectable(true);
        logText.setPadding(dp(10), dp(10), dp(10), dp(10));
        logText.setBackground(round(0xFFF5F6F8, dp(8), 0));
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(-1, -2);
        llp.topMargin = dp(8);
        logCard.addView(logText, llp);
        col.addView(logCard);

        ScrollView sv = new ScrollView(this);
        sv.addView(col);
        box.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));
        dlg.setContentView(box);
        dlg.setOnDismissListener(d -> logText = null);
        dlg.show();
    }

    /** 제목을 누르면 펼쳐지는 정보 카드 */
    private LinearLayout foldCard(String title, String body, boolean open) {
        LinearLayout c = card();
        final TextView head = label("", 16, C_TEXT, true);
        head.setMinHeight(dp(32));
        head.setGravity(Gravity.CENTER_VERTICAL);
        final TextView t = label(body, 14, C_TEXT, false);
        t.setLineSpacing(0, 1.35f);
        t.setPadding(0, dp(6), 0, 0);
        t.setTextIsSelectable(true);
        final boolean[] shown = {open};
        Runnable apply = () -> {
            t.setVisibility(shown[0] ? View.VISIBLE : View.GONE);
            head.setText(title + (shown[0] ? "   ▲" : "   ▼"));
        };
        head.setOnClickListener(v -> { shown[0] = !shown[0]; apply.run(); });
        apply.run();
        c.addView(head);
        c.addView(t);
        return c;
    }

    private void openUrl(String url) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); }
        catch (Exception e) { say("브라우저를 열 수 없어요: " + url, C_WARN); }
    }

    private LinearLayout infoCard(String title, String body) {
        LinearLayout c = card();
        c.addView(label(title, 16, C_TEXT, true));
        if (body.isEmpty()) return c;
        TextView t = label(body, 14, C_TEXT, false);
        t.setLineSpacing(0, 1.35f);
        t.setPadding(0, dp(6), 0, 0);
        c.addView(t);
        return c;
    }

    private static final String REPO_URL = "https://github.com/OnCrush/m4030-otg-print";
    private static final String APK_URL = REPO_URL + "/releases/latest/download/OtgPrint.apk";

    private static final String FEATURES =
            "• PDF·사진 문서 보기 (스크롤, 두 손가락 확대)\n"
            + "• 실제 출력과 같은 흑백 미리보기 (좌우로 넘기기, 옵션 바꾸면 바로 반영)\n"
            + "• 부수, 페이지 범위, 양면(긴 쪽/짧은 쪽), 용지 5종, 모아찍기(2·4쪽)\n"
            + "• 방향, 실제 크기, 홀수/짝수 면, 역순, 한 부씩, 토너 절약, 사진 모드, 글자 진하게, 밝기\n"
            + "• 인쇄 진행 창과 [긴급 정지] (같은 장 반복 출력 방지·초기화)\n"
            + "• 안드로이드 기본 인쇄 서비스: 한컴오피스·Office 등 다른 앱에서 바로 인쇄\n"
            + "• 실험실: 다른 USB 프린터 자동 감지 — 레이저(PCL/PostScript), 잉크젯 등 IPP 프린터(컬러)\n"
            + "• 인터넷을 쓰지 않음: 문서가 기기 밖으로 나가지 않아요";

    private static final String HOWTO =
            "1. 프린터 케이블 끝(네모난 USB 단자)에 OTG 젠더를 끼웁니다.\n"
            + "2. 젠더를 휴대폰·태블릿 충전 단자에 꽂습니다. (도구 모음의 [🔌 연결 방법]에 애니메이션이 있어요)\n"
            + "3. 'USB 사용 허용' 창에서 [확인]을 누릅니다. '항상 이 앱으로 열기'를 고르면 다음부터 생략돼요.\n"
            + "4. [📂 열기]로 PDF를 엽니다. 다른 앱의 [공유]에서 이 앱을 골라도 돼요.\n"
            + "5. [⚙ 옵션]에서 미리보기를 보며 설정을 고르고 [인쇄]를 누릅니다.\n"
            + "6. 진행 창에서 상황을 확인하세요. 이상하면 [■ 긴급 정지]를 누르세요.";

    private static final String OPTIONS_HELP =
            "• 부수: 같은 문서를 몇 부 뽑을지. 양면이면 부마다 새 종이에서 시작해요.\n"
            + "• 페이지 범위: 예) 1-3, 5, 8-  (비우면 전체)\n"
            + "• 양면: 긴 쪽 넘김 = 책처럼, 짧은 쪽 넘김 = 달력처럼\n"
            + "• 용지: 프린터에 넣은 종이와 같게 고르세요. 기본 A4\n"
            + "• 모아찍기: 한 면에 2쪽 또는 4쪽을 줄여서 인쇄\n"
            + "• 방향: 자동은 가로로 긴 페이지를 알아서 돌려요\n"
            + "• 크기: 실제 크기는 PDF 원래 크기 그대로 (모아찍기 1쪽일 때)\n"
            + "• 인쇄할 면: 양면 기능이 없을 때 홀수 면 → 종이 뒤집기 → 짝수 면\n"
            + "• 역순: 마지막 면부터. 한 부씩: 끄면 1,1,2,2 순서\n"
            + "• 토너 절약: 검은 부분을 반만 찍어요 (조금 옅어짐)\n"
            + "• 사진 모드: 스캔본·사진 위주 문서용. 글자 진하게: 흐린 글씨용\n"
            + "• 밝기: 사진이 검게 뭉치면 오른쪽(밝게)으로";

    private static final String ENVIRONMENT =
            "• 기기: 안드로이드 7.0 이상, USB OTG를 지원하는 휴대폰·태블릿 (아이폰·아이패드 미지원)\n"
            + "• 준비물: OTG 젠더 (USB-C 또는 마이크로 5핀 → USB-A)\n"
            + "• 기본 프린터: 삼성 ProXpress M4030ND (USB 연결)\n"
            + "• 실험실: PCL5·PostScript 레이저, IPP-over-USB 지원 잉크젯·복합기 (에어프린트·Mopria 기종)\n"
            + "• 파일: PDF, 사진(JPG·PNG). HWP·Office 문서는 해당 앱에서 [인쇄]\n"
            + "• 용지: A4 · B5 · A5 · Letter · Legal, 흑백 300dpi";

    private static final String TROUBLE =
            "Q. 같은 장이 계속 나오거나 엉뚱한 출력이 나와요\n→ 도구 모음의 [■ 정지]를 누르세요. 계속되면 프린터의 취소(X) 버튼을 길게 누르세요.\n\n"
            + "Q. 프린터가 인식되지 않아요 (미연결)\n→ 케이블·젠더가 끝까지 꽂혔는지, 프린터 전원이 켜졌는지 확인하세요. 일부 기기는 설정에서 'OTG 연결'을 켜야 해요. 다른 젠더로도 시험해 보세요.\n\n"
            + "Q. '권한 필요'에서 넘어가지 않아요\n→ [● 권한 필요]를 눌러 USB 사용을 허용하세요. 거부했다면 케이블을 뺐다가 다시 꽂으세요.\n\n"
            + "Q. 사진이 검게 나와요 / 글씨가 흐려요\n→ [옵션 → 더 보기]의 밝기를 오른쪽으로, 또는 [글자 진하게]를 켜세요.\n\n"
            + "Q. 다른 앱의 인쇄 목록에 프린터가 없어요\n→ ⓘ의 [인쇄 서비스 설정 열기]에서 'OTG 인쇄 (M4030ND)'를 켜고, 프린터를 연결한 뒤 몇 초 기다리세요.\n\n"
            + "Q. 양면 인쇄가 안 돼요\n→ 단면으로 두고 [인쇄할 면]에서 홀수 면 → 종이 뒤집기 → 짝수 면 순서로 인쇄하세요.\n\n"
            + "Q. 업데이트가 설치되지 않아요\n→ v1.8 이전 버전은 서명 키가 달라요. 한 번만 삭제 후 다시 설치하세요.";

    private static final String TERMS =
            "제1조 (목적)\n이 약관은 OnCrush(이하 \"제작자\")가 무료로 배포하는 앱 \"OTG 인쇄\"(이하 \"앱\")의 이용 조건을 정합니다.\n\n"
            + "제2조 (앱의 성격)\n① 앱은 개인이 제작한 무료 비공식 소프트웨어입니다.\n"
            + "② 앱은 삼성전자, HP Inc. 등 프린터 제조사 및 어떠한 기관·단체와도 제휴하거나 후원받지 않았습니다.\n\n"
            + "제3조 (이용자의 책임)\n① 앱을 어떤 장비와 환경에서 사용할지는 이용자가 판단합니다.\n"
            + "② 이용자는 각 장소·기관의 장비 사용 규정과 보안 규정을 확인하고 지켜야 합니다.\n"
            + "③ 본인 소유가 아닌 장비는 관리자의 허가를 받은 경우에만 연결해야 합니다.\n"
            + "④ 인쇄하는 문서의 저작권 등 권리 문제는 이용자에게 책임이 있습니다.\n\n"
            + "제4조 (책임의 제한)\n① 앱은 무료로 제공되며, 제작자는 고의 또는 중대한 과실이 없는 한 앱의 사용 또는 사용할 수 없음으로 인해 발생한 "
            + "기기 고장, 데이터 손실, 용지·토너 소모, 보안사고, 규정 위반에 따른 불이익 등의 손해에 대하여 책임을 지지 않습니다.\n"
            + "② 이용자가 이 약관이나 관련 규정을 지키지 않아 발생한 손해에 대하여 제작자는 책임을 지지 않습니다.\n\n"
            + "제5조 (보증의 부인)\n관련 법령이 허용하는 범위에서 앱은 \"있는 그대로\" 제공되며, 모든 기기·프린터에서의 정상 작동이나 특정 목적에의 적합성을 보증하지 않습니다. "
            + "실험실(베타) 기능은 시험용입니다.\n\n"
            + "제6조 (개인정보)\n앱은 개인정보를 수집하지 않습니다. 자세한 내용은 개인정보 처리방침을 따릅니다.\n\n"
            + "제7조 (지식재산권)\n앱의 소스 코드는 MIT 라이선스로 공개됩니다. 다른 회사의 상표는 각 소유자의 것입니다.\n\n"
            + "제8조 (약관의 변경)\n제작자는 필요한 경우 약관을 변경할 수 있으며, 변경 내용은 앱 업데이트 후 첫 실행 화면에서 알리고 다시 동의를 받습니다.\n\n"
            + "부칙\n이 약관은 2026년 11월 28일부터 적용합니다.";

    private static final String PRIVACY =
            "1. 수집하는 개인정보: 없음\n"
            + "앱은 인터넷 권한이 없으며, 어떤 정보도 제작자나 외부 서버로 보내지 않습니다.\n\n"
            + "2. 기기 안에서만 처리하는 정보\n"
            + "• 선택한 문서: 화면 표시와 인쇄를 위해 기기 안에서만 읽습니다. 다른 앱에서 인쇄할 때 만드는 임시 파일은 인쇄가 끝나면 지웁니다.\n"
            + "• 인쇄 설정: 다음 사용을 위해 기기 안에 저장합니다. 앱을 삭제하면 함께 지워집니다.\n"
            + "• 진단 기록: 앱이 켜져 있는 동안만 메모리에 있고, 앱을 종료하면 사라집니다.\n\n"
            + "3. 사용하는 권한\n• USB 장치 접근: 연결한 프린터와 통신할 때만 사용합니다.\n• 알림: 인쇄 진행 상황을 상단 알림에 보여줄 때만 사용합니다 (허용하지 않아도 인쇄는 돼요).\n\n"
            + "4. 문의: " + "github.com/OnCrush/m4030-otg-print";

    private static final String LEGAL_NOTICE =
            "상표\nSamsung, ProXpress는 삼성전자의 상표입니다. HP, LaserJet, PCL은 HP Inc.의 상표이고, PostScript는 Adobe의 상표입니다. "
            + "Android는 Google LLC의 상표입니다. 한컴오피스, Microsoft Office, Polaris Office 등은 각 소유자의 상표입니다. "
            + "이 앱은 호환 기기와 앱을 설명하기 위해서만 이름을 사용하며, 해당 회사와 관련이 없습니다.\n\n"
            + "라이선스 (MIT)\nCopyright (c) 2026 OnCrush\n"
            + "이 소프트웨어와 문서의 사본을 얻은 누구나 제한 없이 사용·복사·수정·병합·배포·재허가·판매할 수 있습니다. "
            + "단, 위 저작권 표시와 이 허가 표시를 모든 사본에 포함해야 합니다. "
            + "이 소프트웨어는 어떠한 종류의 보증도 없이 \"있는 그대로\" 제공됩니다.\n\n"
            + "오픈소스\n외부 라이브러리를 쓰지 않으며, 안드로이드 기본 기능만 사용합니다.";

    private static final String CAUTIONS =
            "• 인쇄 중에는 케이블이나 젠더를 뽑지 마세요. 프린터에 작업이 남아 엉뚱한 출력이 나올 수 있습니다.\n"
            + "• 이상 출력이 계속되면 도구 모음의 [■ 정지]를 누르세요.\n"
            + "• 공용 장비는 관리자 허가와 보안 규정을 꼭 확인하세요. 군·관공서 등에서는 개인 기기 연결이 금지될 수 있어요.\n"
            + "• 보안이 필요한 문서는 인쇄 후 프린터에 남은 출력물이 없는지 확인하세요.\n"
            + "• 앱은 공식 배포 링크(GitHub)에서만 받으세요. 출처를 알 수 없는 수정본은 설치하지 마세요.\n"
            + "• 대량 인쇄 전에는 미리보기와 1장 시험 인쇄로 먼저 확인하세요.";

    /** 업데이트할 때마다 바꿔 줄 것: 내용이 바뀌면 다음 실행 때 한 번 표시 */
    private static final String NOTES_ID = "2026-11-28-m";
    private static final String NOTES_TITLE = "업데이트 내용";
    private static final String NOTES =
            "• 인쇄 진행 알림: 이 앱이든 다른 앱이든 인쇄하는 동안 상단 알림에 '3 / 10면 보내는 중'과 진행 막대가 떠요. 알림의 [중지]로 멈출 수도 있어요.\n"
            + "• 안내 애니메이션을 밀면 다음 단계가 옆에서 따라 들어와요 (손가락을 따라 부드럽게 넘어가요).\n"
            + "• 🧪 양면이 안 되는 프린터는 양면 옵션이 '단면'으로 잠겨요. 손으로 양면 하는 방법도 알려줘요.\n"
            + "• 미리보기 축소, 면 아래 페이지·앞뒷면 표시 (지난 업데이트)";

    private void showUpdateNotes() {
        String ver = "";
        try { ver = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception ignored) { }
        new AlertDialog.Builder(this)
                .setTitle("🎉 " + NOTES_TITLE + (ver.isEmpty() ? "" : "  (v" + ver + ")"))
                .setMessage(NOTES)
                .setPositiveButton("확인", null)
                .setOnDismissListener(d -> prefs().edit().putString("seen_notes", NOTES_ID).apply())
                .show();
    }

    private void showTermsDialog() {
        ScrollView sv = new ScrollView(this);
        sv.setVerticalFadingEdgeEnabled(true);
        sv.setFadingEdgeLength(dp(40));
        sv.setScrollbarFadingEnabled(false);
        TextView t = label("앱을 사용하기 전에 아래 내용을 확인해 주세요.\n\n" + TERMS + "\n\n[주의사항]\n" + CAUTIONS, 14, C_TEXT, false);
        t.setLineSpacing(0, 1.3f);
        t.setPadding(dp(24), dp(8), dp(24), dp(8));
        sv.addView(t);
        new AlertDialog.Builder(this)
                .setTitle("이용 약관 및 주의사항")
                .setView(sv)
                .setCancelable(false)
                .setPositiveButton("동의하고 시작", (d, w) -> {
                    prefs().edit().putBoolean(TERMS_KEY, true).putString("seen_notes", NOTES_ID).apply();
                    askNotificationPermission();
                })
                .setNegativeButton("동의 안 함 (종료)", (d, w) -> finish())
                .show();
    }

    // ======================================================================
    // 공통 위젯
    // ======================================================================

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(round(C_CARD, dp(16), C_LINE));
        c.setPadding(dp(16), dp(14), dp(16), dp(16));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(0, dp(12), 0, 0);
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

    private TextView label(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private TextView iconButton(String s, String desc) {
        TextView t = label(s, 20, C_TEXT, false);
        t.setGravity(Gravity.CENTER);
        t.setContentDescription(desc);
        return t;
    }

    private TextView fieldLabel(String s) {
        TextView t = label(s, 13, C_SUB, true);
        t.setPadding(dp(2), dp(14), 0, dp(6));
        return t;
    }

    private View divider() {
        View v = new View(this);
        v.setBackgroundColor(C_LINE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(1));
        lp.setMargins(0, dp(14), 0, dp(4));
        v.setLayoutParams(lp);
        return v;
    }

    private interface IntCb { void on(int v); }
    private interface BoolCb { void on(boolean v); }

    private View segmented(String[] labels, int selected, IntCb cb) {
        LinearLayout row = new LinearLayout(this);
        row.setBackground(round(C_SEG, dp(12), 0));
        row.setPadding(dp(3), dp(3), dp(3), dp(3));
        final TextView[] items = new TextView[labels.length];
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            TextView t = label(labels[i], 13, C_SUB, true);
            t.setGravity(Gravity.CENTER);
            t.setSingleLine(true);
            t.setOnClickListener(v -> {
                if (printing) return;
                for (int k = 0; k < items.length; k++) segStyle(items[k], k == idx);
                cb.on(idx);
            });
            items[i] = t;
            row.addView(t, new LinearLayout.LayoutParams(0, dp(38), 1));
            segStyle(t, i == selected);
        }
        return row;
    }

    private void segStyle(TextView t, boolean on) {
        t.setBackground(on ? round(Color.WHITE, dp(10), 0) : null);
        t.setElevation(on ? dp(1) : 0);
        t.setTextColor(on ? C_PRIMARY : C_SUB);
        t.setSelected(on);
    }

    private View switchRow(String title, String sub, boolean value, BoolCb cb) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(dp(54));
        LinearLayout tx = new LinearLayout(this);
        tx.setOrientation(LinearLayout.VERTICAL);
        tx.addView(label(title, 15, C_TEXT, false));
        tx.addView(label(sub, 12, C_SUB, false));
        r.addView(tx, new LinearLayout.LayoutParams(0, -2, 1));
        Switch sw = new Switch(this);
        sw.setChecked(value);
        sw.setContentDescription(title);
        sw.setOnCheckedChangeListener((b, v) -> cb.on(v));
        r.addView(sw);
        r.setOnClickListener(v -> { if (sw.isEnabled() && !printing) sw.toggle(); });
        return r;
    }

    private Button baseButton(String s) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(15);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setStateListAnimator(null);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        return b;
    }

    private Button filledButton(String s, int color) {
        Button b = baseButton(s);
        b.setBackground(round(color, dp(14), 0));
        b.setTextColor(Color.WHITE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(50));
        lp.topMargin = dp(12);
        b.setLayoutParams(lp);
        return b;
    }

    private Button stepButton(String s) {
        Button b = baseButton(s);
        b.setTextSize(19);
        b.setPadding(0, 0, 0, 0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setBackground(round(C_PRIMARY_SOFT, dp(20), 0));
        b.setTextColor(C_PRIMARY);
        return b;
    }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    // ======================================================================
    // USB
    // ======================================================================

    private void refreshPrinter() {
        UsbDevice d = UsbPrinter.findPrinter(usbManager);
        usbInfo = d == null ? "" : String.format(Locale.US, "(USB %04X:%04X)", d.getVendorId(), d.getProductId());
        ippAvail = IppUsb.supported(d);
        usbKey = d == null ? "" : String.format(Locale.US, "%04x:%04x", d.getVendorId(), d.getProductId());
        if (d != null && !usbKey.equals(appliedKey)) {
            appliedKey = usbKey;
            String[] e = savedPrinter(usbKey);
            if (e != null) {     // 저장된 프린터면 그 설정을 바로 적용
                prefs().edit().putBoolean(PrinterProfile.PREF_LABS, "1".equals(e[2]))
                        .putInt(PrinterProfile.PREF_LANG, parseInt(e[3])).apply();
                promptedFor = d.getDeviceName();
                say("저장된 프린터 '" + e[1] + "' 설정을 불러왔어요.", C_OK);
            }
        }
        if (d == null) printerState = 0;
        else if (!usbManager.hasPermission(d)) printerState = 1;
        else {
            printerState = 2;
            String pn = null;
            try { pn = d.getProductName(); } catch (Exception ignored) { }
            String mf = null;
            try { mf = d.getManufacturerName(); } catch (Exception ignored) { }
            printerName = pn == null || pn.trim().isEmpty() ? "USB 프린터"
                    : (mf != null && !pn.toLowerCase(Locale.ROOT).contains(mf.toLowerCase(Locale.ROOT).split(" ")[0]) ? mf + " " + pn : pn);
            if (!d.getDeviceName().equals(deviceIdFor) && !printing) {
                deviceIdFor = d.getDeviceName();
                final UsbDevice dev = d;
                new Thread(() -> {
                    String id = PrintRunner.readDeviceId(usbManager, dev);
                    // Device ID 에 모델명이 없고 IPP 를 지원하면 IPP 로 이름을 물어봄
                    if (IppUsb.supported(dev)) {
                        String inf = PrintRunner.readIppInfo(usbManager, dev);
                        Boolean col = PrintRunner.cachedIppColor(dev);
                        runOnUiThread(() -> { ippInfo = inf; ippColor = col != null && col; });
                    }
                    runOnUiThread(() -> {
                        deviceId = id;
                        applyPrinterState();
                        applyLabsInfo();
                        maybePromptOtherPrinter();
                    });
                }).start();
            }
        }
        if (d == null) { deviceId = ""; deviceIdFor = ""; ippInfo = ""; appliedKey = ""; ippColor = false; }
        applyPrinterState();
        applyActions();
    }

    /** M4030ND가 아닌 프린터가 꽂히면 (연결마다 한 번) 실험실로 안내 */
    private void maybePromptOtherPrinter() {
        if (!otherPrinterWithoutLabs() || deviceIdFor.equals(promptedFor) || isFinishing()) return;
        promptedFor = deviceIdFor;
        PrinterProfile p = PrinterProfile.resolve(prefs(), deviceId);
        String name = p.displayName().isEmpty() ? "알 수 없는 프린터 " + usbInfo : p.displayName();
        new AlertDialog.Builder(this)
                .setTitle("🧪 다른 프린터가 연결됐어요")
                .setMessage(name + "\n\n이 앱은 기본적으로 삼성 M4030ND에 맞춰져 있어요. "
                        + "다른 프린터는 '실험실(베타)' 기능으로 시험해 볼 수 있어요. "
                        + (ippAvail ? "이 프린터는 드라이버 없는 인쇄(IPP)를 지원해서 컬러로도 인쇄할 수 있을 것 같아요.\n\n" : "\n\n")
                        + "지원 언어: " + (p.cmd.isEmpty() ? "(알려주지 않음)" : p.cmd))
                .setPositiveButton("실험실로 이동", (d, w) -> {
                    prefs().edit().putBoolean(PrinterProfile.PREF_LABS, true).putInt(PrinterProfile.PREF_LANG, 0).apply();
                    saveCurrentPrinter();
                    showPrinterPicker();
                })
                .setNegativeButton("나중에", null)
                .show();
    }

    private PrinterProfile profile() {
        UsbDevice d = printerState == 2 ? UsbPrinter.findPrinter(usbManager) : null;
        return PrinterProfile.resolve(prefs(), deviceId, ippAvail, ippColor)
                .withDuplex(prefs(), deviceId, d == null ? null : PrintRunner.cachedIppDuplex(d));
    }
    private boolean labsOn() { return prefs().getBoolean(PrinterProfile.PREF_LABS, false); }

    /** 연결된 프린터 이름: Device ID → 저장한 이름 → IPP 모델명 → USB 제품명 */
    private String printerDisplayName() {
        String n = profile().displayName();
        if (!n.isEmpty()) return n;
        String[] e = savedPrinter(usbKey);
        if (e != null && !e[1].isEmpty()) return e[1];
        if (!ippInfo.isEmpty() && !ippInfo.startsWith("IPP") && !ippInfo.contains("…")) {
            String first = ippInfo.split("\n")[0].trim();
            if (!first.isEmpty() && !first.startsWith("형식")) return first;
        }
        return printerName.isEmpty() ? "USB 프린터" : printerName;
    }

    // ---------------- 저장된 프린터 목록 ----------------
    // 형식: 줄마다 "키(vid:pid) \t 이름 \t 실험실(0/1) \t 출력방식"

    private static int parseInt(String s) { try { return Integer.parseInt(s.trim()); } catch (Exception e) { return 0; } }

    private List<String[]> savedPrinters() {
        List<String[]> l = new ArrayList<>();
        for (String line : prefs().getString("saved_printers", "").split("\n")) {
            String[] f = line.split("\t");
            if (f.length >= 4 && !f[0].isEmpty()) l.add(f);
        }
        return l;
    }

    private String[] savedPrinter(String key) {
        if (key == null || key.isEmpty()) return null;
        for (String[] f : savedPrinters()) if (f[0].equals(key)) return f;
        return null;
    }

    private void storePrinters(List<String[]> l) {
        StringBuilder sb = new StringBuilder();
        for (String[] f : l) sb.append(f[0]).append('\t').append(f[1]).append('\t').append(f[2]).append('\t').append(f[3]).append('\n');
        prefs().edit().putString("saved_printers", sb.toString()).apply();
    }

    /** 지금 연결된 프린터를 현재 출력 방식과 함께 저장 (이미 있으면 갱신) */
    private void saveCurrentPrinter() {
        if (usbKey.isEmpty()) return;
        String name = printerDisplayName().replace('\t', ' ').replace('\n', ' ');
        List<String[]> l = savedPrinters();
        l.removeIf(f -> f[0].equals(usbKey));
        l.add(0, new String[]{usbKey, name, labsOn() ? "1" : "0", String.valueOf(prefs().getInt(PrinterProfile.PREF_LANG, 0))});
        storePrinters(l);
    }

    private void removeSavedPrinter(String key) {
        List<String[]> l = savedPrinters();
        l.removeIf(f -> f[0].equals(key));
        storePrinters(l);
    }

    private static String modeName(String labs, String lang) {
        if (!"1".equals(labs)) return "M4030ND 기본 방식";
        int k = parseInt(lang);
        return "🧪 " + (k == 1 ? "PCL" : k == 2 ? "PostScript" : k == 3 ? "IPP" : "자동");
    }

    /** M4030ND가 아닌 프린터가 실험실 꺼진 상태로 연결됐는지 */
    private boolean otherPrinterWithoutLabs() {
        return printerState == 2 && !deviceId.isEmpty() && !PrinterProfile.isM4030(deviceId) && !labsOn();
    }

    private GradientDrawable dot(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        return g;
    }

    /** 상단 칩 · 인쇄 화면 · 연결 시트의 상태 표시를 한꺼번에 갱신 */
    private void applyPrinterState() {
        int color = printerState == 0 ? C_ERR : printerState == 1 ? C_WARN : C_OK;
        String shortText = printerState == 0 ? "미연결" : printerState == 1 ? "권한 필요" : "연결됨";
        String title = printerState == 0 ? "프린터가 연결되지 않았어요" : printerState == 1 ? "프린터 감지됨 · 권한 필요" : "프린터 연결됨";
        String sub = printerState == 0 ? "아래 순서대로 연결해 주세요" : printerState == 1 ? "[USB 권한 허용]을 눌러 주세요"
                : otherPrinterWithoutLabs() ? printerDisplayName() + " · M4030ND가 아니에요. 🧪 실험실에서 시험해 보세요"
                : printerDisplayName() + (labsOn() ? " · 🧪 " + profile().langName() : "");

        if (statusChip != null) {
            statusChip.setText("● " + shortText);
            statusChip.setTextColor(color);
            int soft = printerState == 0 ? 0xFFFDECEC : printerState == 1 ? 0xFFFFF4E0 : 0xFFE8F5E9;
            statusChip.setBackground(round(soft, dp(16), 0));
            // 연결 전에는 [연결 방법]을 주황색으로 강조
            guideChip.setTextColor(printerState == 0 ? C_ACCENT : C_TEXT);
        }
        if (printerSub != null) printerSub.setText(printerSummary());
        if (spDot != null) {
            spDot.setBackground(dot(color));
            spTitle.setText(printerState == 2 ? "프린터 연결됨 · " + printerDisplayName() + (otherPrinterWithoutLabs() ? " (실험실 필요)" : "") : title);
            spAction.setVisibility(printerState == 2 && !otherPrinterWithoutLabs() ? View.GONE : View.VISIBLE);
            spAction.setText(printerState == 1 ? "권한 허용" : printerState == 2 ? "🧪 실험실" : "연결 방법");
        }
        if (cDot != null) {
            cDot.setBackground(dot(color));
            cTitle.setText(title);
            cSub.setText(sub);
            cPerm.setVisibility(printerState == 1 ? View.VISIBLE : View.GONE);
        }
        syncColorOption();
    }

    /** 제목 줄 아래: 현재 프린터 이름(모르면 USB 연결 정보)과 상태 */
    private String printerSummary() {
        String name;
        if (printerState != 0) {
            name = printerDisplayName();
            if (name.equals("USB 프린터") && !usbInfo.isEmpty()) name += " " + usbInfo;
        } else {
            name = labsOn() ? "다른 USB 프린터" : "Samsung M4030ND";
        }
        String mode = labsOn() ? " · 🧪 " + profile().langName() : "";
        String st = printerState == 0 ? "연결 안 됨" : printerState == 1 ? "권한 필요" : "연결됨";
        return "🖨 " + name + mode + "  ·  " + st + "  ›";
    }

    private UsbDevice deviceWithPermission() {
        UsbDevice d = UsbPrinter.findPrinter(usbManager);
        if (d == null) {
            say("프린터가 연결되어 있지 않아요.", C_ERR);
            if (connectDlg == null) showConnectSheet();
            return null;
        }
        if (usbManager.hasPermission(d)) return d;
        Intent i = new Intent(ACTION_USB_PERMISSION).setPackage(getPackageName());
        int flags = Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;
        usbManager.requestPermission(d, PendingIntent.getBroadcast(this, 0, i, flags));
        say("USB 사용 권한 창에서 [확인]을 눌러 주세요.", C_WARN);
        return null;
    }

    private void emergencyStop() {
        if (printing) {
            cancelled = true;
            resetAfter = true;
            msg = "긴급 정지: 전송을 멈추고 프린터를 초기화하는 중…";
            msgColor = C_ERR;
            appendLog(msg);
            showProgressWindow();
            applyActions();
            return;
        }
        UsbDevice dev = deviceWithPermission();
        if (dev == null) return;
        new Thread(() -> {
            try {
                PrintRunner.reset(prefs(), usbManager, dev);
                say("프린터 초기화 명령을 보냈어요. 계속 출력되면 프린터의 취소(X) 버튼을 길게 누르세요.", C_OK);
            } catch (Exception e) {
                say("초기화 실패: " + e.getMessage(), C_ERR);
            }
        }).start();
    }

    // ======================================================================
    // 파일
    // ======================================================================

    private void pickFiles() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/pdf", "image/*",
                "application/x-hwp", "application/haansofthwp", "application/vnd.hancom.hwp", "application/vnd.hancom.hwpx",
                "application/msword", "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                "application/vnd.ms-powerpoint", "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                "application/vnd.ms-excel", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                "application/octet-stream"});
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
        if (!uris.isEmpty() && !printing) loadUris(uris);
    }

    private String displayName(Uri u) {
        try (Cursor c = getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) return c.getString(0);
        } catch (Exception ignored) { }
        String s = u.getLastPathSegment();
        return s != null ? s : "파일";
    }

    private static boolean isOffice(String name, String type) {
        String n = name.toLowerCase(Locale.ROOT);
        return n.endsWith(".hwp") || n.endsWith(".hwpx") || n.endsWith(".doc") || n.endsWith(".docx")
                || n.endsWith(".ppt") || n.endsWith(".pptx") || n.endsWith(".xls") || n.endsWith(".xlsx")
                || (type != null && (type.contains("hwp") || type.contains("msword") || type.contains("officedocument")
                || type.contains("powerpoint") || type.contains("excel")));
    }

    private void loadUris(List<Uri> all) {
        ContentResolver cr0 = getContentResolver();
        List<Uri> uris = new ArrayList<>();
        List<String> office = new ArrayList<>();
        for (Uri u : all) {
            String name = displayName(u), type = cr0.getType(u);
            boolean supported = name.toLowerCase(Locale.ROOT).endsWith(".pdf") || (type != null && (type.contains("pdf") || type.startsWith("image/")));
            if (!supported && isOffice(name, type)) office.add(name);
            else if (supported) uris.add(u);
            else office.add(name);
        }
        if (!office.isEmpty()) showOfficeGuide(office);
        if (uris.isEmpty()) return;    // 지원 형식이 없으면 지금 문서를 그대로 둠
        pages.clear();
        aspects.clear();
        ContentResolver cr = getContentResolver();
        boolean failed = false;
        List<String> names = new ArrayList<>();
        try (SheetRenderer sr = new SheetRenderer(cr)) {
            for (Uri u : uris) {
                String type = cr.getType(u);
                String name = displayName(u);
                boolean pdf = (type != null && type.contains("pdf")) || name.toLowerCase(Locale.ROOT).endsWith(".pdf");
                if (pdf) {
                    int n;
                    try (ParcelFileDescriptor fd = cr.openFileDescriptor(u, "r");
                         PdfRenderer r = new PdfRenderer(fd)) {
                        n = r.getPageCount();
                    } catch (Exception e) {
                        failed = true;
                        appendLog("PDF 열기 실패: " + name + " / " + e.getMessage());
                        continue;
                    }
                    for (int p = 0; p < n; p++) {
                        SheetRenderer.PageRef ref = new SheetRenderer.PageRef(u, true, p);
                        pages.add(ref);
                        aspects.add(sr.aspect(ref));
                    }
                } else {
                    SheetRenderer.PageRef ref = new SheetRenderer.PageRef(u, false, 0);
                    pages.add(ref);
                    aspects.add(sr.aspect(ref));
                }
                names.add(name);
            }
        }
        docTitle = names.isEmpty() ? "" : names.size() == 1 ? names.get(0) : names.get(0) + " 외 " + (names.size() - 1) + "개";
        viewerEngine.update(pages, aspects);
        opts.range = "";
        opts.parity = 0;
        opts.copies = 1;
        previewIndex = 0;
        boolean reopen = printDlg != null && printDlg.isShowing();
        if (reopen) printDlg.dismiss();
        buildMain();
        if (reopen) showPrintScreen();
        if (failed) say("일부 파일을 열지 못했어요. 암호가 걸린 PDF는 인쇄할 수 없어요.", C_ERR);
    }

    // ======================================================================
    // 인쇄
    // ======================================================================

    /** 안드로이드 13 이상: 인쇄 진행 알림을 띄우려면 허용이 필요 (한 번만 물어봄) */
    private void askNotificationPermission() {
        if (Build.VERSION.SDK_INT < 33 || prefs().getBoolean("asked_notify", false)) return;
        if (checkSelfPermission("android.permission.POST_NOTIFICATIONS") == android.content.pm.PackageManager.PERMISSION_GRANTED) return;
        prefs().edit().putBoolean("asked_notify", true).apply();
        requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 77);
    }

    private void startPrint() {
        if (printing) { showProgressWindow(); return; }
        if (pages.isEmpty()) { say("먼저 PDF 파일을 열어 주세요.", C_SUB); return; }
        if (sheets.isEmpty()) { say("인쇄할 면이 없어요.", C_ERR); return; }
        final UsbDevice dev = deviceWithPermission();
        if (dev == null) return;

        final PrintOptions o = opts.copy();
        final List<int[]> faces = new ArrayList<>(sheets);
        final List<SheetRenderer.PageRef> ps = new ArrayList<>(pages);
        final boolean wasIpp = profile().isIpp();

        printing = true;
        cancelled = false;
        resetAfter = false;
        progCur = 0;
        progTotal = faces.size() * o.copies;
        lastResult = "";
        previewEngine.setPaused(true);
        previewEngine.trimMemory();
        viewerEngine.setPaused(true);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        // 휴대폰 인쇄 옵션 화면은 닫고 진행 창으로 전환
        if (printDlg != null) printDlg.dismiss();
        msg = "인쇄 준비 중…";
        msgColor = C_PRIMARY;
        appendLog("인쇄 시작: " + progTotal + "면, " + PrintOptions.PAPER_NAMES[o.paper]);
        final PrintNotice notice = new PrintNotice(this, printerDisplayName(), "");
        notice.progress(0, progTotal);
        showProgressWindow();
        applyActions();

        new Thread(() -> {
            String result;
            int color;
            try {
                PrintRunner.Result r = PrintRunner.run(getContentResolver(), prefs(), usbManager, dev, ps, faces, o,
                        new PrintRunner.Callback() {
                            @Override public void progress(int done, int total) {
                                notice.progress(done, total);
                                runOnUiThread(() -> {
                                    progCur = done;
                                    msg = done < total ? "전송 중… " + (done + 1) + " / " + total + "면" : "마무리 중…";
                                    msgColor = C_PRIMARY;
                                    applyActions();
                                });
                            }
                            @Override public boolean cancelled() { return cancelled || PrintNotice.stopRequested; }
                            @Override public boolean resetAfter() { return resetAfter; }
                        });
                if (r == PrintRunner.Result.RESET) {
                    result = "긴급 정지 완료. 남은 장이 나오면 프린터의 취소(X) 버튼을 길게 누르세요.";
                    color = C_ERR;
                } else if (r == PrintRunner.Result.CANCELLED) {
                    result = "인쇄를 중지했어요. 이미 보낸 면은 인쇄돼요.";
                    color = C_WARN;
                } else {
                    result = "전송 완료! 프린터에서 출력물을 확인하세요.";
                    color = C_OK;
                }
            } catch (Exception e) {
                result = "오류: " + e.getMessage() + " — 케이블 연결을 확인하고 다시 시도하세요.";
                color = C_ERR;
                if (wasIpp) {
                    final String err = String.valueOf(e.getMessage());
                    runOnUiThread(() -> ui.postDelayed(() -> offerFallback(err), 400));
                }
            } catch (OutOfMemoryError e) {
                result = "메모리가 부족해요. 다른 앱을 종료하고 다시 시도하세요.";
                color = C_ERR;
            }
            final String r = result;
            final int col = color;
            notice.finish(col == C_OK, r);
            runOnUiThread(() -> {
                printing = false;
                lastResult = r;
                lastResultColor = col;
                previewEngine.setPaused(false);
                viewerEngine.setPaused(false);
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                msg = r;
                msgColor = col;
                appendLog(r);
                applyActions();
                if (pager != null) pager.invalidate();
                if (docView != null) docView.invalidate();
            });
        }).start();
    }

    // ======================================================================
    // 인쇄 진행 창
    // ======================================================================

    private void showProgressWindow() {
        if (progDlg != null && progDlg.isShowing()) return;
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dlg.setCancelable(false);
        progDlg = dlg;

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(24), dp(22), dp(24), dp(20));
        box.setBackground(round(Color.WHITE, dp(24), 0));

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        pdIcon = label("🖨", 26, C_TEXT, false);
        head.addView(pdIcon);
        LinearLayout tx = new LinearLayout(this);
        tx.setOrientation(LinearLayout.VERTICAL);
        tx.setPadding(dp(14), 0, 0, 0);
        pdTitle = label("인쇄 중", 19, C_TEXT, true);
        tx.addView(pdTitle);
        tx.addView(label(docTitle.isEmpty() ? "문서" : docTitle, 13, C_SUB, false));
        head.addView(tx, new LinearLayout.LayoutParams(0, -2, 1));
        box.addView(head);

        pdBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        pdBar.setProgressTintList(ColorStateList.valueOf(C_PRIMARY));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, dp(10));
        blp.setMargins(0, dp(20), 0, dp(8));
        box.addView(pdBar, blp);
        pdText = label("", 15, C_TEXT, false);
        box.addView(pdText);
        TextView warn = label("인쇄가 끝날 때까지 케이블과 젠더를 뽑지 마세요.", 12, C_SUB, false);
        warn.setPadding(0, dp(6), 0, 0);
        box.addView(warn);

        pdRunButtons = new LinearLayout(this);
        pdRunButtons.setPadding(0, dp(18), 0, 0);
        Button stop = baseButton("인쇄 중지");
        stop.setTextColor(C_TEXT);
        stop.setBackground(round(C_SEG, dp(14), 0));
        stop.setOnClickListener(v -> {
            cancelled = true;
            msg = "중지하는 중… 지금 보내는 면까지만 인쇄돼요.";
            msgColor = C_WARN;
            applyActions();
        });
        Button emer = baseButton("■  긴급 정지");
        emer.setTextColor(Color.WHITE);
        emer.setBackground(round(C_ERR, dp(14), 0));
        emer.setOnClickListener(v -> emergencyStop());
        LinearLayout.LayoutParams l1 = new LinearLayout.LayoutParams(0, dp(52), 1);
        l1.rightMargin = dp(10);
        pdRunButtons.addView(stop, l1);
        pdRunButtons.addView(emer, new LinearLayout.LayoutParams(0, dp(52), 1.2f));
        box.addView(pdRunButtons);

        pdClose = filledButton("확인", C_PRIMARY);
        pdClose.setOnClickListener(v -> dlg.dismiss());
        box.addView(pdClose, new LinearLayout.LayoutParams(-1, dp(52)));
        ((LinearLayout.LayoutParams) pdClose.getLayoutParams()).topMargin = dp(18);

        TextView hide = label("백그라운드에서 계속", 13, C_SUB, true);
        hide.setGravity(Gravity.CENTER);
        hide.setMinHeight(dp(44));
        hide.setPadding(0, dp(8), 0, 0);
        hide.setOnClickListener(v -> dlg.dismiss());
        box.addView(hide);
        pdRunButtons.setTag(hide);

        dlg.setContentView(box);
        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            int width = Math.min(dp(440), (int) (getResources().getDisplayMetrics().widthPixels * 0.92f));
            w.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        dlg.setOnDismissListener(d -> { if (progDlg == dlg) progDlg = null; });
        dlg.show();
        applyProgressWindow();
    }

    private void applyProgressWindow() {
        if (progDlg == null) return;
        View hide = (View) pdRunButtons.getTag();
        if (printing) {
            pdIcon.setText("🖨");
            pdTitle.setText(cancelled ? "멈추는 중…" : "인쇄 중");
            pdBar.setVisibility(View.VISIBLE);
            pdBar.setMax(Math.max(1, progTotal));
            pdBar.setProgress(progCur);
            pdText.setText(msg.isEmpty() ? "준비 중…" : msg);
            pdText.setTextColor(msgColor);
            pdRunButtons.setVisibility(View.VISIBLE);
            hide.setVisibility(View.VISIBLE);
            pdClose.setVisibility(View.GONE);
        } else {
            boolean ok = lastResultColor == C_OK;
            pdIcon.setText(ok ? "✅" : lastResultColor == C_ERR ? "⛔" : "⚠️");
            pdTitle.setText(ok ? "인쇄 완료" : lastResultColor == C_ERR ? "인쇄 중단" : "인쇄 중지됨");
            pdBar.setVisibility(ok ? View.VISIBLE : View.GONE);
            pdBar.setProgress(pdBar.getMax());
            pdText.setText(lastResult);
            pdText.setTextColor(lastResultColor);
            pdRunButtons.setVisibility(View.GONE);
            hide.setVisibility(View.GONE);
            pdClose.setVisibility(View.VISIBLE);
        }
    }
}
