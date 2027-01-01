package com.kryon.cw2phone;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.provider.Settings;

import org.json.JSONObject;

import java.security.SecureRandom;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/** 手机端本地存储：多台电脑各自的配对 token、设备标识、上次同步的课表（离线也能看）。 */
public final class PhonePrefs {
    private static final String NAME = "cw2phone_prefs";
    private static final String KEY_TOKEN = "token";              // 旧版单电脑 token（仅作迁移用）
    private static final String KEY_TOKENS = "host_tokens_json";  // hostId -> token
    private static final String KEY_HOSTS = "host_names_json";    // hostId -> 电脑名
    private static final String KEY_DEVICE_ID = "device_id";
    private static final String KEY_STATE = "last_state_json";
    private static final String KEY_SYNC = "last_sync_ms";
    private static final String KEY_HOST = "host_name";
    private static final String KEY_UPDATE_CHANNEL = "update_channel"; // stable / beta
    private static final String KEY_FLIP_PEN = "flip_pen_enabled";
    private static final String KEY_ONBOARDING_DONE = "onboarding_done";
    private static final String KEY_LIQUID_GLASS = "liquid_glass_enabled";
    private static final String KEY_DEFAULT_PAGE = "default_page";
    private static final String KEY_ISLAND_ENABLED = "island_enabled";
    private static final String KEY_PREP_BELL_ENABLED = "prep_bell_enabled";
    private static final String KEY_START_BELL_ENABLED = "start_bell_enabled";
    private static final String KEY_END_BELL_ENABLED = "end_bell_enabled";
    private static final String KEY_PREP_MINUTES = "prep_bell_minutes";

    private final SharedPreferences sp;
    private final Context context;

