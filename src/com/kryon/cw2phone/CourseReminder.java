package com.kryon.cw2phone;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

import androidx.core.app.NotificationCompat;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 手机端课程提醒：预备铃（上课前 N 分钟）、上课铃、下课铃。
 * 由电脑同步来的今日课表 + 手机设备时间计算触发点；到点后：
 *   1) 发送系统高优先级通知（铃声音量 / 锁屏可见 / 点击打开通知页）；
 *   2) 若开启「课程上岛」，通知当前 Activity 在应用内顶部弹出灵动岛式课程提醒。
 * 同时维护一条 Android 16 Live Updates 常驻实时更新通知（课程上岛），按 DSH Go 的做法：
 * 平台 Notification.Builder + android.requestPromotedOngoing=true + ProgressStyle + setShortCriticalText，
 * 并在 AndroidManifest 声明 POST_PROMOTED_NOTIFICATIONS。
 * 提醒在每个「日期 + 课程 + 类型」只触发一次，已触发记录持久化，重启不会重复响铃。
 */
public final class CourseReminder {
    public static final String CHANNEL_ID = "cw2_class_reminders";
    /** 课程上岛常驻实时更新通知（Android 16 Live Updates / 各厂商流体云、灵动岛可提升显示）。 */
    public static final String CHANNEL_LIVE_ID = "cw2_class_live";
    public static final int LIVE_NOTIFICATION_ID = 4200;
    public static final String TYPE_PREP = "prep";
    public static final String TYPE_START = "start";
    public static final String TYPE_END = "end";

    public interface Listener {
        /** 主线程回调。island=true 时界面应展示课程上岛动画。 */
        void onReminder(Reminder r, boolean island);
    }

