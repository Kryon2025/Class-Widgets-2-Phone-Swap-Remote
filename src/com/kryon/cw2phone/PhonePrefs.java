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
}