    public PhonePrefs(Context context) {
        this.context = context.getApplicationContext();
        this.sp = this.context.getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    private SharedPreferences.Editor edit() { return sp.edit(); }

    /** 旧版单 token（迁移用）。 */
    public String getToken() { return sp.getString(KEY_TOKEN, ""); }
    public void setToken(String token) {
        if (token == null || token.isEmpty()) edit().remove(KEY_TOKEN).apply();
        else edit().putString(KEY_TOKEN, token).apply();
    }

    public Map<String, String> getTokens() { return readMap(KEY_TOKENS); }
    public void setTokens(Map<String, String> map) { writeMap(KEY_TOKENS, map); }
    public Map<String, String> getHosts() { return readMap(KEY_HOSTS); }
    public void setHosts(Map<String, String> map) { writeMap(KEY_HOSTS, map); }

    private Map<String, String> readMap(String key) {
        Map<String, String> out = new HashMap<>();
        try {
            JSONObject o = new JSONObject(sp.getString(key, "{}"));
            Iterator<String> it = o.keys();
            while (it.hasNext()) {
                String k = it.next();
                String v = o.optString(k, "");
                if (k != null && !k.isEmpty() && v != null && !v.isEmpty()) out.put(k, v);
            }
        } catch (Exception ignored) { }
        return out;
    }

    private void writeMap(String key, Map<String, String> map) {
        try {
            JSONObject o = new JSONObject();
            if (map != null) {
                for (Map.Entry<String, String> e : map.entrySet()) {
                    if (e.getKey() != null && !e.getKey().isEmpty() && e.getValue() != null && !e.getValue().isEmpty()) {
                        o.put(e.getKey(), e.getValue());
                    }
                }
            }
            edit().putString(key, o.toString()).apply();
        } catch (Exception ignored) { }
    }

    public String getDeviceId() {
        String id = sp.getString(KEY_DEVICE_ID, "");
        if (id != null && id.length() >= 8) return id;
        byte[] random = new byte[6];
        new SecureRandom().nextBytes(random);
        StringBuilder sb = new StringBuilder("p-");
        for (byte b : random) sb.append(String.format("%02x", b));
        id = sb.toString();
        edit().putString(KEY_DEVICE_ID, id).apply();
        return id;
    }

    /** 展示给电脑端看的设备名（例如 "OPPO Watch X2"）。 */
    public String getDeviceName() {
        String manufacturer = safe(Build.MANUFACTURER);
        String model = safe(Build.MODEL);
        if (model.length() == 0) return "Android 手机";
        if (manufacturer.length() > 0 && !model.toLowerCase().startsWith(manufacturer.toLowerCase())) {
            return manufacturer + " " + model;
        }
        return model;
    }

    private static String safe(String s) { return s == null ? "" : s.trim(); }

    public String getLastStateJson() { return sp.getString(KEY_STATE, ""); }
    public void setLastStateJson(String json) { edit().putString(KEY_STATE, json == null ? "" : json).apply(); }
    public long getLastSyncAt() { return sp.getLong(KEY_SYNC, 0L); }
    public void setLastSyncAt(long ms) { edit().putLong(KEY_SYNC, ms).apply(); }
    public String getHostName() { return sp.getString(KEY_HOST, ""); }
    public void setHostName(String name) { edit().putString(KEY_HOST, name == null ? "" : name).apply(); }

    /** 更新通道：stable（正式版）/ beta（测试版）；空串表示用户还没选过。 */
    public String getUpdateChannel() { return sp.getString(KEY_UPDATE_CHANNEL, ""); }
    public void setUpdateChannel(String channel) {
        edit().putString(KEY_UPDATE_CHANNEL, channel == null ? "" : channel).apply();
    }

    // ── 新手引导与界面偏好 ─────────────────────────────────────

    /** 首次使用引导是否已完成（未完成时启动显示引导）。 */
    public boolean isOnboardingDone() { return sp.getBoolean(KEY_ONBOARDING_DONE, false); }
    public void setOnboardingDone(boolean done) { edit().putBoolean(KEY_ONBOARDING_DONE, done).apply(); }

    /** 液态玻璃效果开关：默认开启；关闭后底栏与主要按钮改为不透明纯色。 */
    public boolean isLiquidGlassEnabled() { return sp.getBoolean(KEY_LIQUID_GLASS, true); }
    public void setLiquidGlassEnabled(boolean enabled) { edit().putBoolean(KEY_LIQUID_GLASS, enabled).apply(); }

    /** 默认进入的页面：0 课表 / 1 换课 / 2 调休 / 3 连接 / 4 关于；默认 0。 */
    public int getDefaultPage() {
        int p = sp.getInt(KEY_DEFAULT_PAGE, 0);
        return (p < 0 || p > 5) ? 0 : p;
    }
    public void setDefaultPage(int page) {
        int p = (page < 0 || page > 5) ? 0 : page;
        edit().putInt(KEY_DEFAULT_PAGE, p).apply();
    }

    /** 可选功能：翻页笔（默认启用，可在「关于 → 偏好设置」关闭）。 */
    public boolean isFlipPenEnabled() { return sp.getBoolean(KEY_FLIP_PEN, true); }
    public void setFlipPenEnabled(boolean enabled) { edit().putBoolean(KEY_FLIP_PEN, enabled).apply(); }

    // ── 课程上岛 / 铃声提醒偏好 ─────────────────────────────────

    /** 课程上岛：应用内灵动岛式课程 / 铃声提醒；默认开启。 */
    public boolean isIslandEnabled() { return sp.getBoolean(KEY_ISLAND_ENABLED, true); }
    public void setIslandEnabled(boolean enabled) { edit().putBoolean(KEY_ISLAND_ENABLED, enabled).apply(); }

    /** 预备铃：上课前 N 分钟提醒；默认开启。 */
    public boolean isPrepBellEnabled() { return sp.getBoolean(KEY_PREP_BELL_ENABLED, true); }
    public void setPrepBellEnabled(boolean enabled) { edit().putBoolean(KEY_PREP_BELL_ENABLED, enabled).apply(); }
    public int getPrepMinutes() { return Math.max(1, Math.min(30, sp.getInt(KEY_PREP_MINUTES, 5))); }
    public void setPrepMinutes(int minutes) { edit().putInt(KEY_PREP_MINUTES, Math.max(1, Math.min(30, minutes))).apply(); }

    /** 上课铃 / 下课铃提醒；默认开启。 */
    public boolean isStartBellEnabled() { return sp.getBoolean(KEY_START_BELL_ENABLED, true); }
    public void setStartBellEnabled(boolean enabled) { edit().putBoolean(KEY_START_BELL_ENABLED, enabled).apply(); }
    public boolean isEndBellEnabled() { return sp.getBoolean(KEY_END_BELL_ENABLED, true); }
    public void setEndBellEnabled(boolean enabled) { edit().putBoolean(KEY_END_BELL_ENABLED, enabled).apply(); }
}