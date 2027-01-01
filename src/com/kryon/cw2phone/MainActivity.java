package com.kryon.cw2phone;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.NotificationManager;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.provider.Settings;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.os.Looper;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.method.DigitsKeyListener;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.animation.OvershootInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.example.liquidglass.LiquidGlassButton;
import com.example.liquidglass.LiquidGlassFab;
import com.example.liquidglass.LiquidGlassTabBar;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import kotlin.Unit;
import kotlin.jvm.functions.Function1;

/**
 * CW2 课表 · 手机端主界面。
 * 五个页面：课表 / 换课 / 调休 / 连接 / 关于。底部液态玻璃底栏与玻璃按钮使用开源的 QWEA0/Liquid-Glass-Android（MIT）渲染。
 * 通过同一个 CW2 插件（com.kryon.cw2watch）与电脑通信：手机作为 BLE 外设广播与手表相同的 GATT 服务。
 */
public final class MainActivity extends Activity implements PhoneSession.Listener {
    private static final int PAGE_HOME = 0, PAGE_SWAP = 1, PAGE_RESCHEDULE = 2, PAGE_CONNECT = 3, PAGE_ABOUT = 4, PAGE_NOTIFY = 5;
    /** 翻页笔独立页面：不占底栏标签，从首页入口 / 关于偏好进入。 */
    private static final int PAGE_FLIP = 6;
    private static final int REQ_PERMISSIONS = 1001;
    private static final String UPDATE_REPO = "Kryon2025/Class-Widgets-2-Phone-Swap-Remote";
    private static final String PROJECT_URL = "https://github.com/Kryon2025/Class-Widgets-2-Phone-Swap-Remote";
    private static final String UPDATE_API = "https://api.github.com/repos/Kryon2025/Class-Widgets-2-Phone-Swap-Remote/releases?per_page=30";

    private PhoneSession session;
    private PhonePrefs prefs;
    private FrameLayout root;
    private ScrollView scroll;
    private LinearLayout content;
    private LiquidGlassTabBar tabBar;
    private int page = PAGE_HOME;

    // 界面偏好：液态玻璃（默认开启）/ 关闭后的不透明纯色底栏与圆钮
    private boolean liquidGlass = true;
    private LinearLayout solidNav;
    private final List<LinearLayout> solidNavItems = new ArrayList<>();
    private final List<ImageView> solidNavIcons = new ArrayList<>();
    private final List<TextView> solidNavLabels = new ArrayList<>();
    private LiquidGlassFab glassPhoneFab;
    private View solidPhoneFab;

    // 首次使用引导
    private static final String[] PAGE_LABELS = {"课表", "换课", "调休", "连接", "关于", "通知"};
    private static final String[] PAGE_HINTS = {"今日课程与进度", "临时互换或更换科目", "按另一天的课表上课", "蓝牙配对与同步", "更新、偏好与开源许可", "课程上岛与铃声提醒"};
    private static final int[] PAGE_ICONS = {R.drawable.ic_tab_schedule, R.drawable.ic_tab_swap, R.drawable.ic_tab_adjust, R.drawable.ic_tab_link, R.drawable.ic_tab_about, R.drawable.ic_tab_notify};
    private static final int ONBOARDING_STEPS = 3;
    private View onboardingView;
    private int onboardingStep = 0;
    private boolean onboardingReopen = false;
    private boolean draftLiquidGlass = true;
    private int draftDefaultPage = PAGE_HOME;

    // 课程上岛 / 铃声提醒
    private CourseReminder reminder;
    private View islandView;
    private Runnable islandHideTask;
    private final Handler islandHandler = new Handler(Looper.getMainLooper());
    private String lastIslandKey = "";

    // 换课页
    private int swapMode = 0;
    private final ArrayList<String> swapSel = new ArrayList<>();
    private String repEntry = "";
    private String repSubject = "";
    private String swapMessage = "";

    // 调休页
    private String rDate = "";
    private int rWeekday = 0;
    private String rMessage = "";

    // 首页 / 连接页
    private String homeMessage = "";
    private String connectMessage = "";
    private String pairText = "";
    /** 当前连接页里的配对码输入框（用于状态刷新时保留焦点/光标，避免输入被重建刷掉）。 */
    private EditText pairEdit;
    // 连接页的常驻控件引用：状态变化时原地刷新文字/启用状态，不整页重建（输入框不会被销毁）
    private View connDot;
    private TextView connStatusTv, connDetailTv, connSubDetailTv, connSavedTv, connErrorTv, connPairHintTv, connPairBtn;
    private String appVersion = "0.4.0-beta.1";
    private int versionCode = 4;

    // 关于-更新
    private String updateState = "idle";
    private String updateMessage = "";
    private String latestVersion = "";
    private String latestUrl = "";
    private String updateChannel = "stable";  // stable=正式版 / beta=测试版（onCreate 按安装版本默认）
    private boolean wasNeedingPair = false;

    // 应用内更新下载（镜像优先）
    private UpdateDownloader updateDownloader;
    private String dlState = "idle";   // idle | downloading | done | error
    private String dlVersion = "";
    private String dlPath = "";
    private String dlSource = "";
    private String dlMessage = "";
    private int dlProgress = 0;
    private long dlReceived = 0;
    private long dlTotal = 0;
    private ProgressBar dlProgressBar;
    private TextView dlProgressText;

