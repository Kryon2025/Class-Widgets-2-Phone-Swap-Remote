package com.kryon.cw2phone;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 手机端会话（进程内单例，全部字段在主线程访问）：
 *   - 持有一个 GattServerManager；Activity 与前台 Service 通过它读写状态
 *   - 负责 hello / 配对 / 心跳 / state 缓存 / 命令请求与超时
 *   - 界面只通过 Listener 接收变化通知，不直接碰 BLE 回调线程
 */
public final class PhoneSession implements GattServerManager.Listener {
    private static final String TAG = "CW2PhoneSession";
    public static final int STATE_STARTING = -1;
    private static final long HEARTBEAT_MS = 15000;
    private static final long STATE_POLL_MS = 30000;
    private static final long REQUEST_TIMEOUT_MS = 10000;
    private static final long PAIR_TIMEOUT_MS = 8000;
    /** 电脑连上 GATT 却一直不订阅通知（常见于旧电脑端残留连接），超过这个时间就自动重置蓝牙。 */
    private static final long HANDSHAKE_TIMEOUT_MS = 12000;

    private static PhoneSession instance;

    public interface Listener {
        void onLinkChanged();
        void onStateChanged();
        void onPairFinished(boolean ok, String message);
        void onNotice(String message);
    }

    public interface Callback {
        void onResult(boolean ok, String message, ScheduleState state);
    }

    private static final class Pending {
        final Callback callback;
        final Runnable timeout;
        final String cmd;

        Pending(Callback callback, Runnable timeout, String cmd) {
            this.callback = callback;
            this.timeout = timeout;
            this.cmd = cmd;
        }
    }

    public static synchronized PhoneSession get(Context context) {
        if (instance == null) {
            instance = new PhoneSession(context.getApplicationContext());
        }
        return instance;
    }

    private final Context app;
    private final PhonePrefs prefs;
    private final GattServerManager gatt;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    private final Map<Integer, Pending> pending = new HashMap<>();
    private final Runnable heartbeat = this::heartbeatTick;
    private final Runnable pairTimeout = this::onPairTimeout;
    private int nextId = 1;
    private long lastStateRequestAt = 0;
    private boolean started = false;

    // ── 多电脑绑定：hostId → 各自的 token / 电脑名（持久化在 PhonePrefs） ──
    private final Map<String, String> tokens = new HashMap<>();
    private final Map<String, String> hostNames = new HashMap<>();
    private String legacyToken = "";     // 旧版单电脑 token（首次连新版电脑时迁移）
    private boolean gotWelcome = false;  // 本次连接是否已收到电脑端 welcome
    private boolean helloSent = false;   // 本次连接是否已发过 hello
    private boolean unpairPending = false;
    private final Runnable helloFallback = this::sendHelloFallback;
    private final Runnable unpairTimeout = this::onUnpairTimeout;
    /** 用户已填、但通知通道还没就绪时暂存的配对码；通道就绪后自动发送。 */
    private String queuedPairCode = "";
    private final Runnable queuedPairFlush = this::flushQueuedPair;
    private final Runnable handshakeTimeout = this::onHandshakeTimeout;

    // ── 给界面读的状态（主线程） ─────────────────────────────────
    public int gattState = GattServerManager.STATE_IDLE;
    public String gattDetail = "";
    public boolean authed = false;
    public boolean pairing = false;
    public boolean pairPending = false;
    public String pairError = "";
    public String lastError = "";
    public String hostName = "";
    public String token = "";
    public String hostId = "";
    public String deviceId = "";
    public String deviceName = "";
    public ScheduleState state = ScheduleState.EMPTY;
    public long lastSyncAt = 0;

    private PhoneSession(Context context) {
        app = context;
        prefs = new PhonePrefs(context);
        tokens.putAll(prefs.getTokens());
        hostNames.putAll(prefs.getHosts());
        legacyToken = prefs.getToken();
        token = legacyToken;
        deviceId = prefs.getDeviceId();
        deviceName = prefs.getDeviceName();
        hostName = prefs.getHostName();
        lastSyncAt = prefs.getLastSyncAt();
        String cached = prefs.getLastStateJson();
        if (cached != null && cached.length() > 0) {
            try {
                ScheduleState parsed = ScheduleState.fromJson(new JSONObject(cached));
                if (!parsed.date.isEmpty()) state = parsed;
            } catch (Exception ignored) { }
        }
        gatt = new GattServerManager(context);
        gatt.setListener(this);
    }

