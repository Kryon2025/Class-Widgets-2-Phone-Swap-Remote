package com.kryon.cw2phone;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.provider.Settings;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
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
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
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
    private static final int PAGE_HOME = 0, PAGE_SWAP = 1, PAGE_RESCHEDULE = 2, PAGE_CONNECT = 3, PAGE_ABOUT = 4;
    private static final int REQ_PERMISSIONS = 1001;
    private static final String UPDATE_REPO = "Kryon2025/Class-Widgets-2-Phone-Swap-Remote";
    private static final String PROJECT_URL = "https://github.com/Kryon2025/Class-Widgets-2-Phone-Swap-Remote";
    private static final String UPDATE_API = "https://api.github.com/repos/Kryon2025/Class-Widgets-2-Phone-Swap-Remote/releases?per_page=30";

    private PhoneSession session;
    private FrameLayout root;
    private ScrollView scroll;
    private LinearLayout content;
    private LiquidGlassTabBar tabBar;
    private int page = PAGE_HOME;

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
        try {
            android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            if (pi.versionName != null) appVersion = pi.versionName;
            versionCode = pi.versionCode;
        } catch (Exception ignored) { }
        updateChannel = session.getUpdateChannel(appVersion);
        updateDownloader = new UpdateDownloader(this);
        buildRoot();
        session.register(this);
        ensurePermissionsAndService();
        render(true);
    }

    @Override
    protected void onResume() {
        super.onResume();
        session.register(this);
        if (session.isReady()) session.requestState(null);
        render(false);
    }

    @Override
    protected void onPause() {
        super.onPause();
        session.unregister(this);
    }

    @Override
    protected void onDestroy() {
        if (updateDownloader != null) updateDownloader.cancel();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (page != PAGE_HOME) {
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
        render(false);
    }

    @Override
    public void onStateChanged() {
        pruneSelections();
        render(false);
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
            render(false);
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
        if (tabBar != null) tabBar.setSelectedIndex(target);
        render(true);
        if (target == PAGE_ABOUT && "idle".equals(updateState)) checkForUpdates();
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
        content.removeAllViews();
        try {
            switch (page) {
                case PAGE_SWAP: buildSwap(); break;
                case PAGE_RESCHEDULE: buildReschedule(); break;
                case PAGE_CONNECT: buildConnect(); break;
                case PAGE_ABOUT: buildAbout(); break;
                default: buildHome(); break;
            }
        } catch (Exception e) {
            content.removeAllViews();
            addText("界面渲染出错：" + e, 13f, Ui.DANGER, false, 30);
        }
        scroll.post(() -> scroll.scrollTo(0, resetScroll ? 0 : keep));
    }

    private void buildRoot() {
        root = new FrameLayout(this);
        // 纯色背景（#070B12），不再绘制极光/点阵/光环
        root.setBackgroundColor(Ui.BG_TOP);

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
        List<LiquidGlassTabBar.TabItem> items = new ArrayList<>();
        items.add(new LiquidGlassTabBar.TabItem("课表", getDrawable(R.drawable.ic_tab_schedule)));
        items.add(new LiquidGlassTabBar.TabItem("换课", getDrawable(R.drawable.ic_tab_swap)));
        items.add(new LiquidGlassTabBar.TabItem("调休", getDrawable(R.drawable.ic_tab_adjust)));
        items.add(new LiquidGlassTabBar.TabItem("连接", getDrawable(R.drawable.ic_tab_link)));
        items.add(new LiquidGlassTabBar.TabItem("关于", getDrawable(R.drawable.ic_tab_about)));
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

        // 右下角手机图案：圆形液态玻璃按钮，点一下进入「连接」页
        LiquidGlassFab phoneFab = new LiquidGlassFab(this);
        phoneFab.setIconResource(R.drawable.ic_phone);
        phoneFab.setIconTint(Ui.ACCENT);
        phoneFab.setEnableDynamicBackground(true);
        phoneFab.setPressScale(0.88f);
        phoneFab.setOnClickListener(v -> openPage(PAGE_CONNECT, true));
        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(Ui.dp(this, 56), Ui.dp(this, 56), Gravity.BOTTOM | Gravity.END);
        plp.rightMargin = Ui.dp(this, 20);
        plp.bottomMargin = Ui.dp(this, 100);
        root.addView(phoneFab, plp);

        setContentView(root);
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

    private LiquidGlassButton buttonPrimary(String text, Runnable action) {
        // 开源液态玻璃胶囊按钮：折射背景，带按压缩放 / 拖动弹性
        LiquidGlassButton b = new LiquidGlassButton(this);
        b.setText(text);
        b.setTextSize(16f);
        b.setTextColor(0xFFEFFFFB);
        b.setGlassTint(0x663DD9C8);
        b.setEnableDynamicBackground(true);
        b.setCornerRadius(Ui.px(this, 28f));
        b.setOnClickListener(v -> action.run());
        return b;
    }

    private TextView buttonOutline(String text, int color, Runnable action) {
        TextView b = Ui.label(this, text, 15f, color, true);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(18), dp(13), dp(18), dp(13));
        b.setBackground(Ui.shapeStroke(this, 0, 26f, color, 1.3f));
        b.setClickable(true);
        b.setOnClickListener(v -> action.run());
        return b;
    }

    private TextView actionButton(String text, boolean enabled, Runnable action) {
        TextView b = Ui.label(this, text, 15.5f, enabled ? Ui.ON_ACCENT : Ui.MUTED, true);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(18), dp(14), dp(18), dp(14));
        b.setBackground(Ui.shape(this, enabled ? Ui.ACCENT : Ui.CARD_SOFT, 28f));
        b.setAlpha(enabled ? 1f : 0.75f);
        b.setOnClickListener(v -> { if (enabled) action.run(); });
        return b;
    }

    private AlertDialog.Builder dialog() {
        return new AlertDialog.Builder(this);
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

        // 开源液态玻璃圆形按钮：按压时有液态回弹，按住拖动会弹性拉伸
        LiquidGlassFab refresh = new LiquidGlassFab(this);
        refresh.setIconResource(R.drawable.ic_refresh);
        refresh.setIconTint(Ui.ACCENT);
        refresh.setEnableDynamicBackground(true);
        refresh.setPressScale(0.88f);
        refresh.setOnClickListener(v -> doSync());
        head.addView(refresh, new LinearLayout.LayoutParams(dp(50), dp(50)));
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
            add(infoCard("还没有课表数据", "1. 在电脑上打开 Class Widgets 2，启用「手表课表 · CW2 Watch」插件并保持运行。\n2. 打开手机蓝牙与 CW2 课表，应用会自动发现并连接电脑。\n3. 首次连接后在「连接」页输入电脑插件设置里显示的 6 位配对码。"), 16);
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
        addHeader("CONNECT", "连接电脑", "蓝牙 BLE · 与 Class Widgets 2 的「手表课表」插件通信");
        boolean authed = session.authed;
        boolean subscribed = session.gattState == GattServerManager.STATE_SUBSCRIBED;
        boolean connected = session.isConnected();

        LinearLayout card = Ui.vertical(this);
        card.setPadding(dp(18), dp(17), dp(18), dp(17));
        card.setBackground(Ui.shapeStroke(this, Ui.CARD_SOLID, 22f, Ui.HAIRLINE, 1f));
        LinearLayout statusRow = Ui.horizontal(this);
        View dot = new View(this);
        int dotColor = authed ? Ui.ACCENT : (session.gattState == GattServerManager.STATE_ERROR ? Ui.DANGER : Ui.WARN);
        dot.setBackground(Ui.shape(this, dotColor, 10));
        statusRow.addView(dot, new LinearLayout.LayoutParams(dp(11), dp(11)));
        TextView statusTv = Ui.label(this, session.getStatusText(), 18f, authed ? Ui.ACCENT : Ui.TEXT, true);
        LinearLayout.LayoutParams slp = Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT, 0);
        slp.leftMargin = dp(10);
        statusRow.addView(statusTv, slp);
        card.addView(statusRow);
        String detail = "本机：" + session.deviceName + " · " + session.deviceId;
        String peer = session.getPeerName();
        if (peer != null && !peer.isEmpty()) detail += "\n电脑：" + peer;
        card.addView(Ui.label(this, detail, 12.5f, Ui.MUTED, false), Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(10)));
        if (subscribed) {
            String d2 = "MTU " + session.getMtu() + (session.hostId.isEmpty() ? "" : " · 电脑 ID " + session.hostId);
            if (!session.gattDetail.isEmpty()) d2 = session.gattDetail + " · " + d2;
            card.addView(Ui.label(this, d2, 12f, Ui.MUTED, false), Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(5)));
        } else if (!session.gattDetail.isEmpty()) {
            card.addView(Ui.label(this, session.gattDetail, 12.5f, Ui.MUTED, false), Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(5)));
        }
        String saved = "已保存的电脑配对：" + session.tokenCount() + " 台";
        if (session.tokenCount() > 0) {
            StringBuilder names = new StringBuilder();
            for (String n : session.savedHosts().values()) {
                if (names.length() > 0) names.append("、");
                names.append(n == null || n.isEmpty() ? "未命名电脑" : n);
            }
            saved += "（" + names + "）";
        }
        card.addView(Ui.label(this, saved, 12.5f, Ui.MUTED, false), Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, dp(5)));
        add(card, 18);

        if (!connectMessage.isEmpty()) add(banner("! " + connectMessage, Ui.DANGER), 12);
        if (!session.pairError.isEmpty() && session.isConnected()) add(banner("! " + session.pairError, Ui.DANGER), 12);

        LinearLayout btnRow = Ui.horizontal(this);
        TextView syncBtn = actionButton(authed ? "立即同步" : "等待连接…", authed, this::doSync);
        LinearLayout.LayoutParams b1 = Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT, 0);
        btnRow.addView(syncBtn, b1);
        TextView restartBtn = Ui.label(this, "重新启动蓝牙", 15f, Ui.TEXT, true);
        restartBtn.setGravity(Gravity.CENTER);
        restartBtn.setPadding(dp(18), dp(14), dp(18), dp(14));
        restartBtn.setBackground(Ui.shape(this, Ui.CARD_SOFT, 28f));
        restartBtn.setClickable(true);
        restartBtn.setOnClickListener(v -> { connectMessage = ""; session.restartBridge(); toast("正在重新启动蓝牙服务…"); render(false); });
        LinearLayout.LayoutParams b2 = Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT, 0);
        b2.leftMargin = dp(10);
        btnRow.addView(restartBtn, b2);
        add(btnRow, 14);

        if (connected && !authed) {
            addSectionTitle("输入配对码");
            if (!subscribed) {
                addText("电脑已连上，正在等待通知通道就绪… 可以先输入 6 位配对码，就绪后会自动发送：", 13f, Ui.WARN, false, 8);
            } else {
                addText("在电脑端 Class Widgets 2 → 设置 → 插件 → 手表课表，查看 6 位配对码：", 13f, Ui.MUTED, false, 8);
            }
            EditText edit = new EditText(this);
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
            boolean busy = session.pairing || session.pairPending;
            add(actionButton(busy ? "正在配对…" : "配对这台电脑", !busy, () -> { submitPair(); }), 12);
        } else if (authed) {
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
        } else {
            add(infoCard("等待电脑连接", "1. 电脑蓝牙已打开，Class Widgets 2 正在运行，并且「手表课表 · CW2 Watch」插件已启用。\n2. 手机蓝牙已打开，并允许本应用使用「附近的设备」。\n3. 连上后这里会出现 6 位配对码输入框，输入电脑端设置里显示的配对码即可。"), 16);
            if (session.gattState == GattServerManager.STATE_ERROR) {
                add(buttonOutline("重试蓝牙", Ui.ACCENT, () -> { connectMessage = ""; session.restartBridge(); toast("正在重新启动蓝牙服务…"); render(false); }), 14);
            }
        }

        addText("提示：电脑同一时刻只会连接一台设备。手机端「CW2 课表」与手表端 CW2Watch 共用同一个插件和 BLE 协议；电脑插件设置里新增了「优先连接手机」开关（默认开启），切换后电脑会自动重连偏好设备。", 12f, Ui.DIM, false, 22);
    }

    private void submitPair() {
        String code = pairText == null ? "" : pairText.trim();
        if (code.length() != 6) {
            connectMessage = "请输入 6 位配对码";
            render(false);
            return;
        }
        connectMessage = "";
        session.pair(code);
        render(false);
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
        addChangelogItem(cl, "v" + appVersion, "当前测试版 · 2026-12-27", new String[]{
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
        add(infoCard("CW2 课表 · 手机端", "包名 com.kryon.cw2phone · 版本 v" + appVersion + "\n作者 Kryon\n与 CW2 手表课表插件（com.kryon.cw2watch）共用同一套 BLE 协议；设备 ID 前缀 p-（手表是 w-），可在电脑插件里单独绑定。"), 10);
        add(buttonOutline("打开项目主页（GitHub）", Ui.ACCENT, () -> openExternal(PROJECT_URL)), 12);
        addText("更新检测通过 GitHub Releases 公共接口进行，不会上传任何个人数据。发布 Release（附件包含 CW2Phone*.apk）后，这里会提示新版本；点击下载后应用会从中国镜像站（自动回退 GitHub 直连）把安装包下载到应用私有目录并在应用内校验，然后调起系统安装器。", 12f, Ui.DIM, false, 18);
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
}