    // ── 生命周期 ───────────────────────────────────────────────

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        session = PhoneSession.get(this);
        prefs = new PhonePrefs(this);
        liquidGlass = prefs.isLiquidGlassEnabled();
        page = normalizePage(prefs.getDefaultPage());
        try {
            android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            if (pi.versionName != null) appVersion = pi.versionName;
            versionCode = pi.versionCode;
        } catch (Exception ignored) { }
        updateChannel = session.getUpdateChannel(appVersion);
        updateDownloader = new UpdateDownloader(this);
        // 通知页点击系统通知打开时直接进入「通知」页
        try {
            if ("notify".equals(getIntent() == null ? null : getIntent().getStringExtra("open_page"))) {
                page = PAGE_NOTIFY;
                getIntent().removeExtra("open_page");
            }
        } catch (Exception ignored) { }
        reminder = CourseReminder.get(this);
        reminder.setListener((r, island) -> {
            if (island) showCourseIsland(r);
            if (page == PAGE_NOTIFY) render(false);
        });
        reminder.start();
        buildRoot();
        session.register(this);
        ensurePermissionsAndService();
        render(true);
        if (page == PAGE_ABOUT && "idle".equals(updateState)) checkForUpdates();
        // 第一次启动（尚未完成引导）时显示新手引导；完成后写入 onboarding_done。
        if (!prefs.isOnboardingDone()) showOnboarding(false);
    }

    @Override
    protected void onResume() {
        super.onResume();
        session.register(this);
        if (session.isReady()) session.requestState(null);
        render(false);
        if (reminder != null) reminder.checkNow();
        maybeShowCourseIslandOnChange();
    }

    @Override
    protected void onPause() {
        super.onPause();
        session.unregister(this);
    }

    @Override
    protected void onDestroy() {
        if (updateDownloader != null) updateDownloader.cancel();
        if (reminder != null) reminder.setListener(null);
        islandHandler.removeCallbacksAndMessages(null);
        if (islandView != null && root != null) root.removeView(islandView);
        islandView = null;
        super.onDestroy();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent != null && "notify".equals(intent.getStringExtra("open_page"))) {
            intent.removeExtra("open_page");
            openPage(PAGE_NOTIFY, true);
        }
    }

    @Override
    public void onBackPressed() {
        if (onboardingView != null) {
            if (onboardingStep > 0) {
                onboardingStep--;
                renderOnboarding();
            } else if (onboardingReopen) {
                closeOnboarding();
            } else {
                super.onBackPressed();
            }
            return;
        }
        if (page == PAGE_FLIP || page != PAGE_HOME) {
            openPage(PAGE_HOME, true);
        } else {
            super.onBackPressed();
        }
    }

    // ── 权限与前台服务 ─────────────────────────────────────────

    private void ensurePermissionsAndService() {
        if (Build.VERSION.SDK_INT >= 31) {
            List<String> missing = new ArrayList<>();
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                missing.add(Manifest.permission.BLUETOOTH_CONNECT);
            }
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE) != PackageManager.PERMISSION_GRANTED) {
                missing.add(Manifest.permission.BLUETOOTH_ADVERTISE);
            }
            if (Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
                missing.add("android.permission.POST_NOTIFICATIONS");
            }
            if (!missing.isEmpty()) {
                requestPermissions(missing.toArray(new String[0]), REQ_PERMISSIONS);
                return;
            }
        }
        ensureService();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_PERMISSIONS) return;
        boolean ok = checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
                && checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE) == PackageManager.PERMISSION_GRANTED;
        if (ok) {
            connectMessage = "";
            ensureService();
            if (!session.isStarted()) session.startBridge();
        } else {
            connectMessage = "需要「附近的设备」蓝牙权限才能与电脑通信，请到系统设置里允许。";
        }
        render(false);
    }

    private void ensureService() {
        try {
            startForegroundService(new Intent(this, PhoneService.class));
        } catch (Exception e) {
            if (!session.isStarted()) session.startBridge();
        }
    }

    // ── PhoneSession.Listener ──────────────────────────────────

    @Override
    public void onLinkChanged() {
        // 电脑一连上手机、还没配对时，自动切到「连接」页并提示输入配对码；
        // 不再要求等电脑先订阅通知（之前只有 SUBSCRIBED 才显示输入框，会让人以为没有配对入口）。
        boolean needsPair = session.isConnected() && !session.authed;
        if (needsPair && !wasNeedingPair) {
            wasNeedingPair = true;
            toast("电脑已连上，请输入 6 位配对码");
            if (page != PAGE_CONNECT) {
                openPage(PAGE_CONNECT, true);
                return;
            }
        } else if (!needsPair) {
            wasNeedingPair = false;
        }
        // 连接页未配对时原地刷新状态卡片与配对按钮；输入框、键盘与已输入内容完全不重建。
        if (page == PAGE_CONNECT && !session.authed && connStatusTv != null) {
            refreshConnectLive();
            return;
        }
        render(false);
    }

    @Override
    public void onStateChanged() {
        pruneSelections();
        if (page == PAGE_CONNECT && !session.authed && connStatusTv != null) {
            refreshConnectLive();
            maybeShowCourseIslandOnChange();
            return;
        }
        render(false);
        maybeShowCourseIslandOnChange();
    }

    @Override
    public void onPairFinished(boolean ok, String message) {
        if (ok) {
            pairText = "";
            connectMessage = "";
            toast("配对成功");
            homeMessage = "";
            openPage(PAGE_HOME, true);
        } else {
            connectMessage = message == null ? "配对失败" : message;
            if (page == PAGE_CONNECT && !session.authed && connStatusTv != null) refreshConnectLive();
            else render(false);
        }
    }

    @Override
    public void onNotice(String message) {
        toast(message);
    }

    // ── 页面切换与渲染 ─────────────────────────────────────────

    private void openPage(int target, boolean reset) {
        page = target;
        homeMessage = (target == PAGE_HOME) ? homeMessage : "";
        if (target == PAGE_SWAP) {
            swapMode = 0;
            swapSel.clear();
            repEntry = "";
            repSubject = "";
            swapMessage = "";
        } else if (target == PAGE_RESCHEDULE) {
            rMessage = "";
            initResched();
        } else if (target == PAGE_CONNECT) {
            connectMessage = "";
        }
        // 翻页笔是二级页面：底栏保持原来的标签高亮，不传入越界索引。
        if (target >= 0 && target < PAGE_LABELS.length) {
            if (tabBar != null) tabBar.setSelectedIndex(target);
            updateSolidNavSelection();
        }
        render(true);
        if (target == PAGE_ABOUT && "idle".equals(updateState)) checkForUpdates();
    }

    private static int normalizePage(int p) {
        return (p < 0 || p >= PAGE_LABELS.length) ? PAGE_HOME : p;
    }

    private void pruneSelections() {
        ScheduleState st = session.state;
        if (!swapSel.isEmpty()) {
            List<String> keep = new ArrayList<>();
            for (String id : swapSel) if (st.findEntry(id) != null) keep.add(id);
            swapSel.clear();
            swapSel.addAll(keep);
        }
        if (!repEntry.isEmpty() && st.findEntry(repEntry) == null) { repEntry = ""; repSubject = ""; }
        if (!repSubject.isEmpty() && st.findSubject(repSubject) == null) { repEntry = ""; repSubject = ""; }
        if (page == PAGE_RESCHEDULE && (rDate.isEmpty() || findDay(st, rDate) == null)) initResched();
    }

    private void initResched() {
        ScheduleState st = session.state;
        rDate = "";
        rWeekday = 0;
        if (st != null && !st.days.isEmpty()) {
            ScheduleState.DayInfo d = st.days.get(0);
            rDate = d.date;
            int natural = d.effectiveWeekday > 0 ? d.effectiveWeekday : d.weekday;
            rWeekday = d.rescheduledTo > 0 ? d.rescheduledTo : natural;
        }
    }

    private void render(boolean resetScroll) {
        if (content == null) return;
        int keep = resetScroll ? 0 : scroll.getScrollY();
        boolean pairWasFocused = pairEdit != null && pairEdit.isAttachedToWindow() && pairEdit.hasFocus();
        int pairSelStart = pairEdit != null ? pairEdit.getSelectionStart() : -1;
        int pairSelEnd = pairEdit != null ? pairEdit.getSelectionEnd() : -1;
        content.removeAllViews();
        try {
            switch (page) {
                case PAGE_SWAP: buildSwap(); break;
                case PAGE_RESCHEDULE: buildReschedule(); break;
                case PAGE_CONNECT: buildConnect(); break;
                case PAGE_ABOUT: buildAbout(); break;
                case PAGE_NOTIFY: buildNotify(); break;
                case PAGE_FLIP: buildFlipPen(); break;
                default: buildHome(); break;
            }
        } catch (Exception e) {
            content.removeAllViews();
            addText("界面渲染出错：" + e, 13f, Ui.DANGER, false, 30);
        }
        if (pairWasFocused && page == PAGE_CONNECT && pairEdit != null) {
            final EditText target = pairEdit;
            target.requestFocus();
            int len = target.getText().length();
            if (pairSelStart >= 0) {
                int a = Math.max(0, Math.min(pairSelStart, len));
                int b = Math.max(0, Math.min(pairSelEnd >= 0 ? pairSelEnd : pairSelStart, len));
                target.setSelection(a, b);
            }
            target.postDelayed(() -> {
                if (pairEdit == target && target.isAttachedToWindow() && target.hasFocus()) {
                    try {
                        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                        if (imm != null) imm.showSoftInput(target, InputMethodManager.SHOW_IMPLICIT);
                    } catch (Exception ignored) { }
                }
            }, 120);
        }
        scroll.post(() -> scroll.scrollTo(0, resetScroll ? 0 : keep));
    }

    private void buildRoot() {
        root = new FrameLayout(this);
        // 纯色背景（#070B12），不再绘制极光/点阵/光环
        root.setBackgroundColor(Ui.BG_TOP);
        // 液态玻璃底栏拖动/回弹时玻璃滴会临时放大并越出子视图边界：父容器和底栏自身都不能裁剪子视图。

        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(Ui.dp(this, 20), Ui.dp(this, 24), Ui.dp(this, 20), Ui.dp(this, 132));
        scroll.addView(content, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        // 开源液态玻璃标签栏（QWEA0/Liquid-Glass-Android）：真 SDF 折射 + 色散；
        // 选中指示是一颗真实玻璃滴，按住可拖动、带液态拉伸并吸附到最近的标签。
        tabBar = new LiquidGlassTabBar(this);
        tabBar.setEnableDynamicBackground(true);
        tabBar.setGlassTint(0x26081220);
        tabBar.setSelectedTintColor(0xFF3DD9C8);
        // 玻璃滴拖拽由 LiquidGlassTabBar 自己钳制在标签行内并吸附；不要关闭祖先裁剪或抬高弹性系数，
        // 否则玻璃滴会溢出底栏、采样到透明背景或拉扯变形。
        List<LiquidGlassTabBar.TabItem> items = new ArrayList<>();
        items.add(new LiquidGlassTabBar.TabItem("课表", getDrawable(R.drawable.ic_tab_schedule)));
        items.add(new LiquidGlassTabBar.TabItem("换课", getDrawable(R.drawable.ic_tab_swap)));
        items.add(new LiquidGlassTabBar.TabItem("调休", getDrawable(R.drawable.ic_tab_adjust)));
        items.add(new LiquidGlassTabBar.TabItem("连接", getDrawable(R.drawable.ic_tab_link)));
        items.add(new LiquidGlassTabBar.TabItem("关于", getDrawable(R.drawable.ic_tab_about)));
        items.add(new LiquidGlassTabBar.TabItem("通知", getDrawable(R.drawable.ic_tab_notify)));
        tabBar.setTabs(items);
        Function1<Integer, Unit> onTab = index -> {
            if (index != null && index != page) openPage(index, true);
            return Unit.INSTANCE;
        };
        tabBar.setOnTabSelected(onTab);
        FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        tlp.leftMargin = Ui.dp(this, 12);
        tlp.rightMargin = Ui.dp(this, 12);
        tlp.bottomMargin = Ui.dp(this, 12);
        root.addView(tabBar, tlp);

        // 关闭液态玻璃时使用的不透明纯色底栏（与玻璃底栏同位置，二选一显示）
        solidNav = buildSolidNav();
        FrameLayout.LayoutParams nlp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        nlp.leftMargin = Ui.dp(this, 12);
        nlp.rightMargin = Ui.dp(this, 12);
        nlp.bottomMargin = Ui.dp(this, 12);
        root.addView(solidNav, nlp);

        // 右下角手机图案：开启液态玻璃时是玻璃圆钮，关闭时是不透明纯色圆钮，点一下进入「连接」页
        glassPhoneFab = new LiquidGlassFab(this);
        glassPhoneFab.setIconResource(R.drawable.ic_phone);
        glassPhoneFab.setIconTint(Ui.ACCENT);
        glassPhoneFab.setEnableDynamicBackground(true);
        glassPhoneFab.setPressScale(0.90f);
        glassPhoneFab.setContentDescription("连接电脑");
        glassPhoneFab.setOnClickListener(v -> openPage(PAGE_CONNECT, true));
        ElasticTouch.attach(glassPhoneFab, 0.90f, 24f, 24f);
        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(Ui.dp(this, 56), Ui.dp(this, 56), Gravity.BOTTOM | Gravity.END);
        plp.rightMargin = Ui.dp(this, 20);
        plp.bottomMargin = Ui.dp(this, 100);
        root.addView(glassPhoneFab, plp);

        solidPhoneFab = solidRoundButton(R.drawable.ic_phone, 56, 15, "连接电脑");
        solidPhoneFab.setOnClickListener(v -> openPage(PAGE_CONNECT, true));
        ElasticTouch.attach(solidPhoneFab, 0.90f, 24f, 24f);
        FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(Ui.dp(this, 56), Ui.dp(this, 56), Gravity.BOTTOM | Gravity.END);
        sp.rightMargin = Ui.dp(this, 20);
        sp.bottomMargin = Ui.dp(this, 100);
        root.addView(solidPhoneFab, sp);

        setContentView(root);
        applyAppearance();
        updateSolidNavSelection();
    }

    /** 关闭液态玻璃后的底栏：完全不透明的纯色圆角条，5 项，选中项用高亮底色 + 青色图标文字。 */
    private LinearLayout buildSolidNav() {
        solidNavItems.clear();
        solidNavIcons.clear();
        solidNavLabels.clear();
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(6), dp(6), dp(6), dp(6));
        bar.setBackground(Ui.shapeStroke(this, 0xFF0F1926, 30f, 0xFF223247, 1.1f));
        bar.setElevation(dp(3));
        for (int i = 0; i < PAGE_LABELS.length; i++) {
            final int index = i;
            LinearLayout item = Ui.vertical(this);
            item.setGravity(Gravity.CENTER);
            item.setPadding(dp(4), dp(9), dp(4), dp(9));
            item.setClickable(true);
            item.setFocusable(true);
            item.setContentDescription(PAGE_LABELS[i]);
            ImageView icon = new ImageView(this);
            icon.setImageResource(PAGE_ICONS[i]);
            item.addView(icon, new LinearLayout.LayoutParams(dp(24), dp(24)));
            TextView label = Ui.label(this, PAGE_LABELS[i], 11f, Ui.MUTED, true);
            label.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            llp.topMargin = dp(4);
            item.addView(label, llp);
            item.setOnClickListener(v -> { if (index != page) openPage(index, true); });
            bar.addView(item, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            solidNavItems.add(item);
            solidNavIcons.add(icon);
            solidNavLabels.add(label);
        }
        return bar;
    }

    private void updateSolidNavSelection() {
        for (int i = 0; i < solidNavItems.size(); i++) {
            boolean sel = i == page;
            solidNavItems.get(i).setBackground(sel ? Ui.shape(this, Ui.blend(0xFF0F1926, Ui.ACCENT, 0.20f) | 0xFF000000, 22f) : null);
            solidNavIcons.get(i).setImageTintList(ColorStateList.valueOf(sel ? Ui.ACCENT : Ui.MUTED));
            solidNavLabels.get(i).setTextColor(sel ? Ui.ACCENT : Ui.MUTED);
        }
    }

    /** 按偏好切换液态玻璃 / 不透明纯色两套底栏与右下角圆钮；内容里的主按钮在 render() 时按 liquidGlass 选择。 */
    private void applyAppearance() {
        int glassVis = liquidGlass ? View.VISIBLE : View.GONE;
        int solidVis = liquidGlass ? View.GONE : View.VISIBLE;
        if (tabBar != null) tabBar.setVisibility(glassVis);
        if (solidNav != null) solidNav.setVisibility(solidVis);
        if (glassPhoneFab != null) glassPhoneFab.setVisibility(glassVis);
        if (solidPhoneFab != null) solidPhoneFab.setVisibility(solidVis);
    }

    /** 不透明纯色圆钮（关闭液态玻璃时替代 LiquidGlassFab 的刷新 / 手机按钮）。 */
    private ImageView solidRoundButton(int iconRes, int sizeDp, int paddingDp, String description) {
        ImageView b = new ImageView(this);
        b.setImageResource(iconRes);
        b.setImageTintList(ColorStateList.valueOf(Ui.ACCENT));
        b.setBackground(Ui.shapeStroke(this,
                Ui.blend(Ui.CARD_SOLID, Ui.ACCENT, 0.20f) | 0xFF000000,
                sizeDp / 2f,
                Ui.blend(Ui.CARD_SOLID, Ui.ACCENT, 0.55f) | 0xFF000000,
                1.2f));
        b.setPadding(dp(paddingDp), dp(paddingDp), dp(paddingDp), dp(paddingDp));
        b.setContentDescription(description);
        return b;
    }

    // ── 通用小部件 ─────────────────────────────────────────────

    private int dp(int v) { return Ui.dp(this, v); }

    private void toast(String msg) {
        if (msg == null || msg.isEmpty()) return;
        try { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show(); } catch (Exception ignored) { }
    }

    private void add(View v) { content.addView(v, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0)); }
    private void add(View v, int topDp) { content.addView(v, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(topDp))); }

    private TextView addText(String text, float sp, int color, boolean bold, int topDp) {
        TextView t = Ui.label(this, text, sp, color, bold);
        content.addView(t, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(topDp)));
        return t;
    }

    private void addHeader(String overline, String title, String subtitle) {
        TextView over = Ui.label(this, overline, 11f, Ui.ACCENT, true);
        over.setLetterSpacing(0.14f);
        add(over);
        addText(title, 30f, Ui.TEXT, true, 6);
        if (subtitle != null && !subtitle.isEmpty()) addText(subtitle, 13.5f, Ui.MUTED, false, 6);
    }

    private void addSectionTitle(String text) {
        addText(text, 15.5f, Ui.TEXT, true, 22);
    }

    private TextView banner(String text, int accent) {
        TextView t = Ui.label(this, text, 13.5f, accent, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(14), dp(12), dp(14), dp(12));
        int fill = Ui.blend(Ui.CARD_SOLID, accent, 0.14f) | 0xFF000000;
        int stroke = Ui.blend(Ui.CARD_SOLID, accent, 0.6f) | 0xFF000000;
        t.setBackground(Ui.shapeStroke(this, fill, 18f, stroke, 1.1f));
        return t;
    }

    private LinearLayout infoCard(String title, String body) {
        LinearLayout card = Ui.vertical(this);
        card.setPadding(dp(18), dp(17), dp(18), dp(17));
        card.setBackground(Ui.shapeStroke(this, Ui.CARD_SOLID, 22f, Ui.HAIRLINE, 1f));
        card.addView(Ui.label(this, title, 16.5f, Ui.TEXT, true));
        TextView b = Ui.label(this, body, 13.5f, Ui.MUTED, false);
        b.setLineSpacing(0, 1.2f);
        LinearLayout.LayoutParams lp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(8));
        card.addView(b, lp);
        return card;
    }

    private LinearLayout emptyCard() {
        LinearLayout card = Ui.vertical(this);
        card.setGravity(Gravity.CENTER);
        card.setPadding(dp(20), dp(34), dp(20), dp(34));
        card.setBackground(Ui.shapeStroke(this, Ui.CARD_SOLID, 24f, Ui.HAIRLINE, 1f));
        TextView big = Ui.label(this, "今天没有课程", 19f, Ui.TEXT, true);
        big.setGravity(Gravity.CENTER);
        card.addView(big);
        TextView small = Ui.label(this, "好好休息一下", 13.5f, Ui.MUTED, false);
        small.setGravity(Gravity.CENTER);
        card.addView(small, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(8)));
        return card;
    }

    private View buttonPrimary(String text, Runnable action) {
        if (!liquidGlass) {
            // 关闭液态玻璃：不透明纯色实心主按钮
            TextView b = Ui.label(this, text, 16f, Ui.ON_ACCENT, true);
            b.setGravity(Gravity.CENTER);
            b.setPadding(dp(18), dp(16), dp(18), dp(16));
            b.setBackground(Ui.shape(this, Ui.ACCENT, 28f));
            b.setClickable(true);
            b.setFocusable(true);
            b.setOnClickListener(v -> action.run());
            // 按下缩放 / 拖动跟手 / 松手 Overshoot 回弹；未拖动时 performClick 走原操作
            ElasticTouch.attach(b, 0.96f, 18f, 12f);
            return b;
        }
        // 开源液态玻璃胶囊按钮：折射背景，按压缩放、拖动跟手与松手回弹由 ElasticTouch 统一处理
        LiquidGlassButton b = new LiquidGlassButton(this);
        b.setText(text);
        b.setTextSize(16f);
        b.setTextColor(0xFFEFFFFB);
        b.setGlassTint(0x663DD9C8);
        b.setEnableDynamicBackground(true);
        b.setCornerRadius(Ui.px(this, 28f));
        b.setOnClickListener(v -> action.run());
        ElasticTouch.attach(b, 0.96f, 18f, 12f);
        return b;
    }

    private TextView buttonOutline(String text, int color, Runnable action) {
        TextView b = Ui.label(this, text, 15f, color, true);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(18), dp(13), dp(18), dp(13));
        b.setBackground(Ui.shapeStroke(this, 0, 26f, color, 1.3f));
        b.setClickable(true);
        b.setOnClickListener(v -> action.run());
        ElasticTouch.attach(b, 0.96f, 18f, 12f);
        return b;
    }

    private TextView actionButton(String text, boolean enabled, Runnable action) {
        TextView b = Ui.label(this, text, 15.5f, enabled ? Ui.ON_ACCENT : Ui.MUTED, true);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(18), dp(14), dp(18), dp(14));
        b.setBackground(Ui.shape(this, enabled ? Ui.ACCENT : Ui.CARD_SOFT, 28f));
        b.setEnabled(enabled);
        b.setAlpha(enabled ? 1f : 0.75f);
        // 点击时读取当前启用状态（而不是捕获创建时的值），之后 setEnabled(true/false) 才能生效
        b.setOnClickListener(v -> { if (v.isEnabled()) action.run(); });
        ElasticTouch.attach(b, 0.96f, 18f, 12f);
        return b;
    }

    private AlertDialog.Builder dialog() {
        return new AlertDialog.Builder(this);
    }

    // ── 界面偏好（液态玻璃 / 默认进入界面） ───────────────────────

    /** 立即切换液态玻璃与纯色两套界面，并持久化；不改变当前页面（偏好设置位于「关于」页）。 */
    private void setLiquidGlass(boolean enabled) {
        if (liquidGlass == enabled) return;
        liquidGlass = enabled;
        prefs.setLiquidGlassEnabled(enabled);
        applyAppearance();
        render(false);
        toast(enabled ? "已开启液态玻璃效果" : "已切换为不透明纯色界面");
    }

    /** 保存默认进入界面（下次启动生效）。 */
    private void selectDefaultPage(int p) {
        p = normalizePage(p);
        if (prefs.getDefaultPage() == p) return;
        prefs.setDefaultPage(p);
        if (page == PAGE_ABOUT) render(false);
    }

    // ── 首页：今日课表 ─────────────────────────────────────────

    private void buildHome() {
        ScheduleState st = session.state;
        boolean hasState = st != null && !st.date.isEmpty();
        boolean ready = session.isReady();

        LinearLayout head = Ui.horizontal(this);
        LinearLayout col = Ui.vertical(this);
        TextView over = Ui.label(this, "CLASS WIDGETS · 课表", 11f, Ui.ACCENT, true);
        over.setLetterSpacing(0.12f);
        col.addView(over);
        col.addView(Ui.label(this, "今日课表", 30f, Ui.TEXT, true), Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(5)));
        String dateLine = hasState ? Ui.prettyDate(st.date) + " " + st.weekdayName + " · 第 " + st.absoluteWeek + " 周" : "尚未同步课表";
        col.addView(Ui.label(this, dateLine, 13.5f, Ui.MUTED, false), Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(6)));
        head.addView(col, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT, 0));

        // 刷新按钮：液态玻璃 / 不透明纯色圆钮按偏好切换，都带按压、拖动与回弹
        head.addView(buildRefreshButton(), new LinearLayout.LayoutParams(dp(50), dp(50)));
        add(head);

        LinearLayout chip = Ui.horizontal(this);
        View dot = new View(this);
        dot.setBackground(Ui.shape(this, ready ? Ui.ACCENT : Ui.WARN, 10));
        chip.addView(dot, new LinearLayout.LayoutParams(dp(9), dp(9)));
        TextView statusTxt = Ui.label(this, ready ? "已连接电脑 · 点击同步" : (session.isConnected() ? "已连接 · 点此输入配对码 →" : "未连接电脑 · 去连接"), 13f, ready ? Ui.ACCENT : Ui.WARN, true);
        LinearLayout.LayoutParams slp = Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0);
        slp.leftMargin = dp(8);
        chip.addView(statusTxt, slp);
        chip.setPadding(dp(14), dp(9), dp(16), dp(9));
        chip.setBackground(ready ? Ui.shapeStroke(this, 0x1A3DD9C8, 22f, 0x553DD9C8, 1f) : Ui.shapeStroke(this, 0x1AF5B24F, 22f, 0x55F5B24F, 1f));
        chip.setClickable(true);
        chip.setOnClickListener(v -> { if (session.isReady()) doSync(); else openPage(PAGE_CONNECT, true); });
        add(chip, 16);
        if (prefs.isFlipPenEnabled()) add(buildFlipEntry(), 12);

        String flag = null;
        if (hasState) {
            if ("reschedule".equals(st.source)) {
                flag = "今日调休 · 按「" + st.effectiveWeekdayName + "」课表上课";
            } else if ("temporary".equals(st.source)) {
                if (st.hasSwaps && st.rescheduledTo > 0) flag = "今日调休按「" + ScheduleState.weekdayName(st.rescheduledTo) + "」 · 已临时换课";
                else if (st.hasSwaps) flag = "今日临时换课 · 当前按「" + st.effectiveWeekdayName + "」课表";
                else flag = "今日临时调整 · 按「" + st.effectiveWeekdayName + "」课表";
            }
        }
        if (flag != null) add(banner(flag, Ui.ACCENT), 12);
        if (!homeMessage.isEmpty()) add(banner(homeMessage, Ui.ACCENT), 12);

        if (hasState) add(buildHeroCard(st), 16);

        if (!hasState) {
            add(infoCard("还没有课表数据", "1. 在电脑上打开 Class Widgets 2，启用「手表课表 · CW2 Watch」插件并保持运行。\n2. 打开手机蓝牙与 CW2 课表，应用会自动发现并连接电脑。\n3. 首次连接后在「连接」页输入配对码：在电脑端插件点击「添加设备」→ 选择「手机」，输入独立窗口中显示的 6 位配对码。"), 16);
            add(buttonPrimary("去连接电脑", () -> openPage(PAGE_CONNECT, true)), 16);
        } else if (st.entries.isEmpty()) {
            add(emptyCard(), 16);
            if (st.temporary) {
                add(buttonOutline("撤销今天的临时调整", Ui.WARN, this::confirmDiscard), 14);
            }
        } else {
            LinearLayout sec = Ui.horizontal(this);
            sec.addView(Ui.label(this, "今日课程", 18f, Ui.TEXT, true), Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT, 0));
            sec.addView(Ui.label(this, "共 " + st.entries.size() + " 节", 12.5f, Ui.MUTED, false));
            add(sec, 24);
            for (ScheduleState.Entry e : st.entries) add(entryRow(e, -1, false), 10);
            if (st.temporary) add(buttonOutline("撤销今天的临时调整", Ui.WARN, this::confirmDiscard), 16);
        }
    }

    /** 首页刷新按钮：液态玻璃开启时是 LiquidGlassFab，关闭时是不透明纯色圆钮；两者都带弹性触摸反馈。 */
    private View buildRefreshButton() {
        if (!liquidGlass) {
            ImageView solid = solidRoundButton(R.drawable.ic_refresh, 50, 13, "同步课表");
            solid.setOnClickListener(v -> doSync());
            ElasticTouch.attach(solid, 0.90f, 22f, 22f);
            return solid;
        }
        // 开源液态玻璃圆形按钮：按压缩放 / 拖动跟手 / 松手弹性回弹
        LiquidGlassFab refresh = new LiquidGlassFab(this);
        refresh.setIconResource(R.drawable.ic_refresh);
        refresh.setIconTint(Ui.ACCENT);
        refresh.setEnableDynamicBackground(true);
        refresh.setPressScale(0.90f);
        refresh.setContentDescription("同步课表");
        refresh.setOnClickListener(v -> doSync());
        ElasticTouch.attach(refresh, 0.90f, 22f, 22f);
        return refresh;
    }

    private void doSync() {
        if (!session.isReady()) { openPage(PAGE_CONNECT, true); return; }
        toast("正在同步…");
        session.requestState((ok, msg, st) -> { if (!ok) toast("同步失败：" + msg); });
    }

    private View buildHeroCard(ScheduleState st) {
        ScheduleState.Entry cur = st.findEntry(st.currentId);
        if (cur == null) for (ScheduleState.Entry e : st.entries) if (e.isCurrent()) { cur = e; break; }
        ScheduleState.Entry nxt = st.findEntry(st.nextId);
        if (nxt == null) for (ScheduleState.Entry e : st.entries) if (e.isNext()) { nxt = e; break; }
        ScheduleState.Entry focus = cur != null ? cur : nxt;

        LinearLayout card = Ui.vertical(this);
        int accent = focus != null ? Ui.safeColor(focus.color, Ui.ACCENT) : Ui.ACCENT;
        int fill1 = Ui.blend(0xFF142033, accent, 0.26f) | 0xFF000000;
        int fill2 = Ui.blend(Ui.CARD_SOLID, accent, 0.06f) | 0xFF000000;
        GradientDrawable bg = Ui.gradient(this, new int[]{fill1, fill2}, GradientDrawable.Orientation.TL_BR, 28f);
        bg.setStroke(dp(1), Ui.blend(0xFF1E2C3D, accent, 0.50f) | 0xFF000000);
        card.setBackground(bg);
        card.setPadding(dp(20), dp(18), dp(20), dp(18));

        String overline;
        String name;
        String meta;
        String countdown = "";
        float progress = 0f;
        if (cur != null) {
            overline = "正在上课";
            name = cur.name;
            meta = cur.start + " – " + cur.end + (cur.location.isEmpty() ? "" : " · " + cur.location);
            progress = (float) st.currentProgress;
            if (st.minuteOfDay >= 0) {
                int remain = Math.round(cur.endMin - (float) st.minuteOfDay);
                if (remain > 0) countdown = "距下课约 " + remain + " 分钟";
            }
        } else if (nxt != null) {
            overline = "下一节课";
            name = nxt.name;
            meta = nxt.start + " – " + nxt.end + (nxt.location.isEmpty() ? "" : " · " + nxt.location);
            if (st.minuteOfDay >= 0) {
                int to = Math.round(nxt.startMin - (float) st.minuteOfDay);
                if (to > 0) countdown = "还有约 " + to + " 分钟";
            }
        } else {
            overline = "今日课程已结束";
            name = "辛苦了，明天见";
            meta = "今天的课程都上完了";
        }

        LinearLayout topRow = Ui.horizontal(this);
        topRow.addView(Ui.label(this, overline, 12.5f, Ui.blend(0xFFF4F7FB, accent, 0.55f) | 0xFF000000, true), Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT, 0));
        if (!countdown.isEmpty()) {
            TextView cd = Ui.label(this, countdown, 12f, Ui.ON_ACCENT, true);
            cd.setPadding(dp(10), dp(5), dp(10), dp(5));
            cd.setBackground(Ui.shape(this, accent, 14f));
            topRow.addView(cd);
        }
        card.addView(topRow);
        card.addView(Ui.label(this, name, 27f, Ui.TEXT, true), Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(10)));
        card.addView(Ui.label(this, meta, 13.5f, 0xFFC7D3E3, false), Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(8)));

        if (cur != null && progress > 0f) {
            ProgressBar pb = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            pb.setMax(100);
            pb.setProgress(Math.round(progress * 100));
            if (Build.VERSION.SDK_INT >= 21) {
                pb.setProgressTintList(android.content.res.ColorStateList.valueOf(accent));
                pb.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0x33FFFFFF));
            }
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(6));
            plp.topMargin = dp(16);
            card.addView(pb, plp);
        }
        return card;
    }

    private void confirmDiscard() {
        ScheduleState st = session.state;
        String msg = st.rescheduledTo > 0
                ? "将撤销今天的临时换课/换日，恢复为调休后的课表。"
                : "将撤销今天的临时换课/换日，恢复为今天的自然课表。";
        dialog().setTitle("撤销今天的临时调整？").setMessage(msg)
                .setNegativeButton("取消", null)
                .setPositiveButton("确认撤销", (d, w) -> session.requestDiscardSwaps((ok, message, state) -> {
                    homeMessage = message;
                    toast(message);
                    render(false);
                })).show();
    }

    /** badge: -1 展示模式（彩色竖条）；0 未选中圆圈；1/2 已选序号 */
    private LinearLayout entryRow(ScheduleState.Entry e, int badge, boolean selectable) {
        int accent = Ui.safeColor(e.color, e.isActivity() ? 0xFF7E8DA0 : Ui.ACCENT);
        boolean current = e.isCurrent();
        boolean selected = badge > 0;
        LinearLayout row = Ui.horizontal(this);
        row.setPadding(dp(12), dp(13), dp(14), dp(13));
        row.setMinimumHeight(dp(62));
        if (selected) {
            row.setBackground(Ui.shapeStroke(this, Ui.blend(Ui.CARD_SOLID, accent, 0.20f) | 0xFF000000, 22f, Ui.ACCENT, 1.5f));
        } else if (current && !selectable) {
            row.setBackground(Ui.shapeStroke(this, Ui.blend(Ui.CARD_SOLID, accent, 0.16f) | 0xFF000000, 22f, accent, 1.3f));
        } else {
            row.setBackground(Ui.shape(this, Ui.CARD_SOLID, 22f));
        }

        if (badge >= 0) {
            TextView b = Ui.label(this, badge > 0 ? String.valueOf(badge) : "", 15f, badge > 0 ? Ui.ON_ACCENT : Ui.MUTED, true);
            b.setGravity(Gravity.CENTER);
            b.setBackground(badge > 0 ? Ui.shape(this, Ui.ACCENT, 15f) : Ui.shapeStroke(this, 0, 15f, 0x88FFFFFF, 1.2f));
            LinearLayout.LayoutParams blp = Ui.lp(dp(30), dp(30), 0);
            blp.rightMargin = dp(12);
            row.addView(b, blp);
        } else {
            View bar = new View(this);
            bar.setBackground(Ui.shape(this, accent, 4f));
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(5), ViewGroup.LayoutParams.MATCH_PARENT);
            blp.rightMargin = dp(12);
            row.addView(bar, blp);
        }

        LinearLayout col = Ui.vertical(this);
        col.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout nameRow = Ui.horizontal(this);
        TextView name = Ui.label(this, e.name, 18f, e.isDone() ? Ui.MUTED : Ui.TEXT, true);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        nameRow.addView(name, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT, 0));
        if (current && !selectable) {
            TextView tag = Ui.label(this, "上课中", 11f, Ui.ON_ACCENT, true);
            tag.setPadding(dp(8), dp(3), dp(8), dp(3));
            tag.setBackground(Ui.shape(this, accent, 10f));
            nameRow.addView(tag);
        } else if (e.isNext() && !selectable) {
            TextView tag = Ui.label(this, "下一节", 11f, accent, true);
            tag.setPadding(dp(8), dp(3), dp(8), dp(3));
            tag.setBackground(Ui.shapeStroke(this, 0, 10f, accent, 1.1f));
            nameRow.addView(tag);
        }
        col.addView(nameRow);
        String sub = e.start + " – " + e.end;
        if (!e.location.isEmpty()) sub += " · " + e.location;
        if (!e.teacher.isEmpty()) sub += " · " + e.teacher;
        TextView meta = Ui.label(this, sub, 12.5f, e.isDone() ? Ui.DIM : Ui.MUTED, false);
        meta.setSingleLine(true);
        meta.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(meta, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(5)));
        row.addView(col);
        return row;
    }

    // ── 换课页 ─────────────────────────────────────────────────

    private void buildSwap() {
        addHeader("ADJUST", "换课", "只影响今天，可随时在首页撤销");
        ScheduleState st = session.state;
        boolean hasState = st != null && !st.date.isEmpty();
        if (!session.isReady()) {
            add(infoCard("尚未连接电脑", "请先到「连接」页连上电脑上的 Class Widgets 2，再回来换课。"), 18);
            add(buttonPrimary("去连接电脑", () -> openPage(PAGE_CONNECT, true)), 16);
            return;
        }
        if (!hasState || st.entries.isEmpty()) {
            add(infoCard("今天没有可调整的课程", "今日课表为空，或还没有同步到课表。"), 18);
            return;
        }

        LinearLayout seg = Ui.horizontal(this);
        seg.setPadding(dp(4), dp(4), dp(4), dp(4));
        seg.setBackground(Ui.shape(this, Ui.CARD_SOLID, 27f));
        String[] tabs = {"两节互换", "换成其他科目"};
        for (int i = 0; i < 2; i++) {
            final int mode = i;
            boolean sel = swapMode == mode;
            TextView t = Ui.label(this, tabs[i], 14.5f, sel ? Ui.ON_ACCENT : Ui.TEXT, sel);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, dp(11), 0, dp(11));
            t.setBackground(sel ? Ui.shape(this, Ui.ACCENT, 23f) : Ui.shape(this, 0, 23f));
            t.setOnClickListener(v -> {
                if (swapMode == mode) return;
                swapMode = mode;
                swapSel.clear();
                repEntry = "";
                repSubject = "";
                swapMessage = "";
                render(false);
            });
            seg.addView(t, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT, 0));
        }
        add(seg, 18);
        if (!swapMessage.isEmpty()) add(banner("! " + swapMessage, Ui.DANGER), 14);

        if (swapMode == 0) {
            String hint = swapSel.isEmpty() ? "点选第 1 节课" : (swapSel.size() == 1 ? "再点选第 2 节课" : "已选 2 节，点下方按钮互换");
            addText(hint, 13.5f, Ui.ACCENT, true, 16);
            boolean can = swapSel.size() == 2;
            add(actionButton(can ? "互换所选两节" : "请选择两节课（" + swapSel.size() + "/2）", can, this::confirmSwap), 12);
            for (ScheduleState.Entry e : st.entries) {
                int badge = swapSel.contains(e.id) ? swapSel.indexOf(e.id) + 1 : 0;
                LinearLayout row = entryRow(e, badge, true);
                row.setOnClickListener(v -> onSwapTap(e.id));
                add(row, 10);
            }
        } else {
            ScheduleState.Entry target = st.findEntry(repEntry);
            ScheduleState.Subject newSub = st.findSubject(repSubject);
            String hint;
            if (target == null) hint = "第 1 步：点选要更换的那节课";
            else if (newSub == null) hint = "第 2 步：从下面选择新的科目（当前是第" + st.entryOrdinal(repEntry) + "节「" + target.name + "」）";
            else hint = "第" + st.entryOrdinal(repEntry) + "节「" + target.name + "」 → 「" + newSub.name + "」";
            addText(hint, 13.5f, Ui.ACCENT, true, 16);
            boolean can = target != null && newSub != null;
            add(actionButton(can ? "更换为「" + newSub.name + "」" : "先选一节课和一个新科目", can, this::confirmReplace), 12);

            for (ScheduleState.Entry e : st.entries) {
                int badge = repEntry.equals(e.id) ? 1 : 0;
                LinearLayout row = entryRow(e, badge, true);
                row.setOnClickListener(v -> onReplaceEntryTap(e.id));
                add(row, 10);
            }
            if (target != null) {
                addSectionTitle("换成哪门课？");
                if (st.subjects.isEmpty()) {
                    add(infoCard("没有可选的科目", "电脑端课表里还没有定义科目。"), 12);
                } else {
                    for (int i = 0; i < st.subjects.size(); i += 3) {
                        LinearLayout row = Ui.horizontal(this);
                        for (int j = 0; j < 3; j++) {
                            int idx = i + j;
                            LinearLayout.LayoutParams clp = Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT, 0);
                            clp.leftMargin = dp(j == 0 ? 0 : 4);
                            clp.rightMargin = dp(j == 2 ? 0 : 4);
                            if (idx >= st.subjects.size()) {
                                View sp = new View(this);
                                row.addView(sp, clp);
                                continue;
                            }
                            final ScheduleState.Subject sub = st.subjects.get(idx);
                            boolean selected = sub.id.equals(repSubject);
                            int tint = Ui.safeColor(sub.color, Ui.ACCENT);
                            TextView chip = Ui.label(this, sub.name, 14f, Ui.TEXT, selected);
                            chip.setGravity(Gravity.CENTER);
                            chip.setSingleLine(true);
                            chip.setEllipsize(TextUtils.TruncateAt.END);
                            chip.setPadding(dp(6), dp(12), dp(6), dp(12));
                            if (selected) chip.setBackground(Ui.shapeStroke(this, Ui.blend(Ui.CARD_SOLID, tint, 0.32f) | 0xFF000000, 16f, Ui.ACCENT, 1.5f));
                            else chip.setBackground(Ui.shape(this, Ui.blend(Ui.CARD_SOLID, tint, 0.14f) | 0xFF000000, 16f));
                            chip.setClickable(true);
                            chip.setOnClickListener(v -> onReplaceSubjectTap(sub.id));
                            row.addView(chip, clp);
                        }
                        add(row, 9);
                    }
                }
            }
        }
    }

    private void onSwapTap(String id) {
        if (swapSel.contains(id)) swapSel.remove(id);
        else if (swapSel.size() < 2) swapSel.add(id);
        else { swapSel.clear(); swapSel.add(id); }
        swapMessage = "";
        render(false);
    }

    private void confirmSwap() {
        if (swapSel.size() != 2) return;
        final String a = swapSel.get(0);
        final String b = swapSel.get(1);
        ScheduleState.Entry ea = session.state.findEntry(a);
        ScheduleState.Entry eb = session.state.findEntry(b);
        String na = ea != null ? ea.name : "?";
        String nb = eb != null ? eb.name : "?";
        dialog().setTitle("确认互换？")
                .setMessage("「" + na + "」 ⇄ 「" + nb + "」\n只影响今天的课表，可在首页撤销。")
                .setNegativeButton("取消", null)
                .setPositiveButton("确认互换", (d, w) -> session.requestSwap(a, b, (ok, msg, st) -> {
                    if (ok) {
                        swapMessage = "";
                        toast(msg);
                        openPage(PAGE_HOME, true);
                        homeMessage = msg;
                        render(false);
                    } else {
                        swapMessage = msg;
                        render(false);
                    }
                })).show();
    }

    private void onReplaceEntryTap(String id) {
        if (repEntry.equals(id)) repEntry = "";
        else repEntry = id;
        repSubject = "";
        swapMessage = "";
        render(false);
    }

    private void onReplaceSubjectTap(String id) {
        if (repEntry.isEmpty()) return;
        if (repSubject.equals(id)) repSubject = "";
        else repSubject = id;
        swapMessage = "";
        render(false);
    }

    private void confirmReplace() {
        ScheduleState.Entry target = session.state.findEntry(repEntry);
        ScheduleState.Subject newSub = session.state.findSubject(repSubject);
        if (target == null || newSub == null) return;
        final String entryId = repEntry;
        final String subjectId = repSubject;
        int ordinal = session.state.entryOrdinal(entryId);
        dialog().setTitle("确认更换课程？")
                .setMessage("第" + ordinal + "节「" + target.name + "」 → 「" + newSub.name + "」\n只影响今天的课表，可在首页撤销。")
                .setNegativeButton("取消", null)
                .setPositiveButton("确认更换", (d, w) -> session.requestReplace(entryId, subjectId, (ok, msg, st) -> {
                    if (ok) {
                        swapMessage = "";
                        toast(msg);
                        openPage(PAGE_HOME, true);
                        homeMessage = msg;
                        render(false);
                    } else {
                        swapMessage = msg;
                        render(false);
                    }
                })).show();
    }

    // ── 调休页 ─────────────────────────────────────────────────

    private ScheduleState.DayInfo findDay(ScheduleState st, String date) {
        if (st == null || date == null) return null;
        for (ScheduleState.DayInfo d : st.days) if (date.equals(d.date)) return d;
        return null;
    }

    private void buildReschedule() {
        addHeader("BREAK", "调休", "让某一天按另一个星期的课表上课");
        ScheduleState st = session.state;
        boolean hasState = st != null && !st.date.isEmpty();
        if (!session.isReady()) {
            add(infoCard("尚未连接电脑", "请先到「连接」页连上电脑上的 Class Widgets 2，再回来设置调休。"), 18);
            add(buttonPrimary("去连接电脑", () -> openPage(PAGE_CONNECT, true)), 16);
            return;
        }
        if (!hasState || st.days.isEmpty()) {
            add(infoCard("还没有课表数据", "连接电脑并同步课表后，这里会出现今天起 14 天的日期。"), 18);
            return;
        }
        if (rDate.isEmpty() || findDay(st, rDate) == null) initResched();
        ScheduleState.DayInfo day = findDay(st, rDate);
        if (day == null) day = st.days.get(0);
        rDate = day.date;
        if (rWeekday < 1 || rWeekday > 7) rWeekday = day.weekday;
        if (!rMessage.isEmpty()) add(banner("! " + rMessage, Ui.DANGER), 14);

        addSectionTitle("选择日期");
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        hsv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout chips = Ui.horizontal(this);
        for (final ScheduleState.DayInfo d : st.days) {
            boolean sel = rDate.equals(d.date);
            String top = d.isToday ? "今天" : Ui.shortDate(d.date);
            String bottom = d.weekdayName + (d.rescheduledTo > 0 ? " · 调" : "");
            TextView chip = Ui.label(this, top + "\n" + bottom, 13f, sel ? Ui.ON_ACCENT : Ui.TEXT, sel);
            chip.setGravity(Gravity.CENTER);
            chip.setLines(2);
            chip.setPadding(dp(14), dp(10), dp(14), dp(10));
            chip.setBackground(sel ? Ui.shape(this, Ui.ACCENT, 20f) : Ui.shape(this, Ui.CARD_SOLID, 20f));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.rightMargin = dp(8);
            chip.setOnClickListener(v -> {
                rDate = d.date;
                int natural = d.effectiveWeekday > 0 ? d.effectiveWeekday : d.weekday;
                rWeekday = d.rescheduledTo > 0 ? d.rescheduledTo : natural;
                rMessage = "";
                render(false);
            });
            chips.addView(chip, clp);
        }
        hsv.addView(chips);
        add(hsv, 10);

        addSectionTitle("按哪一天的课表上课");
        for (int rowStart = 1; rowStart <= 7; rowStart += 4) {
            LinearLayout row = Ui.horizontal(this);
            int count = rowStart == 1 ? 4 : 3;
            for (int i = 0; i < count; i++) {
                final int wd = rowStart + i;
                boolean sel = rWeekday == wd;
                TextView chip = Ui.label(this, ScheduleState.weekdayName(wd), 14f, sel ? Ui.ON_ACCENT : Ui.TEXT, sel);
                chip.setGravity(Gravity.CENTER);
                chip.setPadding(0, dp(12), 0, dp(12));
                chip.setBackground(sel ? Ui.shape(this, Ui.ACCENT, 18f) : Ui.shape(this, Ui.CARD_SOLID, 18f));
                LinearLayout.LayoutParams lp = Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT, 0);
                lp.leftMargin = dp(4);
                lp.rightMargin = dp(4);
                chip.setOnClickListener(v -> { rWeekday = wd; rMessage = ""; render(false); });
                row.addView(chip, lp);
            }
            add(row, 9);
        }

        LinearLayout pv = Ui.vertical(this);
        pv.setPadding(dp(18), dp(16), dp(18), dp(16));
        GradientDrawable pbg = Ui.gradient(this, new int[]{Ui.blend(Ui.CARD_SOLID, Ui.ACCENT, 0.20f) | 0xFF000000, Ui.CARD_SOLID | 0xFF000000}, GradientDrawable.Orientation.TL_BR, 24f);
        pbg.setStroke(dp(1), Ui.blend(Ui.CARD_SOLID, Ui.ACCENT, 0.45f) | 0xFF000000);
        pv.setBackground(pbg);
        pv.addView(Ui.label(this, Ui.prettyDate(rDate) + "（" + day.weekdayName + "）", 13f, 0xFFC7D3E3, false));
        String bigText = rWeekday == day.weekday ? "保持原课表" : "按「" + ScheduleState.weekdayName(rWeekday) + "」的课表上课";
        pv.addView(Ui.label(this, bigText, 21f, Ui.TEXT, true), Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(8)));
        if (rDate.equals(st.date) && st.temporary) {
            pv.addView(Ui.label(this, "应用后会同时撤销今天的临时换课", 12.5f, Ui.WARN, false), Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(8)));
        }
        if (day.rescheduledTo > 0) {
            pv.addView(Ui.label(this, "这天当前已设为按「" + ScheduleState.weekdayName(day.rescheduledTo) + "」课表上课", 12.5f, Ui.ACCENT, true), Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(8)));
        }
        add(pv, 18);
        add(buttonPrimary("应用调休", this::confirmReschedule), 16);
        if (day.rescheduledTo > 0) {
            TextView clear = buttonOutline("取消这天的调休", Ui.DANGER, this::confirmClearReschedule);
            add(clear, 12);
        }
    }

    private void confirmReschedule() {
        ScheduleState.DayInfo day = findDay(session.state, rDate);
        String wd = day != null ? day.weekdayName : "";
        dialog().setTitle("确认设置调休？")
                .setMessage(Ui.prettyDate(rDate) + "（" + wd + "）将按「" + ScheduleState.weekdayName(rWeekday) + "」的课表上课。\n可随时回来取消。")
                .setNegativeButton("取消", null)
                .setPositiveButton("确认应用", (d, w) -> session.requestReschedule(rDate, rWeekday, (ok, msg, st) -> {
                    if (ok) {
                        rMessage = "";
                        toast(msg);
                        if (rDate.equals(st.date)) {
                            openPage(PAGE_HOME, true);
                            homeMessage = msg;
                            render(false);
                        } else {
                            initResched();
                            render(false);
                        }
                    } else {
                        rMessage = msg;
                        render(false);
                    }
                })).show();
    }

    private void confirmClearReschedule() {
        final String date = rDate;
        dialog().setTitle("取消这天的调休？")
                .setMessage(Ui.prettyDate(date) + " 将恢复按自然星期上课。")
                .setNegativeButton("取消", null)
                .setPositiveButton("确认取消", (d, w) -> session.requestClearReschedule(date, (ok, msg, st) -> {
                    if (ok) {
                        rMessage = "";
                        toast(msg);
                        initResched();
                        render(false);
                    } else {
                        rMessage = msg;
                        render(false);
                    }
                })).show();
    }

    // ── 连接页 ─────────────────────────────────────────────────

    private void buildConnect() {
        addHeader("CONNECT", "连接电脑", "蓝牙 BLE · 与 Class Widgets 2 的「蓝牙换课」插件通信");
        boolean authed = session.authed;
        connDot = null;
        connStatusTv = null;
        connDetailTv = null;
        connSubDetailTv = null;
        connSavedTv = null;
        connErrorTv = null;
        connPairHintTv = null;
        connPairBtn = null;
        pairEdit = null;

        LinearLayout card = Ui.vertical(this);
        card.setPadding(dp(18), dp(17), dp(18), dp(17));
        card.setBackground(Ui.shapeStroke(this, Ui.CARD_SOLID, 22f, Ui.HAIRLINE, 1f));
        LinearLayout statusRow = Ui.horizontal(this);
        connDot = new View(this);
        statusRow.addView(connDot, new LinearLayout.LayoutParams(dp(11), dp(11)));
        connStatusTv = Ui.label(this, session.getStatusText(), 18f, Ui.TEXT, true);
        LinearLayout.LayoutParams slp = Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT, 0);
        slp.leftMargin = dp(10);
        statusRow.addView(connStatusTv, slp);
        card.addView(statusRow);
        connDetailTv = Ui.label(this, "", 12.5f, Ui.MUTED, false);
        connDetailTv.setLineSpacing(0, 1.15f);
        card.addView(connDetailTv, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(10)));
        connSubDetailTv = Ui.label(this, "", 12f, Ui.MUTED, false);
        connSubDetailTv.setLineSpacing(0, 1.15f);
        card.addView(connSubDetailTv, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(5)));
        connSavedTv = Ui.label(this, "", 12.5f, Ui.MUTED, false);
        connSavedTv.setLineSpacing(0, 1.15f);
        card.addView(connSavedTv, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(5)));
        add(card, 18);

        connErrorTv = banner("", Ui.DANGER);
        connErrorTv.setVisibility(View.GONE);
        add(connErrorTv, 12);

        LinearLayout btnRow = Ui.horizontal(this);
        TextView syncBtn = actionButton(authed ? "立即同步" : "等待连接…", authed, this::doSync);
        LinearLayout.LayoutParams b1 = Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT, 0);
        btnRow.addView(syncBtn, b1);
        TextView restartBtn = Ui.label(this, "重新启动蓝牙", 15f, Ui.TEXT, true);
        restartBtn.setGravity(Gravity.CENTER);
        restartBtn.setPadding(dp(18), dp(14), dp(18), dp(14));
        restartBtn.setBackground(Ui.shape(this, Ui.CARD_SOFT, 28f));
        restartBtn.setClickable(true);
        restartBtn.setOnClickListener(v -> { connectMessage = ""; session.restartBridge(); toast("正在重新启动蓝牙服务…"); if (page == PAGE_CONNECT && !session.authed && connStatusTv != null) refreshConnectLive(); else render(false); });
        ElasticTouch.attach(restartBtn, 0.96f, 18f, 12f);
        LinearLayout.LayoutParams b2 = Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT, 0);
        b2.leftMargin = dp(10);
        btnRow.addView(restartBtn, b2);
        add(btnRow, 14);

        if (!authed) {
            // 配对码输入区在连接页始终存在：GATT 状态短暂变化/重连/心跳刷新都不会创建或销毁输入框。
            addSectionTitle("输入配对码");
            connPairHintTv = Ui.label(this, "", 13f, Ui.MUTED, false);
            connPairHintTv.setLineSpacing(0, 1.18f);
            add(connPairHintTv, 8);

            EditText edit = new EditText(this);
            pairEdit = edit;
            edit.setInputType(InputType.TYPE_CLASS_NUMBER);
            edit.setKeyListener(DigitsKeyListener.getInstance("0123456789"));
            edit.setFilters(new InputFilter[]{new InputFilter.LengthFilter(6)});
            edit.setSingleLine(true);
            edit.setImeOptions(EditorInfo.IME_ACTION_DONE);
            edit.setGravity(Gravity.CENTER);
            edit.setLetterSpacing(0.28f);
            edit.setTextSize(28);
            edit.setTextColor(Ui.TEXT);
            edit.setHintTextColor(Ui.DIM);
            edit.setHint("······");
            edit.setBackground(Ui.shapeStroke(this, Ui.CARD, 20f, 0x33FFFFFF, 1.2f));
            edit.setPadding(dp(16), dp(14), dp(16), dp(14));
            edit.setText(pairText);
            edit.setSelection(edit.getText().length());
            edit.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int st, int c, int a) { }
                @Override public void onTextChanged(CharSequence s, int st, int b, int c) { }
                @Override public void afterTextChanged(Editable s) { pairText = s == null ? "" : s.toString(); }
            });
            edit.setOnEditorActionListener((v, actionId, event) -> {
                if (actionId == EditorInfo.IME_ACTION_DONE) { submitPair(); return true; }
                return false;
            });
            add(edit, 10);

            // 不使用会捕获初始 enabled 的 actionButton：按钮始终可点，是否处于配对中也由实时状态决定。
            connPairBtn = Ui.label(this, "配对这台电脑", 15.5f, Ui.ON_ACCENT, true);
            connPairBtn.setGravity(Gravity.CENTER);
            connPairBtn.setPadding(dp(18), dp(14), dp(18), dp(14));
            connPairBtn.setBackground(Ui.shape(this, Ui.ACCENT, 28f));
            connPairBtn.setClickable(true);
            connPairBtn.setOnClickListener(v -> { if (v.isEnabled()) submitPair(); });
            ElasticTouch.attach(connPairBtn, 0.96f, 18f, 12f);
            add(connPairBtn, 12);
        } else {
            addText("已连上「" + (session.hostName.isEmpty() ? "电脑" : session.hostName) + "」，课表会自动保持同步。", 13f, Ui.MUTED, false, 14);
            add(buttonOutline("解除与这台电脑的绑定", Ui.DANGER, () -> dialog().setTitle("解除与这台电脑的绑定？")
                    .setMessage("会同时删除手机和这台电脑上的绑定记录；其它电脑的配对不受影响。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("解除绑定", (d, w) -> { pairText = ""; session.unpairCurrent(); toast("已解除这台电脑的绑定"); render(false); }).show()), 14);
            if (session.tokenCount() > 0) {
                add(buttonOutline("清除本机全部配对（" + session.tokenCount() + " 台）", Ui.MUTED, () -> dialog().setTitle("清除本机全部配对？")
                        .setMessage("会清掉手机上保存的所有电脑配对。离线时电脑端记录请在电脑插件设置里解除，或重新配对覆盖。")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("全部清除", (d, w) -> { pairText = ""; session.unpairAll(); toast("已清除本机全部配对"); render(false); }).show()), 12);
            }
        }

        addText("提示：电脑同一时刻只会连接一台设备。手机端「CW2 课表」与手表端 CW2Watch 共用同一个插件和 BLE 协议；电脑端插件设置里的「优先连接手机」开关（默认开启）决定同时发现手机/手表时优先连接哪一类。", 12f, Ui.DIM, false, 22);
        refreshConnectLive();
    }

    /**
     * 连接页的原地刷新：只改文字、颜色、按钮启用状态。
     * 不再对 content 做 removeAllViews()，因此输入框、键盘、光标和已输入的配对码不会被状态检测刷掉。
     */
    private void refreshConnectLive() {
        if (connStatusTv == null || session == null) return;
        boolean authed = session.authed;
        boolean connected = session.isConnected();
        boolean subscribed = session.gattState == GattServerManager.STATE_SUBSCRIBED;

        if (connDot != null) {
            int dotColor = authed ? Ui.ACCENT : (session.gattState == GattServerManager.STATE_ERROR ? Ui.DANGER : Ui.WARN);
            connDot.setBackground(Ui.shape(this, dotColor, 10));
        }
        connStatusTv.setText(session.getStatusText());
        connStatusTv.setTextColor(authed ? Ui.ACCENT : Ui.TEXT);

        String detail = "本机：" + session.deviceName + " · " + session.deviceId;
        String peer = session.getPeerName();
        if (peer != null && !peer.isEmpty()) detail += "\n电脑：" + peer;
        connDetailTv.setText(detail);

        String d2 = "";
        if (subscribed) {
            d2 = "MTU " + session.getMtu() + (session.hostId.isEmpty() ? "" : " · 电脑 ID " + session.hostId);
        }
        if (!session.gattDetail.isEmpty()) d2 = d2.isEmpty() ? session.gattDetail : session.gattDetail + " · " + d2;
        connSubDetailTv.setText(d2);
        connSubDetailTv.setVisibility(d2.isEmpty() ? View.GONE : View.VISIBLE);

        String savedText = "已保存的电脑配对：" + session.tokenCount() + " 台";
        if (session.tokenCount() > 0) {
            StringBuilder names = new StringBuilder();
            for (String n : session.savedHosts().values()) {
                if (names.length() > 0) names.append("、");
                names.append(n == null || n.isEmpty() ? "未命名电脑" : n);
            }
            savedText += "（" + names + "）";
        }
        connSavedTv.setText(savedText);

        String err = "";
        if (!connectMessage.isEmpty()) err = "! " + connectMessage;
        else if (!session.pairError.isEmpty() && connected) err = "! " + session.pairError;
        if (connErrorTv != null) {
            connErrorTv.setText(err);
            connErrorTv.setVisibility(err.isEmpty() ? View.GONE : View.VISIBLE);
        }

        if (connPairHintTv != null) {
            String hint;
            if (!connected) hint = "等待电脑连接中… 可以先输入 6 位配对码，电脑连上后会继续；连接后点击「配对这台电脑」。";
            else if (!subscribed) hint = "电脑已连上，正在等待通知通道就绪… 可以先输入 6 位配对码，就绪后点击「配对这台电脑」。";
            else hint = "在电脑端 Class Widgets 2 → 设置 → 插件 → 蓝牙换课 →「已配对的遥控端」点击「添加设备」→ 选择「手机」，查看独立窗口中显示的 6 位配对码：";
            connPairHintTv.setText(hint);
            connPairHintTv.setTextColor(connected && !subscribed ? Ui.WARN : Ui.MUTED);
        }
        if (connPairBtn != null) {
            boolean busy = session.pairing || session.pairPending;
            connPairBtn.setText(busy ? "正在配对…" : "配对这台电脑");
            connPairBtn.setEnabled(!busy);
            connPairBtn.setAlpha(busy ? 0.6f : 1f);
            connPairBtn.setTextColor(Ui.ON_ACCENT);
            connPairBtn.setBackground(Ui.shape(this, Ui.ACCENT, 28f));
        }
    }

    private void submitPair() {
        String code = pairText == null ? "" : pairText.trim();
        if (code.length() != 6) {
            connectMessage = "请输入 6 位配对码";
            if (page == PAGE_CONNECT && connStatusTv != null) refreshConnectLive(); else render(false);
            return;
        }
        connectMessage = "";
        session.pair(code);
        // 状态回调已原地刷新；不整页重建，输入框与键盘保持不动。
        if (page == PAGE_CONNECT && connStatusTv != null) refreshConnectLive(); else render(false);
    }

    // ── 关于与更新 ─────────────────────────────────────────────

    private void buildAbout() {
        dlProgressBar = null;
        dlProgressText = null;
        addHeader("ABOUT", "关于", "CW2 课表 · 版本 v" + appVersion);

        LinearLayout hero = Ui.horizontal(this);
        hero.setPadding(dp(18), dp(18), dp(18), dp(18));
        GradientDrawable hbg = Ui.gradient(this, new int[]{Ui.blend(Ui.CARD_SOLID, Ui.ACCENT, 0.22f) | 0xFF000000, Ui.CARD_SOLID | 0xFF000000}, GradientDrawable.Orientation.TL_BR, 26f);
        hbg.setStroke(dp(1), Ui.blend(Ui.CARD_SOLID, Ui.ACCENT, 0.45f) | 0xFF000000);
        hero.setBackground(hbg);
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_launcher);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(58), dp(58));
        ilp.rightMargin = dp(14);
        hero.addView(icon, ilp);
        LinearLayout hcol = Ui.vertical(this);
        hcol.addView(Ui.label(this, "CW2 课表", 21f, Ui.TEXT, true));
        hcol.addView(Ui.label(this, "版本 v" + appVersion + "（" + versionCode + "）", 12.5f, Ui.ACCENT, true));
        TextView tagline = Ui.label(this, "Class Widgets 2 手机端 · 蓝牙课表、换课、调休", 12f, Ui.MUTED, false);
        tagline.setLineSpacing(0, 1.15f);
        hcol.addView(tagline, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(6)));
        hero.addView(hcol, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT, 0));
        add(hero, 18);

        // ── 作者 ────────────────────────────────────────────────
        addSectionTitle("作者");
        LinearLayout author = Ui.horizontal(this);
        author.setPadding(dp(18), dp(16), dp(18), dp(16));
        author.setBackground(Ui.shapeStroke(this, Ui.CARD_SOLID, 22f, Ui.HAIRLINE, 1f));
        TextView avatar = Ui.label(this, "K", 24f, Ui.ON_ACCENT, true);
        avatar.setGravity(Gravity.CENTER);
        avatar.setBackground(Ui.gradient(this, new int[]{0xFF6FF2E4, Ui.ACCENT}, GradientDrawable.Orientation.TL_BR, 25f));
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(dp(50), dp(50));
        alp.rightMargin = dp(14);
        author.addView(avatar, alp);
        LinearLayout acol = Ui.vertical(this);
        LinearLayout aname = Ui.horizontal(this);
        aname.addView(Ui.label(this, "Kryon", 19f, Ui.TEXT, true));
        TextView atag = Ui.label(this, "个人开发者", 11f, Ui.ACCENT, true);
        atag.setPadding(dp(8), dp(3), dp(8), dp(3));
        atag.setBackground(Ui.shape(this, 0x263DD9C8, 10f));
        LinearLayout.LayoutParams atlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        atlp.leftMargin = dp(8);
        aname.addView(atag, atlp);
        acol.addView(aname);
        TextView abody = Ui.label(this, "作者：Kryon · 用爱发电的个人开发者\n联系 GitHub：@Kryon2025", 13f, Ui.MUTED, false);
        abody.setLineSpacing(0, 1.22f);
        acol.addView(abody, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(6)));
        author.addView(acol, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT, 0));
        add(author, 10);
        add(buttonOutline("访问 GitHub @Kryon2025", Ui.ACCENT, () -> openExternal("https://github.com/Kryon2025")), 10);

        // ── 偏好设置：液态玻璃 / 默认进入界面 / 重新查看引导 ──
        addSectionTitle("偏好设置");
        add(buildPreferencesCard(), 10);

        // ── 开源许可（本项目代码） ──────────────────────────────
        addSectionTitle("开源许可");
        LinearLayout mit = Ui.vertical(this);
        mit.setPadding(dp(18), dp(16), dp(18), dp(16));
        mit.setBackground(Ui.shapeStroke(this, Ui.CARD_SOLID, 22f, Ui.HAIRLINE, 1f));
        LinearLayout mitHead = Ui.horizontal(this);
        mitHead.addView(Ui.label(this, "MIT License", 15.5f, Ui.TEXT, true), Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT, 0));
        TextView mitTag = Ui.label(this, "项目代码", 11f, Ui.ACCENT, true);
        mitTag.setPadding(dp(8), dp(3), dp(8), dp(3));
        mitTag.setBackground(Ui.shape(this, 0x263DD9C8, 10f));
        mitHead.addView(mitTag);
        mit.addView(mitHead);
        TextView mitBody = Ui.label(this, "CW2 课表（手机端）项目代码以 MIT License 开源发布。\nCopyright (c) 2026 Kryon\n\n可自由使用、修改与分发，只需保留版权声明与许可声明。", 12.5f, Ui.MUTED, false);
        mitBody.setLineSpacing(0, 1.22f);
        mit.addView(mitBody, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(7)));
        add(mit, 10);
        add(buttonOutline("查看 MIT 许可证", Ui.ACCENT, this::showMitLicenseDialog), 10);

        addSectionTitle("更新");
        LinearLayout ucard = Ui.vertical(this);
        ucard.setPadding(dp(18), dp(16), dp(18), dp(16));
        ucard.setBackground(Ui.shapeStroke(this, Ui.CARD_SOLID, 22f, Ui.HAIRLINE, 1f));
        ucard.addView(Ui.label(this, "当前版本 v" + appVersion, 16f, Ui.TEXT, true));

        final boolean betaChannel = "beta".equals(updateChannel);
        LinearLayout seg = Ui.horizontal(this);
        seg.setPadding(dp(4), dp(4), dp(4), dp(4));
        seg.setBackground(Ui.shape(this, Ui.CARD_SOFT, 24f));
        String[] chKeys = {"stable", "beta"};
        String[] chTitles = {"正式版", "测试版"};
        for (int i = 0; i < 2; i++) {
            final String ch = chKeys[i];
            boolean sel = ch.equals(updateChannel);
            TextView t = Ui.label(this, chTitles[i], 13.5f, sel ? Ui.ON_ACCENT : Ui.TEXT, sel);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, dp(9), 0, dp(9));
            t.setBackground(sel ? Ui.shape(this, Ui.ACCENT, 20f) : Ui.shape(this, 0, 20f));
            t.setOnClickListener(v -> selectUpdateChannel(ch));
            seg.addView(t, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT, 0));
        }
        ucard.addView(seg, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(10)));

        String channelName = betaChannel ? "测试版" : "正式版";
        int ucolor = Ui.MUTED;
        String utext = "点击「检查更新」获取最新" + channelName;
        boolean bold = false;
        if ("checking".equals(updateState)) { ucolor = Ui.ACCENT; utext = "正在检查" + channelName + "更新…"; }
        else if ("latest".equals(updateState)) { ucolor = Ui.ACCENT; utext = updateMessage; bold = true; }
        else if ("available".equals(updateState)) { ucolor = Ui.WARN; utext = updateMessage; bold = true; }
        else if ("none".equals(updateState)) { ucolor = Ui.MUTED; utext = updateMessage; }
        else if ("error".equals(updateState)) { ucolor = Ui.DANGER; utext = updateMessage; bold = true; }
        TextView ustatus = Ui.label(this, utext, 13.5f, ucolor, bold);
        ustatus.setLineSpacing(0, 1.2f);
        ucard.addView(ustatus, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(8)));
        ucard.addView(Ui.label(this, "更新源：GitHub Releases · " + UPDATE_REPO + " · 通道：" + channelName + (betaChannel ? "（预发布）" : "（正式）"), 11.5f, Ui.DIM, false), Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(6)));

        // 应用内下载进度（进度回调只更新这两个控件，不整页重建）
        boolean downloading = "downloading".equals(dlState);
        boolean downloaded = "done".equals(dlState) && latestVersion.equals(dlVersion) && !dlPath.isEmpty();
        if (downloading) {
            ProgressBar pb = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            pb.setMax(100);
            pb.setProgress(dlProgress);
            pb.setIndeterminate(dlProgress < 0 || dlTotal <= 0);
            if (Build.VERSION.SDK_INT >= 21) {
                pb.setProgressTintList(android.content.res.ColorStateList.valueOf(Ui.ACCENT));
                pb.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0x33FFFFFF));
            }
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(6));
            plp.topMargin = dp(12);
            ucard.addView(pb, plp);
            dlProgressBar = pb;
            TextView dlt = Ui.label(this, downloadStatusLine(), 12.5f, Ui.ACCENT, false);
            dlt.setLineSpacing(0, 1.2f);
            ucard.addView(dlt, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(8)));
            dlProgressText = dlt;
        } else if (downloaded) {
            TextView okTv = Ui.label(this, "已下载 v" + dlVersion + "（" + formatBytes(new File(dlPath).length()) + "），APK 校验通过，可安装更新", 12.5f, Ui.ACCENT, true);
            okTv.setLineSpacing(0, 1.2f);
            ucard.addView(okTv, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(8)));
        } else if ("error".equals(dlState) && !dlMessage.isEmpty()) {
            TextView errTv = Ui.label(this, dlMessage, 12.5f, Ui.DANGER, true);
            errTv.setLineSpacing(0, 1.2f);
            ucard.addView(errTv, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(8)));
        }
        add(ucard, 10);

        boolean busy = "checking".equals(updateState) || downloading;
        String checkText = downloading ? "正在下载更新…" : ("checking".equals(updateState) ? "正在检查更新…" : "检查" + channelName + "更新");
        TextView check = actionButton(checkText, !busy, this::checkForUpdates);
        add(check, 12);
        if ("available".equals(updateState) && !latestUrl.isEmpty()) {
            if (downloading) {
                add(actionButton("正在从" + (dlSource.isEmpty() ? "更新源" : dlSource) + "下载 v" + latestVersion + "…", false, () -> { }), 12);
            } else if (downloaded) {
                add(buttonPrimary("安装已下载的 v" + dlVersion, this::installDownloadedUpdate), 12);
                add(buttonOutline("重新下载（中国镜像）", Ui.ACCENT, () -> startUpdateDownload(true)), 10);
            } else {
                add(buttonPrimary("下载更新 v" + latestVersion + "（中国镜像）", () -> startUpdateDownload(true)), 12);
                add(buttonOutline("GitHub 直连下载", Ui.ACCENT, () -> startDownloadDirect()), 10);
            }
            add(buttonOutline("打开发布页", Ui.ACCENT, () -> openExternal(PROJECT_URL + "/releases")), 10);
        } else if ("error".equals(updateState) || "none".equals(updateState)) {
            add(buttonOutline("打开发布页", Ui.MUTED, () -> openExternal(PROJECT_URL + "/releases")), 10);
        }
        addText("应用内下载：优先走中国镜像站（gh-proxy.com → ghproxy.net），失败自动回退下一个镜像或 GitHub 直连；下载到应用私有目录后校验 APK 包名并调起系统安装器，无需浏览器。GitHub 直连下载则只走 GitHub 官方地址。", 11.5f, Ui.DIM, false, 8);
        addText("检测规则：正式版通道只看非预发布 Release；测试版通道只看预发布（prerelease，或版本号带 -beta/-rc 等后缀）Release；只取带 CW2Phone APK 附件的版本并按语义化版本号取最高者。当前安装为测试版时默认测试通道，选择会被记住。", 11.5f, Ui.DIM, false, 8);

        addSectionTitle("更新日志");
        LinearLayout cl = Ui.vertical(this);
        cl.setPadding(dp(18), dp(16), dp(18), dp(16));
        cl.setBackground(Ui.shape(this, Ui.CARD_SOLID, 22f));
        addChangelogItem(cl, "v" + appVersion, "当前测试版 · 2027-01-01", new String[]{
                "连接稳定性：等待 GATT 服务真正注册完成（onServiceAdded）后再广播，避免电脑过早连上导致找不到 TX 通知特征（CharacteristicNotFound）；插件端也加入短暂重试",
                "翻页笔：按钮发送按键时不再弹出 Toast 提示，改为触觉反馈——发送成功短震一下，发送失败双短震提示",
                "修复：按钮只保留按压缩放与平滑回弹，不再跟随手指平移弹回；底栏玻璃滴恢复 LiquidGlassTabBar 原生裁剪、弹性与拖动吸附，避免拖动时溢出/拉扯变形",
                "修复系统上岛：补全 Android 16 POST_PROMOTED_NOTIFICATIONS 权限；按 DSH Go 使用平台 Notification.Builder + android.requestPromotedOngoing=true + Notification.ProgressStyle + setShortCriticalText 提交 Live Updates；通知页新增「发送系统实时更新测试」「实时更新（上岛）设置」按钮与 canPostPromotedNotifications / hasPromotableCharacteristics 诊断",
                "新增「通知」标签页：课程上岛、预备铃（提前 5 / 10 / 15 分钟可选）、上课铃、下课铃提醒；课程上岛使用 Android 16 标准 Live Updates（promoted ongoing + shortCriticalText + 进度）请求系统状态栏胶囊 / 灵动岛显示，同时保留旧系统降级与应用内灵动岛浮层；附提醒记录与预览/测试按钮",
                "新增「翻页笔」二级页面：首页入口（可在关于 → 偏好设置开关）进入，布局与手表端一致；可控制电脑演示文稿 上一页 / 下一页 / 全屏 F5 / 退出 Esc / 播放空格，与手表端共用电脑插件 flip_page 命令",
                "首次使用引导：欢迎页 → 液态玻璃效果开关（实时预览）→ 默认进入界面（课表 / 换课 / 调休 / 连接 / 关于），完成后记住选择",
                "液态玻璃效果可随时在「关于 → 偏好设置」开关：关闭后底栏、主按钮与右下角圆钮切换为不透明纯色风格",
                "底栏修复：长按拖动玻璃滴时不再被菜单/父容器裁剪；主要按钮支持跟手拖动，松手 Q 弹回弹且不误触、不阻塞页面滚动",
                "关于页新增作者 Kryon 介绍与「查看 MIT 许可证」完整全文（Copyright (c) 2026 Kryon）"
        });
        addChangelogItem(cl, "v0.5.0-beta.1", "2026-12-27", new String[]{
                "应用内下载更新：发现新版本后可直接在「关于」页下载 APK，无需跳转浏览器；下载完成自动校验包名并调起系统安装器",
                "支持中国镜像站下载：gh-proxy.com → ghproxy.net → GitHub 直连 依次自动回退，每个源失败都会换下一个；也可手动选择「GitHub 直连下载」",
                "下载过程显示当前下载源、进度百分比与已接收大小；下载的安装包保存在应用私有目录，卸载应用时一并清理"
        });
        addChangelogItem(cl, "v0.4.0-beta.1", "2026-12-27", new String[]{
                "关于-更新支持正式版 / 测试版两个通道：分别检测非预发布 Release 与预发布 Release，只取带 CW2Phone APK 附件的版本，并按语义化版本号取最高者",
                "新增「正式版 / 测试版」切换并记住选择；测试版安装包默认选中测试版通道；进入关于页会自动检查一次",
                "发布流程改为 GitHub Actions：推送 v* 标签自动构建并创建 Release（标签带 - 的标记为预发布测试版）"
        });
        addChangelogItem(cl, "v0.3.0", "2026-12-27", new String[]{
                "连接电脑后自动切到「连接」页并显示配对码输入框；电脑已连上但通知未就绪时也可以先填码，就绪后自动发送",
                "界面背景改为纯色；应用图标换成 CW2 官方图标；右下角加入手机图案的液态玻璃圆钮（点击进入连接页）",
                "电脑端插件新增「优先连接手机」开关（默认开启），不再只连着仍在广播的手表"
        });
        addChangelogItem(cl, "v0.2.0", "2026-12-26", new String[]{
                "液态玻璃重制：底栏改用开源的 LiquidGlassTabBar，真 SDF 折射 + 色散，按住可拖动玻璃滴并吸附最近标签",
                "刷新按钮与主操作按钮改为 LiquidGlassFab / LiquidGlassButton，带按压液态回弹与拖动拉伸",
                "新增「关于」页：版本信息、检查更新、更新日志与开源致谢",
                "氛围背景加入极光与细点阵，给玻璃折射提供可读的高频细节"
        });
        addChangelogItem(cl, "v0.1.0", "2026-12-25", new String[]{
                "首个手机端版本：今日课表、换课（两节互换 / 换成其他科目）、调休、连接配对",
                "与手表端共用 com.kryon.cw2watch 插件与 BLE 协议；多电脑 hostId 令牌、双向解绑"
        });
        add(cl, 10);

        addSectionTitle("开源致谢");
        LinearLayout lic = Ui.vertical(this);
        lic.setPadding(dp(18), dp(16), dp(18), dp(16));
        lic.setBackground(Ui.shapeStroke(this, Ui.CARD_SOLID, 22f, Ui.HAIRLINE, 1f));
        lic.addView(Ui.label(this, "Liquid Glass for Android", 15.5f, Ui.TEXT, true));
        TextView licBody = Ui.label(this, "QWEA0/Liquid-Glass-Android · MIT License\nCopyright (c) 2025-2026 pandadog\n\n底栏、圆形按钮的 SDF 折射 / 色散 / 按压液态效果由该开源库提供。", 12.5f, Ui.MUTED, false);
        licBody.setLineSpacing(0, 1.2f);
        lic.addView(licBody, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(7)));
        add(lic, 10);

        LinearLayout licRow = Ui.horizontal(this);
        TextView viewLic = buttonOutline("查看许可证", Ui.ACCENT, this::showLicenseDialog);
        TextView openRepo = buttonOutline("打开项目", Ui.ACCENT, () -> openExternal("https://github.com/QWEA0/Liquid-Glass-Android"));
        LinearLayout.LayoutParams l1 = Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT, 0);
        l1.rightMargin = dp(5);
        LinearLayout.LayoutParams l2 = Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT, 0);
        l2.leftMargin = dp(5);
        licRow.addView(viewLic, l1);
        licRow.addView(openRepo, l2);
        add(licRow, 10);

        addSectionTitle("关于项目");
        add(infoCard("CW2 课表 · 手机端", "包名 com.kryon.cw2phone · 版本 v" + appVersion + "\n作者：Kryon · 用爱发电的个人开发者（联系 GitHub @Kryon2025）\n与 CW2 手表课表插件（com.kryon.cw2watch）共用同一套 BLE 协议；设备 ID 前缀 p-（手表是 w-），可在电脑插件里单独绑定。"), 10);
        add(buttonOutline("打开项目主页（GitHub）", Ui.ACCENT, () -> openExternal(PROJECT_URL)), 12);
        addText("更新检测通过 GitHub Releases 公共接口进行，不会上传任何个人数据。发布 Release（附件包含 CW2Phone*.apk）后，这里会提示新版本；点击下载后应用会从中国镜像站（自动回退 GitHub 直连）把安装包下载到应用私有目录并在应用内校验，然后调起系统安装器。", 12f, Ui.DIM, false, 18);
    }

    // ── 关于页 · 偏好设置 / 项目许可证 ──────────────────────────

    /** 「关于 → 偏好设置」卡片：液态玻璃开关、默认进入界面、重新查看引导。 */
    private View buildPreferencesCard() {
        LinearLayout card = Ui.vertical(this);
        card.setPadding(dp(18), dp(16), dp(18), dp(16));
        card.setBackground(Ui.shapeStroke(this, Ui.CARD_SOLID, 22f, Ui.HAIRLINE, 1f));

        // 1) 液态玻璃效果
        LinearLayout glassRow = Ui.horizontal(this);
        LinearLayout glassCol = Ui.vertical(this);
        glassCol.addView(Ui.label(this, "液态玻璃效果", 15f, Ui.TEXT, true));
        TextView glassSub = Ui.label(this, liquidGlass ? "开启 · 折射、色散与弹性动效" : "关闭 · 不透明纯色底栏与实心按钮", 12f, Ui.MUTED, false);
        glassCol.addView(glassSub, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(5)));
        glassRow.addView(glassCol, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT, 0));
        Switch glassSwitch = new Switch(this);
        styleSwitch(glassSwitch);
        glassSwitch.setChecked(liquidGlass);
        glassSwitch.setContentDescription("液态玻璃效果");
        glassSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (liquidGlass != isChecked) setLiquidGlass(isChecked);
        });
        glassRow.addView(glassSwitch);
        glassRow.setOnClickListener(v -> glassSwitch.setChecked(!glassSwitch.isChecked()));
        card.addView(glassRow);

        addPreferenceDivider(card, 14, 14);

        // 1.5) 翻页笔开关
        LinearLayout flipRow = Ui.horizontal(this);
        LinearLayout flipCol = Ui.vertical(this);
        flipCol.addView(Ui.label(this, "翻页笔", 15f, Ui.TEXT, true));
        flipCol.addView(Ui.label(this, "在首页显示翻页笔入口，可控制电脑演示文稿（上一页 / 下一页 / 全屏）", 12f, Ui.MUTED, false), Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(5)));
        flipRow.addView(flipCol, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT, 0));
        Switch flipSwitch = new Switch(this);
        styleSwitch(flipSwitch);
        flipSwitch.setChecked(prefs.isFlipPenEnabled());
        flipSwitch.setContentDescription("翻页笔");
        flipSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            prefs.setFlipPenEnabled(isChecked);
            toast(isChecked ? "翻页笔已启用" : "翻页笔已关闭");
            render(false);
        });
        flipRow.addView(flipSwitch);
        flipRow.setOnClickListener(v -> flipSwitch.setChecked(!flipSwitch.isChecked()));
        card.addView(flipRow);

        addPreferenceDivider(card, 14, 14);

        // 2) 默认进入界面
        LinearLayout pageCol = Ui.vertical(this);
        pageCol.addView(Ui.label(this, "默认进入界面", 15f, Ui.TEXT, true));
        int curDefault = normalizePage(prefs.getDefaultPage());
        pageCol.addView(Ui.label(this, "下次启动直接打开「" + PAGE_LABELS[curDefault] + "」", 12f, Ui.MUTED, false), Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(5)));
        LinearLayout pageChips = Ui.horizontal(this);
        for (int i = 0; i < PAGE_LABELS.length; i++) {
            final int idx = i;
            boolean sel = idx == curDefault;
            TextView chip = Ui.label(this, PAGE_LABELS[i], 13f, sel ? Ui.ON_ACCENT : Ui.TEXT, sel);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(0, dp(9), 0, dp(9));
            chip.setBackground(sel ? Ui.shape(this, Ui.ACCENT, 16f) : Ui.shape(this, Ui.CARD_SOFT, 16f));
            chip.setContentDescription("默认进入" + PAGE_LABELS[i]);
            chip.setOnClickListener(v -> selectDefaultPage(idx));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) clp.leftMargin = dp(6);
            pageChips.addView(chip, clp);
        }
        pageCol.addView(pageChips, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(10)));
        card.addView(pageCol);

        addPreferenceDivider(card, 14, 14);

        // 3) 重新查看引导
        LinearLayout guideRow = Ui.horizontal(this);
        LinearLayout guideCol = Ui.vertical(this);
        guideCol.addView(Ui.label(this, "重新查看引导", 15f, Ui.TEXT, true));
        TextView guideSub = Ui.label(this, "再次浏览欢迎页、液态玻璃与默认进入界面设置", 12f, Ui.MUTED, false);
        guideCol.addView(guideSub, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(5)));
        guideRow.addView(guideCol, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT, 0));
        TextView arrow = Ui.label(this, "›", 24f, Ui.ACCENT, true);
        arrow.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams arrowLp = new LinearLayout.LayoutParams(dp(32), dp(32));
        arrowLp.leftMargin = dp(8);
        guideRow.addView(arrow, arrowLp);
        guideRow.setClickable(true);
        guideRow.setFocusable(true);
        guideRow.setContentDescription("重新查看引导");
        guideRow.setOnClickListener(v -> showOnboarding(true));
        card.addView(guideRow);

        return card;
    }

    private void addPreferenceDivider(LinearLayout parent, int topDp, int bottomDp) {
        View line = new View(this);
        line.setBackgroundColor(Ui.HAIRLINE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        lp.topMargin = dp(topDp);
        lp.bottomMargin = dp(bottomDp);
        parent.addView(line, lp);
    }

    /** 深色主题下青色开关的统一外观（选中青色、未选中灰蓝）。 */
    private void styleSwitch(Switch sw) {
        sw.setShowText(false);
        sw.setThumbTintList(new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                new int[]{Ui.ACCENT, 0xFFB6C2D3}));
        sw.setTrackTintList(new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                new int[]{Ui.alpha(Ui.ACCENT, 0.45f), 0xFF334155}));
    }

    /** 弹出完整 MIT 许可证全文（res/raw/license_mit.txt）。 */
    private void showMitLicenseDialog() {
        String text;
        try (java.io.InputStream in = getResources().openRawResource(R.raw.license_mit)) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            text = out.toString("UTF-8");
        } catch (Exception e) {
            text = "MIT License\n\nCopyright (c) 2026 Kryon\n\n无法读取许可证文件。";
        }
        TextView tv = Ui.label(this, text, 12.5f, Ui.TEXT, false);
        tv.setLineSpacing(0, 1.2f);
        tv.setPadding(dp(22), dp(12), dp(22), dp(4));
        ScrollView sv = new ScrollView(this);
        sv.addView(tv);
        dialog().setTitle("MIT License · Copyright (c) 2026 Kryon").setView(sv).setPositiveButton("关闭", null).show();
    }

    private void addChangelogItem(LinearLayout parent, String version, String date, String[] items) {
        if (parent.getChildCount() > 0) {
            View sp = new View(this);
            sp.setBackgroundColor(Ui.HAIRLINE);
            parent.addView(sp, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(1), dp(14)));
        }
        LinearLayout head = Ui.horizontal(this);
        head.addView(Ui.label(this, version, 15f, Ui.ACCENT, true), Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT, 0));
        head.addView(Ui.label(this, date, 11.5f, Ui.DIM, false));
        parent.addView(head);
        for (String it : items) {
            TextView t = Ui.label(this, "· " + it, 13f, Ui.MUTED, false);
            t.setLineSpacing(0, 1.22f);
            parent.addView(t, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(8)));
        }
    }

    private void openExternal(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)));
        } catch (Exception e) {
            toast("没有可用的浏览器：" + e.getClass().getSimpleName());
        }
    }

    // ── 首次使用引导（欢迎 → 液态玻璃 → 默认进入界面） ─────────

    private void showOnboarding(boolean reopen) {
        onboardingReopen = reopen;
        onboardingStep = 0;
        draftLiquidGlass = liquidGlass;
        draftDefaultPage = normalizePage(prefs.getDefaultPage());
        renderOnboarding();
    }

    private void closeOnboarding() {
        View v = onboardingView;
        onboardingView = null;
        onboardingReopen = false;
        if (v != null && v.getParent() == root) root.removeView(v);
    }

    /** 完成引导：保存液态玻璃开关与默认进入界面，写入 onboarding_done，然后进入主界面。 */
    private void finishOnboarding() {
        boolean firstRun = !prefs.isOnboardingDone();
        liquidGlass = draftLiquidGlass;
        prefs.setLiquidGlassEnabled(liquidGlass);
        int target = normalizePage(draftDefaultPage);
        prefs.setDefaultPage(target);
        prefs.setOnboardingDone(true);
        closeOnboarding();
        applyAppearance();
        if (firstRun) {
            // 首次引导完成：直接进入所选的默认界面
            openPage(target, true);
        } else {
            // 从「关于」重新查看：保存后回到主界面当前页，新的默认界面在下次启动生效
            openPage(page, true);
        }
        toast("偏好已保存");
    }

    /** 重建引导浮层（覆盖在主界面之上）：顶部品牌与步骤、可滚动内容、底部圆点与上下步按钮。 */
    private void renderOnboarding() {
        if (root == null) return;
        if (onboardingView != null && onboardingView.getParent() == root) root.removeView(onboardingView);
        onboardingStep = Math.max(0, Math.min(ONBOARDING_STEPS - 1, onboardingStep));

        FrameLayout overlay = new FrameLayout(this);
        overlay.setClickable(true);
        overlay.setFocusable(true);
        // 深色渐变 + 右上角青色柔光，沿用主界面 #070B12 / #3DD9C8 的配色
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0xFF071019, 0xFF0A1C26, 0xFF070B12});
        overlay.setBackground(bg);

        View glow = new View(this);
        GradientDrawable glowBg = new GradientDrawable();
        glowBg.setShape(GradientDrawable.OVAL);
        glowBg.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        glowBg.setGradientRadius(Ui.px(this, 200f));
        glowBg.setColors(new int[]{0x403DD9C8, 0x143DD9C8, 0x003DD9C8});
        glowBg.setGradientCenter(0.5f, 0.5f);
        glow.setBackground(glowBg);
        FrameLayout.LayoutParams glowLp = new FrameLayout.LayoutParams(dp(380), dp(380), Gravity.TOP | Gravity.END);
        glowLp.topMargin = dp(-140);
        glowLp.rightMargin = dp(-140);
        overlay.addView(glow, glowLp);

        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(dp(22), dp(24), dp(22), dp(22));
        overlay.addView(column, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 顶部品牌行 + 步骤计数
        LinearLayout brand = Ui.horizontal(this);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.ic_launcher);
        brand.addView(logo, new LinearLayout.LayoutParams(dp(38), dp(38)));
        LinearLayout bcol = Ui.vertical(this);
        bcol.addView(Ui.label(this, "CW2 课表", 16f, Ui.TEXT, true));
        TextView bsub = Ui.label(this, "CLASS WIDGETS · 手机端", 9.5f, Ui.ACCENT, true);
        bsub.setLetterSpacing(0.14f);
        bcol.addView(bsub, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(3)));
        LinearLayout.LayoutParams bclp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        bclp.leftMargin = dp(11);
        brand.addView(bcol, bclp);
        TextView stepTv = Ui.label(this, (onboardingStep + 1) + " / " + ONBOARDING_STEPS, 12f, Ui.ACCENT, true);
        stepTv.setPadding(dp(11), dp(6), dp(11), dp(6));
        stepTv.setBackground(Ui.shapeStroke(this, 0x143DD9C8, 16f, 0x553DD9C8, 1f));
        brand.addView(stepTv);
        column.addView(brand);

        // 可滚动的内容区（小屏幕也能完整看到所有选项）
        ScrollView sc = new ScrollView(this);
        sc.setFillViewport(true);
        sc.setVerticalScrollBarEnabled(false);
        sc.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout body = Ui.vertical(this);
        body.setPadding(0, dp(26), 0, dp(14));
        sc.addView(body, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        column.addView(sc, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        if (onboardingStep == 0) buildOnboardingWelcome(body);
        else if (onboardingStep == 1) buildOnboardingAppearance(body);
        else buildOnboardingDefaultPage(body);

        // 底部步骤圆点（当前步骤为青色长条）
        LinearLayout dots = Ui.horizontal(this);
        dots.setGravity(Gravity.CENTER);
        for (int i = 0; i < ONBOARDING_STEPS; i++) {
            View dot = new View(this);
            boolean activeDot = i == onboardingStep;
            GradientDrawable dd = new GradientDrawable();
            dd.setShape(GradientDrawable.RECTANGLE);
            dd.setCornerRadius(Ui.px(this, 4f));
            dd.setColor(activeDot ? Ui.ACCENT : 0xFF334155);
            dot.setBackground(dd);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(activeDot ? 22 : 8), dp(8));
            if (i > 0) dlp.leftMargin = dp(6);
            dots.addView(dot, dlp);
        }
        column.addView(dots, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 底部操作按钮：上一步 / 下一步或完成并进入
        LinearLayout actions = Ui.horizontal(this);
        if (onboardingStep > 0) {
            TextView back = onboardingButton("上一步", false);
            back.setOnClickListener(v -> { onboardingStep--; renderOnboarding(); });
            ElasticTouch.attach(back, 0.96f, 14f, 8f);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            blp.rightMargin = dp(10);
            actions.addView(back, blp);
        }
        String primaryText = onboardingStep == ONBOARDING_STEPS - 1 ? "完成并进入" : (onboardingStep == 0 ? "开始设置" : "下一步");
        TextView primary = onboardingButton(primaryText, true);
        primary.setOnClickListener(v -> {
            if (onboardingStep == ONBOARDING_STEPS - 1) finishOnboarding();
            else { onboardingStep++; renderOnboarding(); }
        });
        ElasticTouch.attach(primary, 0.96f, 16f, 10f);
        LinearLayout.LayoutParams plp = onboardingStep > 0
                ? new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.6f)
                : new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        actions.addView(primary, plp);
        LinearLayout.LayoutParams actLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        actLp.topMargin = dp(18);
        column.addView(actions, actLp);

        TextView note = Ui.label(this, "偏好仅保存在本机，之后可在「关于 → 偏好设置」中修改", 11f, Ui.DIM, false);
        note.setGravity(Gravity.CENTER);
        column.addView(note, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(12)));

        onboardingView = overlay;
        root.addView(overlay, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        overlay.setAlpha(0f);
        overlay.animate().alpha(1f).setDuration(220).start();
    }

    private void onboardingHeader(LinearLayout body, String overline, String title, String subtitle) {
        TextView over = Ui.label(this, overline, 11f, Ui.ACCENT, true);
        over.setLetterSpacing(0.14f);
        body.addView(over);
        TextView t = Ui.label(this, title, 28f, Ui.TEXT, true);
        t.setLineSpacing(0, 1.14f);
        body.addView(t, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(10)));
        TextView s = Ui.label(this, subtitle, 14f, Ui.MUTED, false);
        s.setLineSpacing(0, 1.28f);
        body.addView(s, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(12)));
    }

    private LinearLayout onboardingFeature(int iconRes, String title, String desc) {
        LinearLayout row = Ui.horizontal(this);
        row.setPadding(dp(14), dp(13), dp(14), dp(13));
        row.setBackground(Ui.shapeStroke(this, 0xFF101B2A, 20f, Ui.HAIRLINE, 1f));
        ImageView icon = new ImageView(this);
        icon.setImageResource(iconRes);
        icon.setImageTintList(ColorStateList.valueOf(Ui.ACCENT));
        icon.setBackground(Ui.shape(this, 0x263DD9C8, 14f));
        icon.setPadding(dp(9), dp(9), dp(9), dp(9));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(42), dp(42));
        ilp.rightMargin = dp(12);
        row.addView(icon, ilp);
        LinearLayout col = Ui.vertical(this);
        col.addView(Ui.label(this, title, 15.5f, Ui.TEXT, true));
        TextView d = Ui.label(this, desc, 12.5f, Ui.MUTED, false);
        d.setLineSpacing(0, 1.22f);
        col.addView(d, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(5)));
        row.addView(col, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT, 0));
        return row;
    }

    private TextView onboardingButton(String text, boolean primary) {
        TextView b = Ui.label(this, text, 15.5f, primary ? Ui.ON_ACCENT : Ui.TEXT, true);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(18), dp(15), dp(18), dp(15));
        if (primary) {
            b.setBackground(Ui.gradient(this, new int[]{0xFF6FF2E4, Ui.ACCENT}, GradientDrawable.Orientation.TL_BR, 26f));
        } else {
            b.setBackground(Ui.shapeStroke(this, 0xFF131C2B, 26f, 0xFF31435A, 1.2f));
        }
        b.setClickable(true);
        b.setFocusable(true);
        return b;
    }

    /** 引导 ①：欢迎与功能说明。 */
    private void buildOnboardingWelcome(LinearLayout body) {
        onboardingHeader(body, "WELCOME · 欢迎", "你好，欢迎使用\nCW2 课表", "把 Class Widgets 2 的课表带进手机。通过蓝牙与电脑上的「手表课表」插件连接后，今日课程会自动保持同步，临时换课、调休也能随手完成。");
        body.addView(onboardingFeature(R.drawable.ic_tab_schedule, "今日课表，一眼掌握", "当前课程、上课进度与下一节倒计时；离线时也能查看上次同步的课表。"), Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(12)));
        body.addView(onboardingFeature(R.drawable.ic_tab_swap, "换课 · 调休，随手完成", "临时互换两节课、更换科目，或让某一天按另一天的课表上课，随时都能撤销。"), Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(10)));
        body.addView(onboardingFeature(R.drawable.ic_tab_link, "蓝牙配对，自动同步", "与电脑端 Class Widgets 2 的「手表课表」插件配对一次，之后自动重连并同步课表。"), Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(10)));
        TextView nextHint = Ui.label(this, "接下来只需两步：选择界面质感，再挑一个打开应用时最先看到的页面。", 12.5f, Ui.DIM, false);
        nextHint.setLineSpacing(0, 1.25f);
        body.addView(nextHint, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(16)));
    }

    /** 引导 ②：液态玻璃效果开关（默认开，可关，选择在完成时持久化）+ 实时预览。 */
    private void buildOnboardingAppearance(LinearLayout body) {
        onboardingHeader(body, "APPEARANCE · 外观", "喜欢哪种质感？", "液态玻璃使用开源 Liquid Glass 渲染，带来折射、色散与弹性回弹；关闭后切换为不透明纯色界面，更清晰、更省电。两种风格随时都能在「关于 → 偏好设置」中切换。");

        final LinearLayout toggle = Ui.horizontal(this);
        toggle.setPadding(dp(16), dp(14), dp(10), dp(14));
        LinearLayout tcol = Ui.vertical(this);
        tcol.addView(Ui.label(this, "液态玻璃效果", 16f, Ui.TEXT, true));
        final TextView tsub = Ui.label(this, "", 12f, Ui.MUTED, false);
        tcol.addView(tsub, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(5)));
        toggle.addView(tcol, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT, 0));
        final Switch sw = new Switch(this);
        styleSwitch(sw);
        sw.setChecked(draftLiquidGlass);
        sw.setContentDescription("液态玻璃效果");
        toggle.addView(sw);

        // 实时预览：底栏 + 主按钮示意图，随开关在玻璃 / 不透明纯色之间切换
        final LinearLayout pv = Ui.vertical(this);
        pv.setPadding(dp(16), dp(14), dp(16), dp(16));
        pv.setBackground(Ui.gradient(this, new int[]{0xFF0D2530, 0xFF0B1624}, GradientDrawable.Orientation.TL_BR, 24f));
        final TextView pvTitle = Ui.label(this, "", 10.5f, Ui.ACCENT, true);
        pvTitle.setLetterSpacing(0.12f);
        pv.addView(pvTitle);
        final LinearLayout pvBar = Ui.horizontal(this);
        pvBar.setGravity(Gravity.CENTER_VERTICAL);
        pvBar.setPadding(dp(5), dp(5), dp(5), dp(5));
        final List<TextView> pvItems = new ArrayList<>();
        for (int i = 0; i < PAGE_LABELS.length; i++) {
            TextView item = Ui.label(this, PAGE_LABELS[i], 10.5f, Ui.MUTED, true);
            item.setGravity(Gravity.CENTER);
            item.setPadding(0, dp(9), 0, dp(9));
            pvBar.addView(item, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            pvItems.add(item);
        }
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        barLp.topMargin = dp(12);
        pv.addView(pvBar, barLp);
        final TextView pvBtn = Ui.label(this, "开始使用", 13f, 0xFFEFFFFB, true);
        pvBtn.setGravity(Gravity.CENTER);
        pvBtn.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        btnLp.topMargin = dp(12);
        pv.addView(pvBtn, btnLp);

        final Runnable applyState = () -> {
            boolean glass = draftLiquidGlass;
            tsub.setText(glass ? "开启 · 折射、色散与弹性动效" : "关闭 · 不透明纯色界面");
            toggle.setBackground(Ui.shapeStroke(this, 0xFF101B2A, 22f, glass ? 0x803DD9C8 : Ui.HAIRLINE, 1.2f));
            pvTitle.setText("实时预览 · " + (glass ? "液态玻璃" : "不透明纯色"));
            if (glass) {
                GradientDrawable g = Ui.gradient(this, new int[]{0x553DD9C8, 0x22FFFFFF, 0x443DD9C8}, GradientDrawable.Orientation.TL_BR, 22f);
                g.setStroke(dp(1), 0x993DD9C8);
                pvBar.setBackground(g);
                pvBar.setElevation(dp(4));
            } else {
                pvBar.setBackground(Ui.shapeStroke(this, 0xFF0F1926, 22f, 0xFF223247, 1.1f));
                pvBar.setElevation(dp(2));
            }
            for (int i = 0; i < pvItems.size(); i++) {
                TextView item = pvItems.get(i);
                if (i == 0) {
                    if (glass) {
                        GradientDrawable sg = Ui.gradient(this, new int[]{0x993DD9C8, 0x553DD9C8}, GradientDrawable.Orientation.TL_BR, 16f);
                        sg.setStroke(dp(1), 0xCC9FF7EE);
                        item.setBackground(sg);
                        item.setTextColor(0xFFFFFFFF);
                    } else {
                        item.setBackground(Ui.shape(this, Ui.blend(0xFF0F1926, Ui.ACCENT, 0.24f) | 0xFF000000, 16f));
                        item.setTextColor(Ui.ACCENT);
                    }
                } else {
                    item.setBackground(null);
                    item.setTextColor(glass ? 0xCCFFFFFF : Ui.MUTED);
                }
            }
            if (glass) {
                GradientDrawable b = Ui.gradient(this, new int[]{0x803DD9C8, 0x333DD9C8}, GradientDrawable.Orientation.TL_BR, 23f);
                b.setStroke(dp(1), 0xB39FF7EE);
                pvBtn.setBackground(b);
                pvBtn.setTextColor(0xFFEFFFFB);
            } else {
                pvBtn.setBackground(Ui.shape(this, Ui.ACCENT, 23f));
                pvBtn.setTextColor(Ui.ON_ACCENT);
            }
        };
        sw.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (draftLiquidGlass == isChecked) return;
            draftLiquidGlass = isChecked;
            applyState.run();
        });
        toggle.setOnClickListener(v -> sw.setChecked(!sw.isChecked()));
        applyState.run();

        body.addView(toggle, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(22)));
        body.addView(pv, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(14)));

        TextView hint = Ui.label(this, "选择会保存在本机，点击「完成并进入」后立即生效。", 11.5f, Ui.DIM, false);
        body.addView(hint, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(12)));
    }

    /** 引导 ③：默认进入界面（课表 / 换课 / 调休 / 连接 / 关于），单选并持久化。 */
    private void buildOnboardingDefaultPage(LinearLayout body) {
        onboardingHeader(body, "START PAGE · 默认界面", "打开应用时，\n先看到哪一页？", "选一个你最常用的界面，之后每次启动都会直接进入。也可以在「关于 → 偏好设置」里随时修改，或重新查看这份引导。");
        for (int i = 0; i < PAGE_LABELS.length; i++) {
            final int idx = i;
            boolean sel = draftDefaultPage == idx;
            LinearLayout row = Ui.horizontal(this);
            row.setPadding(dp(14), dp(13), dp(14), dp(13));
            row.setBackground(sel
                    ? Ui.shapeStroke(this, Ui.blend(0xFF131C2B, Ui.ACCENT, 0.18f) | 0xFF000000, 20f, Ui.ACCENT, 1.5f)
                    : Ui.shapeStroke(this, 0xFF101B2A, 20f, Ui.HAIRLINE, 1f));
            ImageView icon = new ImageView(this);
            icon.setImageResource(PAGE_ICONS[i]);
            icon.setImageTintList(ColorStateList.valueOf(sel ? Ui.ACCENT : Ui.MUTED));
            icon.setBackground(Ui.shape(this, sel ? 0x263DD9C8 : 0x14FFFFFF, 14f));
            icon.setPadding(dp(9), dp(9), dp(9), dp(9));
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(42), dp(42));
            ilp.rightMargin = dp(12);
            row.addView(icon, ilp);
            LinearLayout col = Ui.vertical(this);
            col.addView(Ui.label(this, PAGE_LABELS[i], 16f, Ui.TEXT, true));
            col.addView(Ui.label(this, PAGE_HINTS[i], 12.5f, Ui.MUTED, false), Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(4)));
            row.addView(col, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT, 0));
            TextView check = Ui.label(this, sel ? "✓" : "", 13f, Ui.ON_ACCENT, true);
            check.setGravity(Gravity.CENTER);
            check.setBackground(sel ? Ui.shape(this, Ui.ACCENT, 11f) : Ui.shapeStroke(this, 0, 11f, 0x883D4E63, 1.3f));
            row.addView(check, new LinearLayout.LayoutParams(dp(22), dp(22)));
            row.setContentDescription("默认进入" + PAGE_LABELS[i]);
            row.setOnClickListener(v -> {
                if (draftDefaultPage == idx) return;
                draftDefaultPage = idx;
                renderOnboarding();
            });
            row.setClickable(true);
            row.setFocusable(true);
            body.addView(row, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(10)));
        }
        TextView foot = Ui.label(this, "提示：默认进入界面只影响下次启动时的首页；首次完成后会直接进入你选择的页面。", 11.5f, Ui.DIM, false);
        foot.setLineSpacing(0, 1.2f);
        body.addView(foot, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(12)));
    }

    // ── 应用内下载更新（镜像优先） ─────────────────────────────

    private void resetUpdateDownload() {
        if (updateDownloader != null) updateDownloader.cancel();
        dlState = "idle";
        dlVersion = "";
        dlPath = "";
        dlSource = "";
        dlMessage = "";
        dlProgress = 0;
        dlReceived = 0;
        dlTotal = 0;
        dlProgressBar = null;
        dlProgressText = null;
    }

    private void startDownloadDirect() {
        startUpdateDownload(false);
    }

    private void startUpdateDownload(boolean useMirror) {
        if (!"available".equals(updateState) || latestUrl.isEmpty() || latestVersion.isEmpty()) return;
        if ("downloading".equals(dlState)) return;
        final String ver = latestVersion;
        final String directUrl = latestUrl;
        if (updateDownloader == null) updateDownloader = new UpdateDownloader(this);
        dlState = "downloading";
        dlVersion = ver;
        dlPath = "";
        dlMessage = "";
        dlSource = useMirror ? "中国镜像" : "GitHub 直连";
        dlProgress = 0;
        dlReceived = 0;
        dlTotal = 0;
        dlProgressBar = null;
        dlProgressText = null;
        if (page == PAGE_ABOUT) render(false);
        updateDownloader.start(directUrl, ver, useMirror, new UpdateDownloader.Listener() {
            @Override
            public void onDownloadProgress(int progress, long received, long total, String sourceLabel) {
                if (!ver.equals(dlVersion) || !"downloading".equals(dlState)) return;
                dlProgress = progress;
                dlReceived = received;
                dlTotal = total;
                if (sourceLabel != null && !sourceLabel.isEmpty()) dlSource = sourceLabel;
                applyDownloadProgressUi();
            }

            @Override
            public void onDownloadFinished(boolean ok, String path, String finishedVersion, String message) {
                if (!ver.equals(dlVersion)) return;
                if (ok) {
                    dlState = "done";
                    dlPath = path;
                    dlMessage = "";
                    dlProgress = 100;
                    toast("v" + finishedVersion + " 下载完成，已校验安装包");
                } else {
                    dlState = "error";
                    dlPath = "";
                    dlMessage = message == null || message.isEmpty() ? "下载失败，请重试或改用 GitHub 直连" : message;
                }
                dlProgressBar = null;
                dlProgressText = null;
                if (page == PAGE_ABOUT) render(false);
            }
        });
    }

    /** 只刷新进度条与进度文字，不重建整个页面。 */
    private void applyDownloadProgressUi() {
        if (dlProgressBar == null || dlProgressText == null) return;
        if (dlProgress >= 0) {
            dlProgressBar.setIndeterminate(false);
            dlProgressBar.setProgress(dlProgress);
        }
        dlProgressText.setText(downloadStatusLine());
    }

    private String downloadStatusLine() {
        String src = dlSource.isEmpty() ? "更新源" : dlSource;
        if (dlTotal > 0) {
            String pct = dlProgress >= 0 ? dlProgress + "%" : "";
            return "正在从 " + src + " 下载 v" + dlVersion + "… " + pct + "（" + formatBytes(dlReceived) + " / " + formatBytes(dlTotal) + "）";
        }
        return "正在从 " + src + " 下载 v" + dlVersion + "… 已接收 " + formatBytes(dlReceived);
    }

    private static String formatBytes(long bytes) {
        if (bytes <= 0) return "0 KB";
        if (bytes < 1024L * 1024L) return Math.max(1L, Math.round(bytes / 1024.0)) + " KB";
        return String.format(java.util.Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0));
    }

    private void installDownloadedUpdate() {
        if (dlPath.isEmpty() || !new File(dlPath).isFile()) {
            dlState = "error";
            dlMessage = "已下载的安装包不存在，请重新下载";
            if (page == PAGE_ABOUT) render(false);
            return;
        }
        File apk = new File(dlPath);
        if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
            toast("请允许本应用「安装未知应用」，返回后再点「安装已下载的更新」");
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName())));
            } catch (Exception e) {
                toast("无法打开安装权限设置：" + e.getClass().getSimpleName());
            }
            return;
        }
        try {
            Uri uri = androidx.core.content.FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", apk);
            Intent it = new Intent(Intent.ACTION_VIEW);
            it.setDataAndType(uri, "application/vnd.android.package-archive");
            it.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            it.setClipData(ClipData.newRawUri("apk", uri));
            startActivity(it);
            toast("正在调起系统安装器…");
        } catch (Exception e) {
            dlMessage = "无法调起系统安装器：" + e.getClass().getSimpleName() + (e.getMessage() == null ? "" : "（" + e.getMessage() + "）");
            dlState = "error";
            if (page == PAGE_ABOUT) render(false);
        }
    }

    private void showLicenseDialog() {
        String text;
        try (java.io.InputStream in = getResources().openRawResource(R.raw.liquid_glass_license)) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            text = out.toString("UTF-8");
        } catch (Exception e) {
            text = "无法读取许可证文件。";
        }
        TextView tv = Ui.label(this, text, 12.5f, Ui.TEXT, false);
        tv.setLineSpacing(0, 1.2f);
        tv.setPadding(dp(22), dp(12), dp(22), dp(4));
        ScrollView sv = new ScrollView(this);
        sv.addView(tv);
        dialog().setTitle("Liquid Glass for Android · MIT License").setView(sv).setPositiveButton("关闭", null).show();
    }

    private void selectUpdateChannel(String channel) {
        if (channel == null || channel.equals(updateChannel)) return;
        updateChannel = channel;
        session.setUpdateChannel(channel);
        updateState = "idle";
        updateMessage = "";
        latestVersion = "";
        latestUrl = "";
        resetUpdateDownload();
        checkForUpdates();
    }

    private void checkForUpdates() {
        if ("checking".equals(updateState) || "downloading".equals(dlState)) return;
        updateState = "checking";
        updateMessage = "";
        if (page == PAGE_ABOUT) render(false);
        final String current = appVersion;
        final String channel = updateChannel;
        final boolean wantBeta = "beta".equals(channel);
        final String channelName = wantBeta ? "测试版" : "正式版";
        new Thread(() -> {
            String state; String msg; String ver = ""; String url = "";
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(UPDATE_API).openConnection();
                c.setConnectTimeout(9000);
                c.setReadTimeout(9000);
                c.setRequestMethod("GET");
                c.setRequestProperty("Accept", "application/vnd.github+json");
                c.setRequestProperty("User-Agent", "CW2Phone/" + current);
                int code = c.getResponseCode();
                if (code == 404) {
                    state = "error"; msg = "尚未找到发布仓库（" + UPDATE_REPO + "）";
                } else if (code == 403) {
                    state = "error"; msg = "GitHub API 暂时限流，请稍后再试";
                } else if (code >= 200 && code < 300) {
                    StringBuilder sb = new StringBuilder();
                    try (InputStream in = c.getInputStream(); BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                        String line;
                        while ((line = br.readLine()) != null) sb.append(line).append(' ');
                    }
                    JSONArray arr = new JSONArray(sb.toString());
                    JSONObject bestRel = null;
                    JSONObject bestAsset = null;
                    String bestVer = "";
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject rel = arr.optJSONObject(i);
                        if (rel == null || rel.optBoolean("draft", false)) continue;
                        String tag = rel.optString("tag_name", "");
                        String v0 = normalizeVersion(tag);
                        if (v0.isEmpty()) continue;
                        boolean isPre = rel.optBoolean("prerelease", false) || v0.indexOf('-') >= 0;
                        if (isPre != wantBeta) continue;
                        JSONObject asset = findApkAsset(rel);
                        if (asset == null) continue;
                        if (bestRel == null || compareVersions(v0, bestVer) > 0) {
                            bestRel = rel;
                            bestAsset = asset;
                            bestVer = v0;
                        }
                    }
                    if (bestRel == null) {
                        state = "none";
                        msg = wantBeta ? "暂无已发布的测试版 APK（预发布 Release）" : "暂无已发布的正式版 APK（正式 Release）";
                    } else {
                        ver = bestVer;
                        url = bestAsset.optString("browser_download_url", "");
                        if (compareVersions(ver, current) > 0) {
                            state = "available";
                            msg = "发现新" + channelName + " v" + ver + "，可在应用内直接下载并安装";
                        } else {
                            state = "latest";
                            boolean currentStable = current.indexOf('-') < 0;
                            if (wantBeta) msg = "当前已是最新测试版 v" + current + "（最新测试版 v" + ver + "）";
                            else if (!currentStable && compareVersions(current, ver) > 0) msg = "当前已是比正式版更新的测试版 v" + current + "（最新正式版 v" + ver + "）";
                            else msg = "当前已是最新正式版 v" + current;
                        }
                    }
                } else {
                    state = "error"; msg = "检查更新失败（HTTP " + code + "）";
                }
                try { c.disconnect(); } catch (Exception ignored) { }
            } catch (Exception e) {
                state = "error"; msg = "网络不可用，检查更新失败（" + e.getClass().getSimpleName() + "）";
            }
            final String fState = state, fMsg = msg, fVer = ver, fUrl = url;
            runOnUiThread(() -> {
                if (!channel.equals(updateChannel)) return; // 用户已切换通道，丢弃旧请求结果
                // 查到的是另一个版本：丢弃旧版本的下载状态，避免拿旧包当新版本安装
                if ("available".equals(fState) && !fVer.equals(dlVersion) && !"downloading".equals(dlState)) {
                    resetUpdateDownload();
                }
                updateState = fState;
                updateMessage = fMsg;
                latestVersion = fVer;
                latestUrl = fUrl;
                if (page == PAGE_ABOUT) render(false);
            });
        }, "cw2-update-check").start();
    }

    private static JSONObject findApkAsset(JSONObject rel) {
        JSONArray assets = rel.optJSONArray("assets");
        if (assets == null) return null;
        JSONObject fallback = null;
        for (int i = 0; i < assets.length(); i++) {
            JSONObject a = assets.optJSONObject(i);
            if (a == null) continue;
            String nm = a.optString("name", "").toLowerCase(java.util.Locale.ROOT);
            if (!nm.endsWith(".apk")) continue;
            if (nm.contains("cw2phone")) return a;
            if (fallback == null) fallback = a;
        }
        return fallback;
    }

    private static String normalizeVersion(String tag) {
        String v = tag == null ? "" : tag.trim();
        if (v.startsWith("v") || v.startsWith("V")) v = v.substring(1);
        return v;
    }

    /** 语义化版本比较：主版本逐段数值比较；同主版本时预发布 < 正式版；预发布标识按 semver 规则比较。 */
    private static int compareVersions(String va, String vb) {
        String a = normalizeVersion(va), b = normalizeVersion(vb);
        String am = a, ap = "", bm = b, bp = "";
        int ai = a.indexOf('-');
        if (ai >= 0) { am = a.substring(0, ai); ap = a.substring(ai + 1); }
        int bi = b.indexOf('-');
        if (bi >= 0) { bm = b.substring(0, bi); bp = b.substring(bi + 1); }
        int[] na = numericParts(am), nb = numericParts(bm);
        int n = Math.max(na.length, nb.length);
        for (int i = 0; i < n; i++) {
            int x = i < na.length ? na[i] : 0, y = i < nb.length ? nb[i] : 0;
            if (x != y) return x > y ? 1 : -1;
        }
        boolean aRelease = ap.isEmpty(), bRelease = bp.isEmpty();
        if (aRelease && bRelease) return 0;
        if (aRelease) return 1;
        if (bRelease) return -1;
        String[] pa = ap.split("[.-]"), pb = bp.split("[.-]");
        int pn = Math.max(pa.length, pb.length);
        for (int i = 0; i < pn; i++) {
            if (i >= pa.length) return -1;
            if (i >= pb.length) return 1;
            String x = pa[i], y = pb[i];
            boolean xn = x.matches("[0-9]+"), yn = y.matches("[0-9]+");
            if (xn && yn) {
                long lx = Long.parseLong(x), ly = Long.parseLong(y);
                if (lx != ly) return lx > ly ? 1 : -1;
            } else if (xn != yn) {
                return xn ? -1 : 1;
            } else {
                int c = x.compareToIgnoreCase(y);
                if (c != 0) return c > 0 ? 1 : -1;
            }
        }
        return 0;
    }

    private static int[] numericParts(String main) {
        String[] seg = main.replace('.', ':').split(":");
        int[] out = new int[seg.length];
        for (int i = 0; i < seg.length; i++) {
            String d = seg[i].replaceAll("[^0-9]", "");
            try { out[i] = d.isEmpty() ? 0 : Integer.parseInt(d); } catch (Exception e) { out[i] = 0; }
        }
        return out;
    }

    // ── 翻页笔（二级页面，布局与手表端一致） ─────────────────────

    private View buildFlipEntry() {
        LinearLayout row = Ui.horizontal(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(11), dp(14), dp(11));
        int top = Ui.blend(Ui.CARD_SOLID, Ui.WARN, 0.18f) | 0xFF000000;
        int bottom = Ui.blend(Ui.CARD_SOLID, Ui.ACCENT, 0.08f) | 0xFF000000;
        GradientDrawable bg = Ui.gradient(this, new int[]{top, bottom}, GradientDrawable.Orientation.TL_BR, 22f);
        bg.setStroke(dp(1), Ui.blend(Ui.CARD_SOLID, Ui.WARN, 0.45f) | 0xFF000000);
        row.setBackground(bg);
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_flip_slide);
        icon.setColorFilter(Ui.WARN);
        row.addView(icon, new LinearLayout.LayoutParams(dp(28), dp(28)));
        LinearLayout col = Ui.vertical(this);
        col.setPadding(dp(12), 0, 0, 0);
        col.addView(Ui.label(this, "翻页笔", 16f, Ui.TEXT, true));
        col.addView(Ui.label(this, "控制电脑演示文稿 · 上一页 / 下一页 / 全屏", 12f, Ui.MUTED, false), Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(4)));
        row.addView(col, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT, 0));
        TextView arrow = Ui.label(this, "›", 24f, Ui.WARN, true);
        arrow.setGravity(Gravity.CENTER);
        row.addView(arrow, new LinearLayout.LayoutParams(dp(30), dp(30)));
        row.setClickable(true);
        row.setFocusable(true);
        row.setContentDescription("翻页笔");
        row.setOnClickListener(v -> openPage(PAGE_FLIP, true));
        ElasticTouch.attach(row, 0.97f, 16f, 10f);
        return row;
    }

    private void buildFlipPen() {
        addHeader("PRESENTER", "翻页笔", "控制电脑当前演示文稿 · 与手表端共用电脑插件");
        if (!prefs.isFlipPenEnabled()) {
            add(infoCard("翻页笔未启用", "翻页笔是可选功能。启用后，手机上的按钮会把「上一页 / 下一页 / 全屏」等按键发送到已连接的电脑，适合演示 PPT、Keynote 或浏览器幻灯片。"), 18);
            add(buttonPrimary("启用翻页笔", () -> {
                prefs.setFlipPenEnabled(true);
                render(false);
                toast("翻页笔已启用");
            }), 16);
            return;
        }
        String host = session.hostName == null ? "" : session.hostName.trim();
        if (!session.isReady()) {
            add(infoCard("尚未连接电脑", "请先到「连接」页连上电脑上的 Class Widgets 2 并输入 6 位配对码，再回来使用翻页笔。\n\n提示：电脑端需要安装「蓝牙换课」插件 v0.2.0 或更高版本才能识别翻页按键。"), 18);
            add(buttonPrimary("去连接电脑", () -> openPage(PAGE_CONNECT, true)), 16);
            return;
        }
        add(banner("● 已连接 · " + (host.isEmpty() ? "电脑" : host), Ui.ACCENT), 16);

        addText("上一页 / 下一页", 15f, Ui.TEXT, true, 22);
        LinearLayout row = Ui.horizontal(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout prev = flipPad(R.drawable.ic_flip_prev, "上一页", "Page Up", false, () -> flipAction("prev"));
        LinearLayout next = flipPad(R.drawable.ic_flip_next, "下一页", "Page Down", true, () -> flipAction("next"));
        LinearLayout.LayoutParams lp1 = Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT, 0);
        lp1.rightMargin = dp(6);
        LinearLayout.LayoutParams lp2 = Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT, 0);
        lp2.leftMargin = dp(6);
        row.addView(prev, lp1);
        row.addView(next, lp2);
        add(row, 10);

        addText("演示控制", 15f, Ui.TEXT, true, 22);
        LinearLayout row2 = Ui.horizontal(this);
        row2.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout full = flipSmallPad(R.drawable.ic_flip_full, "全屏", "F5", () -> flipAction("fullscreen"));
        LinearLayout exit = flipSmallPad(R.drawable.ic_flip_exit, "退出", "Esc", () -> flipAction("esc"));
        LinearLayout play = flipSmallPad(R.drawable.ic_flip_play, "播放", "空格", () -> flipAction("play"));
        LinearLayout.LayoutParams a = Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT, 0);
        a.rightMargin = dp(5);
        LinearLayout.LayoutParams b = Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT, 0);
        b.leftMargin = dp(5);
        b.rightMargin = dp(5);
        LinearLayout.LayoutParams c = Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT, 0);
        c.leftMargin = dp(5);
        row2.addView(full, a);
        row2.addView(exit, b);
        row2.addView(play, c);
        add(row2, 10);

        add(infoCard("使用提示", "电脑需处于演示 / 播放窗口，按键会发送到当前前台窗口。\n如果按了没有反应：\n· 先点一下电脑上的演示窗口，再点手机上的按钮；\n· 确认电脑端插件已更新到 v0.2.0 或更高版本；\n· 确认手机与电脑保持连接（顶部显示已连接）。"), 20);
    }

    /** 大号翻页玻璃卡片：上一页 / 下一页。 */
    private LinearLayout flipPad(int iconRes, String title, String sub, boolean primary, Runnable action) {
        LinearLayout pad = Ui.vertical(this);
        pad.setGravity(Gravity.CENTER);
        pad.setPadding(dp(10), dp(22), dp(10), dp(22));
        pad.setMinimumHeight(dp(132));
        int top = primary ? (Ui.blend(Ui.ACCENT, 0xFF0A1726, 0.45f) | 0xFF000000) : (Ui.blend(Ui.CARD_SOLID, Ui.ACCENT, 0.16f) | 0xFF000000);
        int bottom = primary ? (Ui.blend(Ui.ACCENT, 0xFF0A1726, 0.68f) | 0xFF000000) : (Ui.CARD_SOLID | 0xFF000000);
        GradientDrawable bg = Ui.gradient(this, new int[]{top, bottom}, GradientDrawable.Orientation.TL_BR, 26f);
        bg.setStroke(dp(1), primary ? (Ui.blend(Ui.ACCENT, 0xFFFFFFFF, 0.35f) | 0xFF000000) : Ui.HAIRLINE);
        pad.setBackground(bg);
        ImageView icon = new ImageView(this);
        icon.setImageResource(iconRes);
        icon.setColorFilter(primary ? 0xFFEFFFFB : Ui.ACCENT);
        pad.addView(icon, new LinearLayout.LayoutParams(dp(34), dp(34)));
        TextView t = Ui.label(this, title, 20f, primary ? 0xFFEFFFFB : Ui.TEXT, true);
        t.setGravity(Gravity.CENTER);
        pad.addView(t, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(8)));
        TextView s = Ui.label(this, sub, 12f, primary ? 0xFFB8F5EF : Ui.MUTED, false);
        s.setGravity(Gravity.CENTER);
        pad.addView(s, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(4)));
        pad.setClickable(true);
        pad.setFocusable(true);
        pad.setContentDescription(title);
        pad.setOnClickListener(v -> action.run());
        ElasticTouch.attach(pad, 0.94f, 22f, 16f);
        return pad;
    }

    /** 小号演示控制卡片：全屏 / 退出 / 播放。 */
    private LinearLayout flipSmallPad(int iconRes, String title, String sub, Runnable action) {
        LinearLayout pad = Ui.vertical(this);
        pad.setGravity(Gravity.CENTER);
        pad.setPadding(dp(6), dp(14), dp(6), dp(14));
        pad.setMinimumHeight(dp(86));
        GradientDrawable bg = Ui.gradient(this, new int[]{Ui.blend(Ui.CARD_SOLID, Ui.ACCENT, 0.12f) | 0xFF000000, Ui.CARD_SOLID | 0xFF000000}, GradientDrawable.Orientation.TL_BR, 22f);
        bg.setStroke(dp(1), Ui.HAIRLINE);
        pad.setBackground(bg);
        ImageView icon = new ImageView(this);
        icon.setImageResource(iconRes);
        icon.setColorFilter(Ui.ACCENT);
        pad.addView(icon, new LinearLayout.LayoutParams(dp(24), dp(24)));
        TextView t = Ui.label(this, title, 14f, Ui.TEXT, true);
        t.setGravity(Gravity.CENTER);
        pad.addView(t, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(6)));
        TextView s = Ui.label(this, sub, 11f, Ui.MUTED, false);
        s.setGravity(Gravity.CENTER);
        pad.addView(s, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(2)));
        pad.setClickable(true);
        pad.setFocusable(true);
        pad.setContentDescription(title);
        pad.setOnClickListener(v -> action.run());
        ElasticTouch.attach(pad, 0.94f, 18f, 14f);
        return pad;
    }

    /** 通过 BLE 发送翻页按键给电脑插件（与手表端 flip_page 命令一致）。 */
    private void flipAction(String action) {
        if (!session.isReady()) {
            vibrateFlip(false);
            return;
        }
        try {
            JSONObject args = new JSONObject();
            args.put("action", action);
            boolean sent = session.request("flip_page", args, (ok, msg, state) -> vibrateFlip(ok));
            if (!sent) vibrateFlip(false);
        } catch (Exception e) {
            vibrateFlip(false);
        }
    }

    /** 翻页笔触觉反馈：发送成功短震一下，失败用双短震提示；不弹 Toast 打扰演示。 */
    private void vibrateFlip(boolean ok) {
        try {
            Vibrator v;
            if (Build.VERSION.SDK_INT >= 31) {
                VibratorManager vm = (VibratorManager) getSystemService(VIBRATOR_MANAGER_SERVICE);
                v = vm == null ? null : vm.getDefaultVibrator();
            } else {
                v = (Vibrator) getSystemService(VIBRATOR_SERVICE);
            }
            if (v == null || !v.hasVibrator()) return;
            if (ok) {
                v.vibrate(VibrationEffect.createOneShot(18L, 160));
            } else {
                v.vibrate(VibrationEffect.createWaveform(new long[]{0L, 40L, 60L, 40L}, -1));
            }
        } catch (Exception ignored) { }
    }

    // ── 通知页 / 课程上岛 / 铃声提醒 ───────────────────────────

    private LinearLayout notifyCard() {
        LinearLayout card = Ui.vertical(this);
        card.setPadding(dp(18), dp(16), dp(18), dp(16));
        card.setBackground(Ui.shapeStroke(this, Ui.CARD_SOLID, 22f, Ui.HAIRLINE, 1f));
        return card;
    }

    private LinearLayout notifySwitchRow(String title, String sub, boolean checked, String desc, java.util.function.Consumer<Boolean> onChanged) {
        LinearLayout row = Ui.horizontal(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout col = Ui.vertical(this);
        col.addView(Ui.label(this, title, 15f, Ui.TEXT, true));
        TextView subTv = Ui.label(this, sub, 12f, Ui.MUTED, false);
        subTv.setLineSpacing(0, 1.15f);
        col.addView(subTv, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(5)));
        row.addView(col, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT, 0));
        Switch sw = new Switch(this);
        styleSwitch(sw);
        sw.setChecked(checked);
        sw.setContentDescription(desc);
        sw.setOnCheckedChangeListener((buttonView, isChecked) -> onChanged.accept(isChecked));
        row.addView(sw);
        row.setOnClickListener(v -> sw.setChecked(!sw.isChecked()));
        return row;
    }

    private void buildNotify() {
        addHeader("NOTIFY", "通知", "课程上岛与预备铃 / 上课铃 / 下课铃提醒");

        boolean notifEnabled = true;
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            notifEnabled = nm != null && nm.areNotificationsEnabled();
        } catch (Exception ignored) { }
        if (!notifEnabled) {
            add(infoCard("系统通知未开启", "「课程上岛」在应用内仍会显示；要在通知栏 / 锁屏收到铃声提醒，请允许本应用发送通知。"), 16);
            add(buttonPrimary("去开启通知权限", () -> {
                try {
                    startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
                } catch (Exception e) {
                    toast("无法打开通知设置：" + e.getClass().getSimpleName());
                }
            }), 10);
        }

        // 1) 课程上岛
        addSectionTitle("课程上岛");
        LinearLayout islandCard = notifyCard();
        ScheduleState st = session.state;
        ScheduleState.Entry focus = null;
        boolean current = false;
        if (st != null && st.entries != null) {
            for (ScheduleState.Entry e : st.entries) {
                if (e.isCurrent()) { focus = e; current = true; break; }
            }
            if (focus == null) {
                for (ScheduleState.Entry e : st.entries) {
                    if (e.isNext()) { focus = e; break; }
                }
            }
        }
        int accent = focus != null ? Ui.safeColor(focus.color, Ui.ACCENT) : Ui.ACCENT;
        LinearLayout preview = Ui.horizontal(this);
        preview.setGravity(Gravity.CENTER_VERTICAL);
        preview.setPadding(dp(12), dp(10), dp(14), dp(10));
        GradientDrawable pbg = Ui.gradient(this, new int[]{Ui.blend(Ui.CARD_SOLID, accent, 0.40f) | 0xFF000000, Ui.blend(Ui.CARD_SOLID, accent, 0.12f) | 0xFF000000}, GradientDrawable.Orientation.TL_BR, 26f);
        pbg.setStroke(dp(1), Ui.blend(accent, 0xFFFFFFFF, 0.25f) | 0xFF000000);
        preview.setBackground(pbg);
        ImageView bell = new ImageView(this);
        bell.setImageResource(R.drawable.ic_island_bell);
        bell.setColorFilter(accent);
        preview.addView(bell, new LinearLayout.LayoutParams(dp(24), dp(24)));
        LinearLayout pcol = Ui.vertical(this);
        pcol.setPadding(dp(10), 0, 0, 0);
        String ptitle;
        String psub;
        if (focus != null) {
            ptitle = (current ? "正在上课 · " : "下一节 · ") + focus.name;
            psub = "第 " + st.entryOrdinal(focus.id) + " 节 · " + focus.start + " – " + focus.end + (focus.location == null || focus.location.isEmpty() ? "" : " · " + focus.location);
        } else {
            ptitle = "课程上岛";
            psub = "预备铃 / 上课铃 / 下课铃提醒会在这里弹出";
        }
        TextView pTitle = Ui.label(this, ptitle, 15f, Ui.TEXT, true);
        pTitle.setSingleLine(true);
        pTitle.setEllipsize(TextUtils.TruncateAt.END);
        pcol.addView(pTitle, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0));
        TextView pSub = Ui.label(this, psub, 12f, Ui.MUTED, false);
        pSub.setSingleLine(true);
        pSub.setEllipsize(TextUtils.TruncateAt.END);
        pcol.addView(pSub, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(4)));
        preview.addView(pcol, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT, 0));
        islandCard.addView(preview);
        islandCard.addView(Ui.label(this, "系统上岛：通过 Android 16（API 36）标准 Live Updates 接口发送常驻实时更新通知（promoted ongoing + 状态栏关键文本 + 课程进度），Android 16 及以上由系统在状态栏胶囊 / 生动岛中呈现；部分厂商叫「流体云 / 原子岛 / 实时通知」，可在系统设置中为本应用开启。低于 Android 16 的系统会自动降级为普通持续通知。", 12f, Ui.MUTED, false), Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(10)));
        String liveStatus = reminder == null ? "" : reminder.liveUpdateStatus();
        if (!liveStatus.isEmpty()) {
            TextView liveTv = Ui.label(this, "● " + liveStatus, 12f, Ui.ACCENT, true);
            liveTv.setLineSpacing(0, 1.18f);
            islandCard.addView(liveTv, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(8)));
        }
        islandCard.addView(Ui.label(this, "应用内上岛：到提醒时间会在屏幕顶部弹出课程胶囊，显示课程名、节次、时段与提醒类型；切换当前/下一节课程时也会短暂提示。", 12f, Ui.MUTED, false), Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(8)));
        addPreferenceDivider(islandCard, 12, 10);
        islandCard.addView(notifySwitchRow("启用课程上岛", "在应用顶部以灵动岛样式显示课程与铃声提醒", prefs.isIslandEnabled(), "启用课程上岛", enabled -> {
            prefs.setIslandEnabled(enabled);
            toast(enabled ? "课程上岛已开启" : "课程上岛已关闭");
            if (page == PAGE_NOTIFY) render(false);
        }));
        add(islandCard, 10);

        LinearLayout actionRow = Ui.horizontal(this);
        TextView previewBtn = buttonOutline("预览课程上岛", Ui.ACCENT, () -> {
            if (reminder == null) reminder = CourseReminder.get(this);
            if (!prefs.isIslandEnabled()) { prefs.setIslandEnabled(true); render(false); }
            reminder.previewIsland();
        });
        TextView testBtn = buttonOutline("发送测试铃声", Ui.ACCENT, () -> {
            if (reminder == null) reminder = CourseReminder.get(this);
            reminder.sendTestBell();
        });
        LinearLayout.LayoutParams al1 = Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT, 0);
        al1.rightMargin = dp(5);
        LinearLayout.LayoutParams al2 = Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT, 0);
        al2.leftMargin = dp(5);
        actionRow.addView(previewBtn, al1);
        actionRow.addView(testBtn, al2);
        add(actionRow, 12);

        if (reminder == null) reminder = CourseReminder.get(this);
        LinearLayout liveActionRow = Ui.horizontal(this);
        TextView testLiveBtn = buttonOutline("发送系统实时更新测试", Ui.ACCENT, () -> {
            boolean ok = reminder.sendTestLiveUpdate();
            toast(ok ? "已发送系统实时更新，约 30 秒内有效；若系统允许提升，会显示在状态栏胶囊 / 灵动岛" : "发送失败：请先允许本应用通知权限");
        });
        LinearLayout.LayoutParams ll1 = Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT, 0);
        ll1.rightMargin = dp(5);
        liveActionRow.addView(testLiveBtn, ll1);
        if (Build.VERSION.SDK_INT >= 36) {
            Intent promo = reminder.promotionSettingsIntent();
            if (promo.resolveActivity(getPackageManager()) != null) {
                TextView promoBtn = buttonOutline("实时更新（上岛）设置", Ui.ACCENT, () -> {
                    try { startActivity(promo); } catch (Exception e) { toast("无法打开实时更新设置：" + e.getClass().getSimpleName()); }
                });
                LinearLayout.LayoutParams ll2 = Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT, 0);
                ll2.leftMargin = dp(5);
                liveActionRow.addView(promoBtn, ll2);
            }
        }
        add(liveActionRow, 10);
        addText("「发送系统实时更新测试」使用与课程上岛相同的实时更新通道，显示约 30 秒（第 3 节 · 语文 · 45%）。若它出现在状态栏胶囊 / 灵动岛，说明系统实时更新已打通；若只是普通通知，请查看上方诊断文字与系统设置。", 11.5f, Ui.MUTED, false, 6);

        // 2) 铃声提醒
        addSectionTitle("铃声提醒");
        LinearLayout bellCard = notifyCard();
        bellCard.addView(notifySwitchRow("预备铃", "上课前 " + prefs.getPrepMinutes() + " 分钟提醒", prefs.isPrepBellEnabled(), "预备铃", enabled -> {
            prefs.setPrepBellEnabled(enabled);
            toast(enabled ? "预备铃已开启" : "预备铃已关闭");
            if (page == PAGE_NOTIFY) render(false);
        }));
        LinearLayout prepRow = Ui.horizontal(this);
        prepRow.setGravity(Gravity.CENTER_VERTICAL);
        View sp = new View(this);
        prepRow.addView(sp, new LinearLayout.LayoutParams(dp(2), dp(2)));
        prepRow.addView(Ui.label(this, "提前", 12.5f, Ui.MUTED, false), Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0));
        int[] options = {5, 10, 15};
        for (int m : options) {
            boolean sel = prefs.getPrepMinutes() == m;
            TextView chip = Ui.label(this, m + " 分钟", 12.5f, sel ? Ui.ON_ACCENT : Ui.TEXT, sel);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(10), dp(6), dp(10), dp(6));
            chip.setBackground(sel ? Ui.shape(this, Ui.ACCENT, 14f) : Ui.shape(this, Ui.CARD_SOFT, 14f));
            chip.setContentDescription("预备铃提前" + m + "分钟");
            chip.setOnClickListener(v -> {
                prefs.setPrepMinutes(m);
                if (!prefs.isPrepBellEnabled()) prefs.setPrepBellEnabled(true);
                toast("预备铃提前 " + m + " 分钟");
                if (page == PAGE_NOTIFY) render(false);
                if (reminder != null) reminder.checkNow();
            });
            LinearLayout.LayoutParams clp = Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0);
            clp.leftMargin = dp(8);
            prepRow.addView(chip, clp);
        }
        bellCard.addView(prepRow, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(10)));
        addPreferenceDivider(bellCard, 12, 10);
        bellCard.addView(notifySwitchRow("上课铃", "到上课时间提醒 · 显示课程名与时段", prefs.isStartBellEnabled(), "上课铃", enabled -> {
            prefs.setStartBellEnabled(enabled);
            toast(enabled ? "上课铃已开启" : "上课铃已关闭");
            if (page == PAGE_NOTIFY) render(false);
        }));
        addPreferenceDivider(bellCard, 12, 10);
        bellCard.addView(notifySwitchRow("下课铃", "到下课时间提醒 · 课间休息一下", prefs.isEndBellEnabled(), "下课铃", enabled -> {
            prefs.setEndBellEnabled(enabled);
            toast(enabled ? "下课铃已开启" : "下课铃已关闭");
            if (page == PAGE_NOTIFY) render(false);
        }));
        add(bellCard, 10);

        // 3) 提醒记录
        addSectionTitle("提醒记录");
        LinearLayout logCard = notifyCard();
        List<CourseReminder.Reminder> recent = reminder == null ? new ArrayList<>() : reminder.recent();
        if (recent.isEmpty()) {
            logCard.addView(Ui.label(this, "暂无提醒记录。到预备铃 / 上课铃 / 下课铃时会在这里留下记录；也可以点上方「预览课程上岛」或「发送测试铃声」试试效果。", 12.5f, Ui.MUTED, false));
        } else {
            int count = Math.min(10, recent.size());
            for (int i = 0; i < count; i++) {
                CourseReminder.Reminder r = recent.get(i);
                if (i > 0) addPreferenceDivider(logCard, 10, 10);
                LinearLayout row = Ui.horizontal(this);
                String hm = new java.text.SimpleDateFormat("HH:mm", java.util.Locale.CHINA).format(new java.util.Date(r.time));
                TextView timeTv = Ui.label(this, hm, 13f, Ui.ACCENT, true);
                row.addView(timeTv, Ui.lp(dp(46), ViewGroup.LayoutParams.WRAP_CONTENT, 0));
                LinearLayout col = Ui.vertical(this);
                TextView t = Ui.label(this, r.title == null || r.title.isEmpty() ? "课程提醒" : r.title, 14.5f, Ui.TEXT, true);
                t.setSingleLine(true);
                t.setEllipsize(TextUtils.TruncateAt.END);
                col.addView(t);
                TextView subT = Ui.label(this, r.text == null ? "" : r.text, 12f, Ui.MUTED, false);
                subT.setLineSpacing(0, 1.15f);
                col.addView(subT, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(4)));
                row.addView(col, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT, 0));
                logCard.addView(row);
            }
        }
        add(logCard, 10);

        add(infoCard("提醒说明", "· 提醒基于电脑同步来的今日课表与手机设备时间计算；离线旧快照不会误触发。\n· 预备铃 / 上课铃 / 下课铃使用系统默认通知提示音；请保持应用或后台服务运行，必要时在系统设置中关闭本应用的电池优化限制。\n· 课程上岛同时使用：Android 16 标准 Live Updates 常驻实时更新通知（由系统呈现到状态栏胶囊 / 系统灵动岛）+ 应用内顶部灵动岛样式浮层；旧版系统自动降级为持续通知。"), 18);
    }

    /** 顶部灵动岛样式的课程 / 铃声提醒胶囊。 */
    private void showCourseIsland(CourseReminder.Reminder r) {
        if (root == null || r == null) return;
        islandHandler.removeCallbacksAndMessages(null);
        if (islandView != null) {
            root.removeView(islandView);
            islandView = null;
        }
        int accent = r.accent != 0 ? r.accent : Ui.ACCENT;
        LinearLayout pill = Ui.horizontal(this);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(9), dp(9), dp(14), dp(9));
        GradientDrawable bg = Ui.gradient(this, new int[]{Ui.blend(0xFF101826, accent, 0.46f) | 0xFF000000, Ui.blend(0xFF0A0F18, accent, 0.16f) | 0xFF000000}, GradientDrawable.Orientation.TL_BR, 30f);
        bg.setStroke(dp(1), Ui.blend(accent, 0xFFFFFFFF, 0.28f) | 0xFF000000);
        pill.setBackground(bg);
        pill.setElevation(dp(12));

        FrameLayout iconWrap = new FrameLayout(this);
        iconWrap.setBackground(Ui.shape(this, accent, 20f));
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_island_bell);
        icon.setColorFilter(0xFF0D1726);
        iconWrap.addView(icon, new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER));
        pill.addView(iconWrap, new LinearLayout.LayoutParams(dp(40), dp(40)));

        LinearLayout col = Ui.vertical(this);
        col.setPadding(dp(10), 0, 0, 0);
        TextView title = Ui.label(this, r.title == null || r.title.isEmpty() ? "课程提醒" : r.title, 14.5f, Ui.TEXT, true);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setMaxWidth(dp(210));
        TextView sub = Ui.label(this, r.text == null ? "" : r.text, 12f, Ui.MUTED, false);
        sub.setSingleLine(true);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        sub.setMaxWidth(dp(210));
        col.addView(title);
        col.addView(sub, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(3)));
        pill.addView(col, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT, 0));

        if (r.tag != null && !r.tag.isEmpty()) {
            TextView tag = Ui.label(this, r.tag, 10.5f, accent, true);
            tag.setPadding(dp(7), dp(3), dp(7), dp(3));
            tag.setBackground(Ui.shape(this, Ui.blend(Ui.CARD_SOLID, accent, 0.24f) | 0xFF000000, 10f));
            LinearLayout.LayoutParams tlp = Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0);
            tlp.leftMargin = dp(8);
            pill.addView(tag, tlp);
        }

        pill.setClickable(true);
        pill.setFocusable(true);
        pill.setContentDescription(r.title == null ? "课程提醒" : r.title);
        pill.setOnClickListener(v -> {
            hideCourseIsland();
            openPage((CourseReminder.TYPE_PREP.equals(r.type) || CourseReminder.TYPE_START.equals(r.type) || CourseReminder.TYPE_END.equals(r.type)) ? PAGE_HOME : PAGE_NOTIFY, true);
        });
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        lp.topMargin = dp(10);
        lp.leftMargin = dp(10);
        lp.rightMargin = dp(10);
        root.addView(pill, lp);
        islandView = pill;
        pill.setAlpha(0f);
        pill.setTranslationY(-dp(72));
        pill.setScaleX(0.86f);
        pill.setScaleY(0.86f);
        pill.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f).setDuration(480).setInterpolator(new OvershootInterpolator(1.8f)).start();
        islandHideTask = this::hideCourseIsland;
        islandHandler.postDelayed(islandHideTask, "island".equals(r.type) ? 3600L : 4800L);
    }

    private void hideCourseIsland() {
        if (islandView == null) return;
        islandHandler.removeCallbacksAndMessages(null);
        final View v = islandView;
        islandView = null;
        v.animate().alpha(0f).translationY(-dp(48)).scaleX(0.9f).scaleY(0.9f).setDuration(240).withEndAction(() -> {
            if (root != null) root.removeView(v);
        }).start();
    }

    /** 同步到新的今日课表 / 当前-下一节切换时，自动在顶部短暂展示一次课程上岛。 */
    private void maybeShowCourseIslandOnChange() {
        if (prefs == null || !prefs.isOnboardingDone() || !prefs.isIslandEnabled()) return;
        ScheduleState st = session.state;
        if (st == null || st.date == null || st.date.isEmpty()) return;
        if (!st.date.equals(java.time.LocalDate.now().toString())) return;
        ScheduleState.Entry focus = null;
        boolean current = false;
        for (ScheduleState.Entry e : st.entries) {
            if (e.isCurrent()) { focus = e; current = true; break; }
        }
        if (focus == null) {
            for (ScheduleState.Entry e : st.entries) {
                if (e.isNext()) { focus = e; break; }
            }
        }
        if (focus == null) return;
        String key = st.date + "|" + focus.id + "|" + (current ? "cur" : "next");
        if (key.equals(lastIslandKey)) return;
        lastIslandKey = key;
        CourseReminder.Reminder r = new CourseReminder.Reminder();
        r.type = "island";
        r.tag = current ? "上课中" : "下一节";
        r.course = focus.name == null ? "" : focus.name;
        r.title = (current ? "正在上课 · " : "下一节 · ") + r.course;
        r.text = "第 " + st.entryOrdinal(focus.id) + " 节 · " + focus.start + " – " + focus.end + (focus.location == null || focus.location.isEmpty() ? "" : " · " + focus.location);
        r.accent = Ui.safeColor(focus.color, Ui.ACCENT);
        showCourseIsland(r);
    }
}