    // ── 界面注册 ───────────────────────────────────────────────

    public void register(Listener l) {
        if (l != null && !listeners.contains(l)) listeners.add(l);
    }

    public void unregister(Listener l) {
        listeners.remove(l);
    }

    private void notifyLink() {
        for (Listener l : listeners) l.onLinkChanged();
    }

    private void notifyState() {
        for (Listener l : listeners) l.onStateChanged();
    }

    private void notifyPair(boolean ok, String message) {
        for (Listener l : listeners) l.onPairFinished(ok, message);
    }

    public void notice(String message) {
        for (Listener l : listeners) l.onNotice(message);
    }

    // ── 生命周期 ───────────────────────────────────────────────

    public void startBridge() {
        if (started) return;
        started = true;
        lastError = "";
        gattState = STATE_STARTING;
        gattDetail = "正在启动蓝牙…";
        gatt.start();
        main.removeCallbacks(heartbeat);
        main.postDelayed(heartbeat, HEARTBEAT_MS);
        notifyLink();
    }

    public void stopBridge() {
        started = false;
        main.removeCallbacks(heartbeat);
        main.removeCallbacks(pairTimeout);
        main.removeCallbacks(helloFallback);
        main.removeCallbacks(unpairTimeout);
        pairing = false;
        pairPending = false;
        unpairPending = false;
        gotWelcome = false;
        helloSent = false;
        hostId = "";
        authed = false;
        queuedPairCode = "";
        main.removeCallbacks(queuedPairFlush);
        main.removeCallbacks(handshakeTimeout);
        failAllPending("蓝牙服务已停止");
        gatt.stop();
        gattState = GattServerManager.STATE_IDLE;
        gattDetail = "";
        notifyLink();
    }

    public void restartBridge() {
        stopBridge();
        main.postDelayed(this::startBridge, 600);
    }

    public boolean isStarted() { return started; }

    /** 本机保存了多少台电脑的配对（hostId -> token）。 */
    public int tokenCount() { return tokens.size(); }
    public Map<String, String> savedHosts() { return new HashMap<>(hostNames); }

    public int getMtu() { return gatt.getMtu(); }

    /** 当前连上的电脑蓝牙名（可能为空）。 */
    public String getPeerName() { return gatt.getConnectedName(); }

    /** 更新通道偏好；没保存过时：测试版（versionName 带 -）默认测试通道，正式版默认正式通道。 */
    public String getUpdateChannel(String appVersion) {
        String c = prefs.getUpdateChannel();
        if ("stable".equals(c) || "beta".equals(c)) return c;
        return appVersion != null && appVersion.indexOf('-') >= 0 ? "beta" : "stable";
    }

    public void setUpdateChannel(String channel) { prefs.setUpdateChannel(channel); }

    // ── 状态文本（界面使用） ────────────────────────────────────

    public String getStatusText() {
        switch (gattState) {
            case STATE_STARTING: return "正在启动蓝牙…";
            case GattServerManager.STATE_IDLE: return started ? "正在准备蓝牙服务…" : "蓝牙服务未启动";
            case GattServerManager.STATE_ADVERTISING: return "正在等待电脑连接…";
            case GattServerManager.STATE_CONNECTED: return "已连接电脑，正在握手…";
            case GattServerManager.STATE_SUBSCRIBED:
                if (pairing || pairPending) return "正在配对…";
                return authed ? (hostName.isEmpty() ? "已连接电脑" : "已连接：" + hostName) : "等待输入配对码";
            case GattServerManager.STATE_ERROR: return lastError.isEmpty() ? "蓝牙异常" : lastError;
            default: return "未知状态";
        }
    }