    public static final class Reminder {
        public String type = "";
        public String title = "";
        public String text = "";
        public String course = "";
        public String tag = "";
        public int accent = Ui.ACCENT;
        public long time = System.currentTimeMillis();

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("type", type); o.put("title", title); o.put("text", text); o.put("course", course);
                o.put("tag", tag); o.put("accent", accent); o.put("time", time);
            } catch (Exception ignored) { }
            return o;
        }

        public static Reminder fromJson(JSONObject o) {
            Reminder r = new Reminder();
            r.type = o.optString("type", ""); r.title = o.optString("title", ""); r.text = o.optString("text", "");
            r.course = o.optString("course", ""); r.tag = o.optString("tag", ""); r.accent = o.optInt("accent", Ui.ACCENT);
            r.time = o.optLong("time", 0L);
            return r;
        }
    }

    private static final String STATE_PREFS = "cw2phone_reminder_state";
    private static final long TICK_MS = 15000L;
    private static final int WINDOW_SECONDS = 120;
    private static CourseReminder instance;

    private final Context ctx;
    private final PhonePrefs prefs;
    private final SharedPreferences stateSp;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<Reminder> recent = new ArrayList<>();
    private Listener listener;
    private boolean started = false;
    private int notifyId = 4100;
    private String liveKey = "";
    private long liveTestUntil = 0L;
    /** 最近一次构建的实时更新是否满足系统可提升特征：-1 未知 / 0 否 / 1 是。 */
    private volatile int lastPromotable = -1;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            try { check(); } catch (Exception ignored) { }
            if (started) main.postDelayed(this, TICK_MS);
        }
    };

    private CourseReminder(Context context) {
        this.ctx = context.getApplicationContext();
        this.prefs = new PhonePrefs(this.ctx);
        this.stateSp = this.ctx.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE);
        loadRecent();
        ensureChannel();
    }

    public static synchronized CourseReminder get(Context context) {
        if (instance == null) instance = new CourseReminder(context);
        return instance;
    }

    public void setListener(Listener l) { this.listener = l; }

    public void start() {
        if (started) return;
        started = true;
        main.removeCallbacks(tick);
        main.post(tick);
    }

    public void stop() {
        started = false;
        main.removeCallbacks(tick);
    }

    /** 立即检查一次（页面刷新 / 开启开关时调用）。 */
    public void checkNow() { main.removeCallbacks(tick); main.post(tick); }

    public synchronized List<Reminder> recent() { return new ArrayList<>(recent); }

    private void loadRecent() {
        recent.clear();
        try {
            JSONArray arr = new JSONArray(stateSp.getString("recent", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null) recent.add(Reminder.fromJson(o));
            }
        } catch (Exception ignored) { }
    }

    private void saveRecent() {
        try {
            JSONArray arr = new JSONArray();
            synchronized (this) {
                for (Reminder r : recent) arr.put(r.toJson());
            }
            stateSp.edit().putString("recent", arr.toString()).apply();
        } catch (Exception ignored) { }
    }

    private void addRecent(Reminder r) {
        synchronized (this) {
            recent.add(0, r);
            while (recent.size() > 30) recent.remove(recent.size() - 1);
        }
        saveRecent();
    }

    private Set<String> firedKeys() {
        Set<String> stored = stateSp.getStringSet("fired", null);
        return stored == null ? new HashSet<>() : new HashSet<>(stored);
    }

    private void saveFiredKeys(Set<String> keys) {
        stateSp.edit().putStringSet("fired", new HashSet<>(keys)).apply();
    }

    private void ensureChannel() {
        try {
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel existing = nm.getNotificationChannel(CHANNEL_ID);
                if (existing == null) {
                    NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "课程提醒（预备铃 / 上课铃 / 下课铃）", NotificationManager.IMPORTANCE_HIGH);
                    ch.setDescription("根据今日课表在预备铃、上课铃、下课铃时提醒");
                    ch.enableVibration(true);
                    ch.setShowBadge(true);
                    ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
                    nm.createNotificationChannel(ch);
                }
                if (nm.getNotificationChannel(CHANNEL_LIVE_ID) == null) {
                    NotificationChannel live = new NotificationChannel(CHANNEL_LIVE_ID, "课程上岛（课程实时动态）", NotificationManager.IMPORTANCE_DEFAULT);
                    live.setDescription("以 Android 16 Live Updates 标准接口在状态栏 / 系统灵动岛显示当前或下一节课程");
                    live.setSound(null, null);
                    live.enableVibration(false);
                    live.setShowBadge(false);
                    live.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
                    nm.createNotificationChannel(live);
                }
            }
        } catch (Exception ignored) { }
    }

    /** 给通知页显示的「系统实时更新（Live Updates）」可用性说明与排查文案。 */
    public String liveUpdateStatus() {
        try {
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return "无法访问系统通知服务";
            if (!nm.areNotificationsEnabled()) return "系统已关闭本应用的通知权限：请先在系统设置中允许通知";
            if (Build.VERSION.SDK_INT >= 36) {
                boolean declared = false;
                try {
                    android.content.pm.PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), PackageManager.GET_PERMISSIONS);
                    if (pi.requestedPermissions != null) {
                        for (String p : pi.requestedPermissions) {
                            if ("android.permission.POST_PROMOTED_NOTIFICATIONS".equals(p)) { declared = true; break; }
                        }
                    }
                } catch (Exception ignored) { }
                boolean can = false;
                try { can = nm.canPostPromotedNotifications(); } catch (Exception ignored) { }
                NotificationChannel live = nm.getNotificationChannel(CHANNEL_LIVE_ID);
                int imp = live == null ? NotificationManager.IMPORTANCE_DEFAULT : live.getImportance();
                if (!declared) return "诊断：Android 16 已安装，但应用清单缺少 POST_PROMOTED_NOTIFICATIONS 权限声明，系统不会提升实时更新";
                if (imp <= NotificationManager.IMPORTANCE_MIN) return "诊断：课程实时更新通道已被系统设为最低/静音，最低重要级别不会被提升到灵动岛；请在系统通知设置中调高本应用通知";
                if (can) return "系统实时更新（Android 16 Live Updates）已允许：课程上岛通过标准 promoted ongoing 通知（附加 android.requestPromotedOngoing=true、ProgressStyle、setShortCriticalText）提交，由系统显示在状态栏胶囊 / 灵动岛" + (lastPromotable < 0 ? "" : "；最近一次通知可提升特征：" + (lastPromotable == 1 ? "满足" : "不满足（请检查通知样式/通道）"));
                return "诊断：应用已声明权限并发送请求，但系统尚未允许本应用提升通知（canPostPromotedNotifications=false）。请点下方「实时更新（上岛）设置」在系统中允许本应用的实时活动 / 实时更新；若机型或系统版本不支持，将只显示普通持续通知";
            }
            return "当前手机系统为 Android " + Build.VERSION.SDK_INT + "，低于 Android 16（API 36）：已发送持续通知 + 应用内上岛；升级到 Android 16 后会通过系统标准 Live Updates 接口请求上岛";
        } catch (Exception e) {
            return "无法检测系统实时更新支持情况";
        }
    }

    /** Android 16 系统「实时活动 / 实时更新」授权页（QPR1+ 可用，部分厂商改名）。 */
    public Intent promotionSettingsIntent() {
        Intent i = new Intent("android.settings.APP_NOTIFICATION_PROMOTION_SETTINGS");
        i.putExtra(Settings.EXTRA_APP_PACKAGE, ctx.getPackageName());
        return i;
    }

    private void cancelLiveNotification() {
        try {
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(LIVE_NOTIFICATION_ID);
            liveKey = "";
            liveTestUntil = 0L;
        } catch (Exception ignored) { }
    }

    private PendingIntent liveOpenIntent() {
        Intent open = new Intent(ctx, MainActivity.class);
        open.putExtra("open_page", "home");
        open.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(ctx, 990, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /**
     * 按 DSH Go 的方式构建系统实时更新：
     * Android 16（API 36）走平台 Notification.Builder：
     *   - addExtras(android.requestPromotedOngoing=true)
     *   - setShortCriticalText(...)，并设置 ProgressStyle / BigTextStyle 以满足 promotable characteristics
     *   - setOngoing(true) / setOnlyAlertOnce(true)
     * 同时需在清单声明 POST_PROMOTED_NOTIFICATIONS，通道不得为 IMPORTANCE_MIN。
     * Android 16 以下自动降级为普通持续通知（NotificationCompat.BigTextStyle + setProgress）。
     */
    private Notification buildLiveNotification(String title, String text, String shortText, int accent, int progress) {
        if (Build.VERSION.SDK_INT >= 36) {
            Notification.Builder b = new Notification.Builder(ctx, CHANNEL_LIVE_ID)
                    .setSmallIcon(R.drawable.ic_stat_class)
                    .setColor(accent)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setOngoing(true)
                    .setOnlyAlertOnce(true)
                    .setShowWhen(false)
                    .setCategory(progress >= 0 ? Notification.CATEGORY_PROGRESS : Notification.CATEGORY_STATUS)
                    .setVisibility(Notification.VISIBILITY_PUBLIC)
                    .setContentIntent(liveOpenIntent());
            if (progress >= 0) {
                Notification.ProgressStyle ps = new Notification.ProgressStyle();
                ps.setProgress(Math.max(0, Math.min(100, progress)));
                b.setStyle(ps);
            } else {
                b.setStyle(new Notification.BigTextStyle().bigText(text));
            }
            b.setShortCriticalText(shortText);
            Bundle extras = new Bundle();
            extras.putBoolean("android.requestPromotedOngoing", true);
            b.addExtras(extras);
            return b.build();
        }
        NotificationCompat.Builder b = new NotificationCompat.Builder(ctx, CHANNEL_LIVE_ID)
                .setSmallIcon(R.drawable.ic_stat_class)
                .setColor(accent)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(text))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setSilent(true)
                .setCategory(NotificationCompat.CATEGORY_EVENT)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setContentIntent(liveOpenIntent());
        if (progress >= 0) b.setProgress(100, progress, false);
        return b.build();
    }

    /** 维护一条常驻「课程上岛」实时更新通知：当前/下一节课程随时间更新。 */
    private void updateLiveNotification(ScheduleState st, int nowSec) {
        try {
            if (!prefs.isIslandEnabled()) { cancelLiveNotification(); return; }
            if (System.currentTimeMillis() < liveTestUntil) return; // 测试通知展示窗口内不覆盖
            if (Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return;
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null || !nm.areNotificationsEnabled()) return;
            ScheduleState.Entry current = null;
            ScheduleState.Entry next = null;
            for (ScheduleState.Entry e : st.entries) {
                if (e == null || e.isActivity()) continue;
                if (e.isCurrent() && current == null) current = e;
                if (e.isNext() && next == null) next = e;
            }
            ScheduleState.Entry focus = current != null ? current : next;
            if (focus == null) { cancelLiveNotification(); return; }
            String name = focus.name == null || focus.name.isEmpty() ? "课程" : focus.name;
            int ordinal = st.entryOrdinal(focus.id);
            String loc = focus.location == null || focus.location.isEmpty() ? "" : " · " + focus.location;
            int accent = Ui.safeColor(focus.color, Ui.ACCENT);
            String title;
            String text;
            String shortText;
            int progress = -1;
            if (current != null) {
                title = "正在上课 · " + name;
                text = "第 " + ordinal + " 节 · " + focus.start + " – " + focus.end + loc;
                shortText = "第" + ordinal + "节 " + name;
                double span = Math.max(1.0, focus.endMin - focus.startMin);
                progress = (int) Math.round(Math.max(0.0, Math.min(1.0, ((nowSec / 60.0) - focus.startMin) / span)) * 100.0);
            } else {
                int remain = Math.max(0, focus.startMin - nowSec / 60);
                title = "下一节 · " + name;
                text = "第 " + ordinal + " 节 · " + focus.start + " – " + focus.end + " · 还有 " + remain + " 分钟" + loc;
                shortText = "下一节 " + name;
            }
            ensureChannel();
            Notification liveNotification = buildLiveNotification(title, text, shortText, accent, progress);
            lastPromotable = Build.VERSION.SDK_INT >= 36 && liveNotification.hasPromotableCharacteristics() ? 1 : 0;
            nm.notify(LIVE_NOTIFICATION_ID, liveNotification);
            liveKey = title + "|" + progress;
        } catch (Exception ignored) { }
    }

    /** 通知页「发送系统实时更新测试」：用同一条实时更新通道展示一条 30 秒的示例课程。返回是否已成功提交。 */
    public boolean sendTestLiveUpdate() {
        try {
            if (Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false;
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null || !nm.areNotificationsEnabled()) return false;
            ensureChannel();
            liveTestUntil = System.currentTimeMillis() + 30000L;
            Notification n = buildLiveNotification("正在上课 · 语文（测试）", "第 3 节 · 08:00 – 08:45 · 课程上岛系统实时更新测试", "第3节 语文", Ui.ACCENT, 45);
            lastPromotable = Build.VERSION.SDK_INT >= 36 && n.hasPromotableCharacteristics() ? 1 : 0;
            nm.notify(LIVE_NOTIFICATION_ID, n);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private void check() {
        ScheduleState st = PhoneSession.get(ctx).state;
        LocalDate today = LocalDate.now();
        if (st == null || st.date == null || st.date.isEmpty() || !st.date.equals(today.toString())) {
            cancelLiveNotification();
            return; // 离线旧快照不当作今天，也不在系统上岛里显示过期课程
        }
        int nowSec = LocalTime.now().toSecondOfDay();
        updateLiveNotification(st, nowSec);
        Set<String> fired = firedKeys();
        // 清理非今天的旧记录，避免长期增长
        boolean pruned = false;
        for (java.util.Iterator<String> it = fired.iterator(); it.hasNext(); ) {
            if (!it.next().startsWith(st.date + "|")) { it.remove(); pruned = true; }
        }
        if (pruned) saveFiredKeys(fired);
        int preMin = prefs.getPrepMinutes();
        for (int i = 0; i < st.entries.size(); i++) {
            ScheduleState.Entry e = st.entries.get(i);
            if (e == null || e.isActivity()) continue; // 只对课程响铃
            if (e.startMin <= 0 || e.endMin <= e.startMin) continue;
            String entryKey = st.date + "|" + (e.id == null || e.id.isEmpty() ? (e.start + "-" + e.name + "-" + i) : e.id);
            if (prefs.isPrepBellEnabled()) {
                int t = e.startMin * 60 - preMin * 60;
                maybeFire(fired, entryKey + "|" + TYPE_PREP, t, nowSec, e, TYPE_PREP, preMin);
            }
            if (prefs.isStartBellEnabled()) {
                maybeFire(fired, entryKey + "|" + TYPE_START, e.startMin * 60, nowSec, e, TYPE_START, preMin);
            }
            if (prefs.isEndBellEnabled()) {
                maybeFire(fired, entryKey + "|" + TYPE_END, e.endMin * 60, nowSec, e, TYPE_END, preMin);
            }
        }
    }

    private void maybeFire(Set<String> fired, String key, int eventSec, int nowSec, ScheduleState.Entry e, String type, int preMin) {
        if (eventSec < 0) return;
        if (nowSec < eventSec || nowSec >= eventSec + WINDOW_SECONDS) return;
        if (fired.contains(key)) return;
        fired.add(key);
        saveFiredKeys(fired);
        Reminder r = buildReminder(e, type, preMin);
        addRecent(r);
        fireBell(r);
        Listener l = listener;
        if (l != null && prefs.isIslandEnabled()) l.onReminder(r, true);
    }

    private Reminder buildReminder(ScheduleState.Entry e, String type, int preMin) {
        Reminder r = new Reminder();
        r.type = type;
        r.course = e.name == null ? "" : e.name;
        r.time = System.currentTimeMillis();
        r.accent = e.isActivity() ? 0xFF7E8DA0 : Ui.safeColor(e.color, Ui.ACCENT);
        String loc = e.location == null || e.location.isEmpty() ? "" : " · " + e.location;
        if (TYPE_PREP.equals(type)) {
            r.title = "预备铃 · " + r.course;
            r.text = "还有 " + preMin + " 分钟上课 · " + e.start + " – " + e.end + loc;
            r.tag = "预备铃";
        } else if (TYPE_START.equals(type)) {
            r.title = "上课铃 · " + r.course;
            r.text = "现在开始上课 · " + e.start + " – " + e.end + loc;
            r.tag = "上课铃";
        } else {
            r.title = "下课铃 · " + r.course;
            r.text = "这节课下课啦 · " + e.start + " – " + e.end + "，课间休息一下" + loc;
            r.tag = "下课铃";
        }
        return r;
    }

    /** 发送系统通知（没有通知权限时静默跳过，不影响应用内上岛与记录）。 */
    private void fireBell(Reminder r) {
        try {
            if (Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return;
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null || !nm.areNotificationsEnabled()) return;
            ensureChannel();
            Intent open = new Intent(ctx, MainActivity.class);
            open.putExtra("open_page", "notify");
            open.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            PendingIntent pi = PendingIntent.getActivity(ctx, 900 + (notifyId % 100), open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            NotificationCompat.Builder b = new NotificationCompat.Builder(ctx, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_stat_class)
                    .setColor(r.accent)
                    .setContentTitle(r.title)
                    .setContentText(r.text)
                    .setStyle(new NotificationCompat.BigTextStyle().bigText(r.text))
                    .setAutoCancel(true)
                    .setShowWhen(true)
                    .setWhen(r.time)
                    .setCategory(NotificationCompat.CATEGORY_EVENT)
                    .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setContentIntent(pi);
            nm.notify(notifyId++, b.build());
        } catch (Exception ignored) { }
    }

    /** 预览「课程上岛」：优先取当前课程，其次下一节；无数据时展示示例。 */
    public void previewIsland() {
        Reminder r = new Reminder();
        r.type = "island";
        r.tag = "课程上岛";
        ScheduleState st = PhoneSession.get(ctx).state;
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
        if (focus != null) {
            r.course = focus.name == null ? "" : focus.name;
            r.accent = Ui.safeColor(focus.color, Ui.ACCENT);
            r.title = (current ? "正在上课 · " : "下一节 · ") + r.course;
            String loc = focus.location == null || focus.location.isEmpty() ? "" : " · " + focus.location;
            r.text = "第 " + st.entryOrdinal(focus.id) + " 节 · " + focus.start + " – " + focus.end + loc;
        } else {
            r.title = "课程上岛";
            r.text = "上课、预备铃与下课提醒会在这里弹出";
            r.accent = Ui.ACCENT;
        }
        Listener l = listener;
        if (l != null) l.onReminder(r, true);
    }

    /** 发送一条测试铃声通知（同时按设置展示上岛）。 */
    public void sendTestBell() {
        Reminder r = new Reminder();
        r.type = "test";
        r.title = "测试提醒 · 课程提醒工作正常";
        r.text = "预备铃会提前 " + prefs.getPrepMinutes() + " 分钟提醒 · 上课铃 / 下课铃到点提醒";
        r.tag = "测试";
        r.accent = Ui.ACCENT;
        r.time = System.currentTimeMillis();
        fireBell(r);
        Listener l = listener;
        if (l != null && prefs.isIslandEnabled()) l.onReminder(r, true);
    }
}