    public boolean isReady() {
        return gattState == GattServerManager.STATE_SUBSCRIBED && authed;
    }

    public boolean isConnected() {
        return gattState == GattServerManager.STATE_CONNECTED || gattState == GattServerManager.STATE_SUBSCRIBED;
    }

    // ── GattServerManager.Listener ──────────────────────────────

    @Override
    public void onGattState(int state, String detail) {
        gattState = state;
        gattDetail = detail == null ? "" : detail;
        if (state == GattServerManager.STATE_ERROR) {
            lastError = gattDetail;
        }
        main.removeCallbacks(handshakeTimeout);
        if (state == GattServerManager.STATE_CONNECTED) {
            main.postDelayed(handshakeTimeout, HANDSHAKE_TIMEOUT_MS);
        }
        notifyLink();
    }

    /** 电脑连上了 GATT 但一直不订阅通知：多半是上一次电脑端进程异常退出留下的残留连接。
     *  此时手机不会再广播，电脑也扫不到手机；超时后自动 stop→start，清掉连接并重新广播。 */
    private void onHandshakeTimeout() {
        if (!started) return;
        if (gattState != GattServerManager.STATE_CONNECTED || gatt.isSubscribed()) return;
        Log.w(TAG, "GATT 已连接但 " + HANDSHAKE_TIMEOUT_MS + "ms 内电脑没有订阅通知，判定为残留连接，重置蓝牙并重新广播");
        pairError = "";
        lastError = "";
        gattDetail = "上一台电脑的连接已失效，正在重新广播…";
        notifyLink();
        restartBridge();
    }

    @Override
    public void onGattReady() {
        lastError = "";
        main.removeCallbacks(handshakeTimeout);
        gotWelcome = false;
        helloSent = false;
        main.removeCallbacks(helloFallback);
        // 新版电脑端在订阅成功后先发 welcome（带 hostId），手机据此选用对应电脑的 token；
        // 等 700ms 没等到 welcome（旧版电脑端），再回退成旧协议直接发 hello。
        main.postDelayed(helloFallback, 700);
        if (!queuedPairCode.isEmpty()) {
            main.removeCallbacks(queuedPairFlush);
            main.postDelayed(queuedPairFlush, 1200);
        }
        notifyLink();
    }

    @Override
    public void onGattDisconnected() {
        main.removeCallbacks(handshakeTimeout);
        authed = false;
        pairing = false;
        pairPending = false;
        unpairPending = false;
        gotWelcome = false;
        helloSent = false;
        hostId = "";
        main.removeCallbacks(pairTimeout);
        main.removeCallbacks(helloFallback);
        main.removeCallbacks(unpairTimeout);
        main.removeCallbacks(queuedPairFlush);
        queuedPairCode = "";
        failAllPending("与电脑的连接已断开");
        notifyLink();
    }

    @Override
    public void onGattMessage(String json) {
        try {
            dispatch(new JSONObject(json));
        } catch (JSONException e) {
            Log.w(TAG, "invalid json from host: " + e.getMessage());
        } catch (Exception e) {
            Log.w(TAG, "dispatch failed", e);
        }
    }

    // ── 发送 ───────────────────────────────────────────────────

    private boolean send(JSONObject message) {
        return gatt.send(message.toString());
    }

    private void sendHello() {
        boolean withHost = gotWelcome && hostId != null && !hostId.isEmpty();
        sendHello(hostId, token, withHost);
    }

    private void sendHello(String hid, String tok, boolean includeHostId) {
        try {
            JSONObject m = new JSONObject();
            m.put("t", "hello");
            m.put("proto", ProtocolCodec.PROTOCOL_VERSION);
            m.put("device", deviceId);
            m.put("name", deviceName);
            m.put("token", tok == null ? "" : tok);
            if (includeHostId && hid != null && !hid.isEmpty()) m.put("hostId", hid);
            helloSent = true;
            send(m);
        } catch (JSONException e) {
            Log.w(TAG, "hello build failed", e);
        }
    }

    /** welcome 没来时的回退：旧版电脑端不认识 welcome，按旧协议直接发 hello（只用旧版单 token）。 */
    private void sendHelloFallback() {
        if (gotWelcome || helloSent || authed) return;
        if (gattState != GattServerManager.STATE_SUBSCRIBED) return;
        token = legacyToken;
        sendHello("", token, false);
    }

    private void persistBindings() {
        prefs.setTokens(new HashMap<>(tokens));
        prefs.setHosts(new HashMap<>(hostNames));
    }

    private void heartbeatTick() {
        if (!started) return;
        try {
            if (gattState == GattServerManager.STATE_SUBSCRIBED) {
                if (authed) {
                    JSONObject ping = new JSONObject();
                    ping.put("t", "ping");
                    send(ping);
                    long now = SystemClock.elapsedRealtime();
                    if (now - lastStateRequestAt >= STATE_POLL_MS) {
                        lastStateRequestAt = now;
                        requestState(null);
                    }
                } else if (!pairing && !pairPending && !unpairPending) {
                    // 可能上次 hello 丢了：静默重发
                    sendHello();
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "heartbeat failed", e);
        }
        main.postDelayed(heartbeat, HEARTBEAT_MS);
    }

    // ── 接收分发 ───────────────────────────────────────────────

    private void dispatch(JSONObject msg) {
        String t = msg.optString("t", "");
        switch (t) {
            case "welcome": {
                // 电脑端连接就绪后先报上自己的 hostId；手机挑出这台电脑对应的 token 再 hello
                String hid = msg.optString("hostId", "");
                if (hid.isEmpty()) break;
                hostId = hid;
                hostName = msg.optString("host", hostName);
                hostNames.put(hid, hostName);
                prefs.setHosts(new HashMap<>(hostNames));
                prefs.setHostName(hostName);
                gotWelcome = true;
                main.removeCallbacks(helloFallback);
                if (tokens.containsKey(hid)) {
                    token = tokens.get(hid);
                    helloSent = false;
                    sendHello(hid, token, true);
                } else if (legacyToken != null && !legacyToken.isEmpty() && tokens.isEmpty()) {
                    // 从旧版单电脑绑定升级上来：先用旧 token 走一次旧格式 hello，成功后自动登记到这台电脑名下
                    token = legacyToken;
                    helloSent = false;
                    sendHello(hid, token, false);
                } else {
                    token = "";
                    helloSent = false;
                    sendHello(hid, "", true);
                }
                notifyLink();
                break;
            }
            case "hello_ok": {
                authed = true;
                pairing = false;
                pairPending = false;
                unpairPending = false;
                queuedPairCode = "";
                main.removeCallbacks(queuedPairFlush);
                main.removeCallbacks(unpairTimeout);
                lastError = "";
                String hid = msg.optString("hostId", hostId);
                if (hid != null && !hid.isEmpty()) hostId = hid;
                hostName = msg.optString("host", hostName);
                token = msg.optString("token", token);
                if (!hostId.isEmpty()) {
                    if (token != null && !token.isEmpty()) tokens.put(hostId, token);
                    hostNames.put(hostId, hostName);
                    persistBindings();
                    legacyToken = "";
                    prefs.setToken("");
                } else {
                    // 旧版电脑端（没有 hostId）：保持旧版单 token 行为
                    legacyToken = token;
                    prefs.setToken(token);
                }
                prefs.setHostName(hostName);
                lastStateRequestAt = SystemClock.elapsedRealtime();
                requestState(null);
                notifyLink();
                break;
            }
            case "pair_required": {
                authed = false;
                pairing = false;
                pairPending = false;
                unpairPending = false;
                main.removeCallbacks(pairTimeout);
                main.removeCallbacks(unpairTimeout);
                String hid = msg.optString("hostId", hostId);
                if (hid != null && !hid.isEmpty()) hostId = hid;
                hostName = msg.optString("host", hostName);
                prefs.setHostName(hostName);
                // 只清掉发出这个要求的这台电脑的旧 token，其它电脑的配对保持不动
                if (!hostId.isEmpty()) {
                    tokens.remove(hostId);
                    hostNames.put(hostId, hostName);
                    persistBindings();
                }
                token = "";
                legacyToken = "";
                prefs.setToken("");
                if (!queuedPairCode.isEmpty() && gatt.isSubscribed()) {
                    // 电脑已明确要求配对，把用户提前填好的配对码马上发出去
                    main.post(this::flushQueuedPair);
                }
                notifyLink();
                break;
            }
            case "pair_ok": {
                authed = true;
                pairing = false;
                pairPending = false;
                unpairPending = false;
                queuedPairCode = "";
                main.removeCallbacks(queuedPairFlush);
                main.removeCallbacks(unpairTimeout);
                pairError = "";
                lastError = "";
                String hid = msg.optString("hostId", hostId);
                if (hid != null && !hid.isEmpty()) hostId = hid;
                token = msg.optString("token", token);
                hostName = msg.optString("host", hostName);
                if (!hostId.isEmpty() && token != null && !token.isEmpty()) {
                    tokens.put(hostId, token);
                    hostNames.put(hostId, hostName);
                    persistBindings();
                }
                legacyToken = "";
                prefs.setToken("");
                prefs.setHostName(hostName);
                lastStateRequestAt = SystemClock.elapsedRealtime();
                requestState(null);
                notifyPair(true, "配对成功");
                notifyLink();
                break;
            }
            case "unpair_ok": {
                unpairPending = false;
                main.removeCallbacks(unpairTimeout);
                authed = false;
                token = "";
                lastError = "";
                if (gattState == GattServerManager.STATE_SUBSCRIBED && hostId != null && !hostId.isEmpty()) {
                    gotWelcome = true;
                    helloSent = false;
                    sendHello(hostId, "", true);
                }
                notifyLink();
                break;
            }
            case "unpair_fail": {
                unpairPending = false;
                main.removeCallbacks(unpairTimeout);
                lastError = msg.optString("message", "解绑失败");
                if (gattState == GattServerManager.STATE_SUBSCRIBED && hostId != null && !hostId.isEmpty()) {
                    gotWelcome = true;
                    helloSent = false;
                    authed = false;
                    token = "";
                    sendHello(hostId, "", true);
                }
                notifyLink();
                break;
            }
            case "pair_fail": {
                pairing = false;
                pairPending = false;
                queuedPairCode = "";
                main.removeCallbacks(queuedPairFlush);
                main.removeCallbacks(pairTimeout);
                pairError = msg.optString("message", "配对失败");
                notifyPair(false, pairError);
                notifyLink();
                break;
            }
            case "res": {
                int id = msg.optInt("id", -1);
                Pending p = pending.remove(id);
                if (p != null) main.removeCallbacks(p.timeout);
                JSONObject st = msg.optJSONObject("state");
                if (st != null) applyStateObject(st);
                boolean ok = msg.optBoolean("ok", false);
                String message = msg.optString("message", "");
                if (p != null && p.callback != null) {
                    p.callback.onResult(ok, message, state);
                }
                break;
            }
            case "event": {
                if ("state".equals(msg.optString("event"))) {
                    JSONObject st = msg.optJSONObject("state");
                    if (st != null) applyStateObject(st);
                }
                break;
            }
            case "ping": {
                try {
                    JSONObject pong = new JSONObject();
                    pong.put("t", "pong");
                    send(pong);
                } catch (JSONException ignored) { }
                break;
            }
            case "pong":
                break;
            case "error":
            case "hello_fail": {
                lastError = msg.optString("message", "电脑端返回错误");
                notifyLink();
                break;
            }
            default:
                Log.w(TAG, "unknown message type: " + t);
        }
    }

    private void applyStateObject(JSONObject obj) {
        ScheduleState parsed = ScheduleState.fromJson(obj);
        if (parsed.date == null || parsed.date.isEmpty()) return;
        state = parsed;
        lastSyncAt = System.currentTimeMillis();
        prefs.setLastStateJson(obj.toString());
        prefs.setLastSyncAt(lastSyncAt);
        notifyState();
    }

    // ── 请求命令 ───────────────────────────────────────────────

    public void requestState(Callback cb) {
        lastStateRequestAt = SystemClock.elapsedRealtime();
        request("state", new JSONObject(), cb);
    }

    public boolean request(String cmd, JSONObject args, Callback cb) {
        if (!authed || gattState != GattServerManager.STATE_SUBSCRIBED) {
            if (cb != null) cb.onResult(false, "尚未连接并配对电脑", state);
            return false;
        }
        final int id = nextId++;
        JSONObject m = new JSONObject();
        try {
            m.put("t", "cmd");
            m.put("id", id);
            m.put("cmd", cmd);
            m.put("args", args == null ? new JSONObject() : args);
        } catch (JSONException e) {
            if (cb != null) cb.onResult(false, "请求构造失败", state);
            return false;
        }
        Runnable timeout = () -> {
            Pending p = pending.remove(id);
            if (p != null && p.callback != null) {
                p.callback.onResult(false, "电脑没有响应（超时）", state);
            }
        };
        pending.put(id, new Pending(cb, timeout, cmd));
        main.postDelayed(timeout, REQUEST_TIMEOUT_MS);
        if (!gatt.send(m.toString())) {
            pending.remove(id);
            main.removeCallbacks(timeout);
            if (cb != null) cb.onResult(false, "蓝牙发送失败", state);
            return false;
        }
        return true;
    }

    public void requestSwap(String a, String b, Callback cb) {
        JSONObject args = new JSONObject();
        try {
            args.put("a", a);
            args.put("b", b);
        } catch (JSONException ignored) { }
        request("swap", args, cb);
    }

    public void requestReplace(String entry, String subject, Callback cb) {
        JSONObject args = new JSONObject();
        try {
            args.put("entry", entry);
            args.put("subject", subject);
        } catch (JSONException ignored) { }
        request("replace", args, cb);
    }

    public void requestReschedule(String date, int weekday, Callback cb) {
        JSONObject args = new JSONObject();
        try {
            args.put("date", date);
            args.put("weekday", weekday);
        } catch (JSONException ignored) { }
        request("reschedule", args, cb);
    }

    public void requestClearReschedule(String date, Callback cb) {
        JSONObject args = new JSONObject();
        try {
            args.put("date", date);
        } catch (JSONException ignored) { }
        request("clear_reschedule", args, cb);
    }

    public void requestDiscardSwaps(Callback cb) {
        request("discard_swaps", new JSONObject(), cb);
    }

    // ── 配对 ───────────────────────────────────────────────────

    public void pair(String code) {
        if (code == null || code.length() != 6) {
            pairError = "请输入 6 位配对码";
            notifyLink();
            return;
        }
        if (pairPending || pairing) return;
        if (!gatt.isSubscribed()) {
            // 电脑已经建立 GATT 连接、但通知通道还没就绪：先记住配对码，就绪后自动发送。
            if (!isConnected()) {
                pairError = "尚未连接电脑，请稍候";
                notifyLink();
                return;
            }
            queuedPairCode = code;
            pairPending = true;
            pairing = true;
            pairError = "";
            main.removeCallbacks(pairTimeout);
            main.postDelayed(pairTimeout, PAIR_TIMEOUT_MS);
            notifyLink();
            return;
        }
        sendPairNow(code);
    }

    /** 通知通道就绪（onGattReady / pair_required）后，把用户提前填好的配对码发出去。 */
    private void flushQueuedPair() {
        if (queuedPairCode.isEmpty() || authed || !gatt.isSubscribed()) return;
        String code = queuedPairCode;
        main.removeCallbacks(queuedPairFlush);
        sendPairNow(code);
    }

    private void sendPairNow(String code) {
        if (!gatt.isSubscribed()) return;
        queuedPairCode = "";
        main.removeCallbacks(pairTimeout);
        pairPending = true;
        pairing = true;
        pairError = "";
        JSONObject m = new JSONObject();
        try {
            m.put("t", "pair");
            m.put("proto", ProtocolCodec.PROTOCOL_VERSION);
            m.put("device", deviceId);
            m.put("name", deviceName);
            m.put("code", code);
        } catch (JSONException ignored) { }
        if (!gatt.send(m.toString())) {
            pairPending = false;
            pairing = false;
            pairError = "蓝牙发送失败";
            notifyLink();
            return;
        }
        main.postDelayed(pairTimeout, PAIR_TIMEOUT_MS);
        notifyLink();
    }

    private void onPairTimeout() {
        if (!pairPending) return;
        pairPending = false;
        pairing = false;
        queuedPairCode = "";
        main.removeCallbacks(queuedPairFlush);
        pairError = "电脑没有响应，请确认电脑端 Class Widgets 2 正在运行且插件已启用";
        notifyPair(false, pairError);
        notifyLink();
    }

    /**
     * 解除与「当前这台电脑」的绑定：
     *   - 在线时先通知电脑端（unpair）让它删掉本机的绑定记录（双向解绑）
     *   - 清掉手机上保存的这台电脑的 token，其它电脑的配对不受影响
     *   - 随后重新 hello，电脑端会回 pair_required，界面进入配对码输入页
     * 离线时只能清掉本地 token；电脑端的旧记录待在电脑端插件设置里解绑或直接重新配对覆盖。
     */
    public void unpairCurrent() {
        if (unpairPending) return;
        boolean connected = gattState == GattServerManager.STATE_SUBSCRIBED;
        final String hid = hostId;
        boolean online = connected && hid != null && !hid.isEmpty();
        if (online) {
            try {
                JSONObject m = new JSONObject();
                m.put("t", "unpair");
                m.put("proto", ProtocolCodec.PROTOCOL_VERSION);
                m.put("device", deviceId);
                m.put("hostId", hid);
                if (send(m)) {
                    unpairPending = true;
                    main.postDelayed(unpairTimeout, 3000);
                }
            } catch (JSONException ignored) { }
        }
        forgetTokenFor(hid);
        authed = false;
        pairing = false;
        pairPending = false;
        pairError = "";
        lastError = "";
        failAllPending("已解除绑定");
        notifyLink();
        if (connected && !unpairPending && hid != null && !hid.isEmpty()) {
            // 发不出解绑消息（旧版电脑端等）：本地已忘掉 token，直接重新握手让电脑端要求配对
            gotWelcome = true;
            helloSent = false;
            token = "";
            sendHello(hid, "", true);
        }
    }

    /** 清除本机保存的全部电脑配对信息（离线时只能清本地；电脑端记录在各自插件设置里移除）。 */
    public void unpairAll() {
        tokens.clear();
        hostNames.clear();
        token = "";
        legacyToken = "";
        prefs.setToken("");
        persistBindings();
        authed = false;
        pairing = false;
        pairPending = false;
        unpairPending = false;
        main.removeCallbacks(unpairTimeout);
        main.removeCallbacks(pairTimeout);
        pairError = "";
        lastError = "";
        failAllPending("已清除配对信息");
        notifyLink();
        if (gattState == GattServerManager.STATE_SUBSCRIBED && hostId != null && !hostId.isEmpty()) {
            gotWelcome = true;
            helloSent = false;
            token = "";
            sendHello(hostId, "", true);
        }
    }

    private void forgetTokenFor(String hid) {
        token = "";
        legacyToken = "";
        prefs.setToken("");
        if (hid != null && !hid.isEmpty()) {
            tokens.remove(hid);
            persistBindings();
        }
    }

    private void onUnpairTimeout() {
        if (!unpairPending) return;
        unpairPending = false;
        if (gattState == GattServerManager.STATE_SUBSCRIBED && hostId != null && !hostId.isEmpty()) {
            gotWelcome = true;
            helloSent = false;
            authed = false;
            token = "";
            sendHello(hostId, "", true);
        }
        notifyLink();
    }

    private void failAllPending(String message) {
        if (pending.isEmpty()) return;
        List<Pending> all = new ArrayList<>(pending.values());
        pending.clear();
        for (Pending p : all) {
            main.removeCallbacks(p.timeout);
            if (p.callback != null) p.callback.onResult(false, message, state);
        }
    }
}