package com.kryon.cw2phone;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattServer;
import android.bluetooth.BluetoothGattServerCallback;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.AdvertiseCallback;
import android.bluetooth.le.AdvertiseData;
import android.bluetooth.le.AdvertiseSettings;
import android.bluetooth.le.BluetoothLeAdvertiser;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.util.Log;

import java.util.ArrayDeque;
import java.util.List;
import java.util.UUID;

/**
 * 手机端 BLE GATT server（peripheral）：
 *   - 建立 CW2 Watch 服务并广播服务 UUID，等待电脑（bleak central）连接
 *   - RX 特征接收电脑写入的分片（write with response），经 FrameAssembler 还原成 JSON
 *   - TX 特征用 notify 把手机消息分片发给电脑；按 MTU-3 切片，串行发送，等 onNotificationSent 再发下一片
 *
 * 所有 Listener 回调都 post 到主线程（PhoneSession 的字段只在主线程读写）。
 */
public final class GattServerManager {
    private static final String TAG = "CW2WatchGatt";

    public static final int STATE_IDLE = 0;
    public static final int STATE_ADVERTISING = 1;
    public static final int STATE_CONNECTED = 2;
    public static final int STATE_SUBSCRIBED = 3;
    public static final int STATE_ERROR = 4;

    public interface Listener {
        void onGattState(int state, String detail);
        void onGattMessage(String json);
        void onGattReady();
        void onGattDisconnected();
    }

    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile Listener listener;

    private BluetoothManager btManager;
    private BluetoothAdapter adapter;
    private BluetoothLeAdvertiser advertiser;
    private BluetoothGattServer server;
    private BluetoothGattCharacteristic rxChar;
    private BluetoothGattCharacteristic txChar;

    private volatile BluetoothDevice connectedDevice;
    private volatile boolean subscribed = false;
    private volatile boolean advertising = false;
    private volatile boolean started = false;
    private volatile int mtu = 23;
    private volatile int state = STATE_IDLE;

    private final ProtocolCodec.FrameAssembler assembler = new ProtocolCodec.FrameAssembler();
    private final Object txLock = new Object();
    private final ArrayDeque<byte[]> txQueue = new ArrayDeque<>();
    private boolean sending = false;
    private long sendSeq = 0;

    public GattServerManager(Context context) {
        this.context = context.getApplicationContext();
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public int getState() { return state; }
    public boolean isRunning() { return started; }
    public boolean isSubscribed() { return subscribed; }
    public int getMtu() { return mtu; }
    public String getDeviceAddress() {
        BluetoothDevice d = connectedDevice;
        return d == null ? "" : d.getAddress();
    }

    /** 当前连上的电脑蓝牙名（可能为空，用于连接页展示，帮助确认到底连的是哪台电脑）。 */
    public String getConnectedName() {
        BluetoothDevice d = connectedDevice;
        if (d == null) return "";
        try {
            String n = d.getName();
            return n == null ? "" : n;
        } catch (Exception e) {
            return "";
        }
    }

    // ── 启动 / 停止 ────────────────────────────────────────────

    /** 启动 GATT server + 广播。重复调用安全。 */
    public void start() {
        if (started) return;
        started = true;
        try {
            btManager = (BluetoothManager) context.getSystemService(Context.BLUETOOTH_SERVICE);
            adapter = btManager == null ? null : btManager.getAdapter();
            if (adapter == null) {
                fail("这台设备没有蓝牙适配器");
                return;
            }
            if (!adapter.isEnabled()) {
                fail("蓝牙未开启，请先打开手机蓝牙");
                return;
            }
            BluetoothGattServerCallback cb = new GattCallback();
            server = btManager.openGattServer(context, cb);
            if (server == null) {
                fail("无法创建 BLE GATT 服务");
                return;
            }
            advertiser = adapter.getBluetoothLeAdvertiser();
            if (advertiser == null) {
                fail("此设备不支持 BLE 外设广播");
                return;
            }
            setState(STATE_IDLE, "正在注册蓝牙服务…");
            serviceAdded = false;
            boolean added;
            try {
                if (!buildService()) {
                    fail("注册 BLE 服务失败");
                    return;
                }
                added = server.addService(service);
            } catch (SecurityException se) {
                fail("缺少蓝牙权限（请允许“附近的设备”）");
                return;
            }
            if (!added) {
                fail("注册 BLE 服务失败");
                return;
            }
            // 必须等服务真正注册完成再开始广播：过早广播会让电脑在 GATT 表尚未就绪时连上，
            // start_notify 会报 CharacteristicNotFound（找不到 TX 通知特征）。
            // 正常情况下由 onServiceAdded 立即启动；某些机型不回调时用较长的兜底定时器。
            main.postDelayed(() -> { if (started && !advertising && connectedDevice == null) startAdvertising(); }, 1500);
        } catch (SecurityException se) {
            fail("缺少蓝牙权限（请允许“附近的设备”）");
        } catch (Exception e) {
            fail("启动蓝牙服务失败: " + e.getClass().getSimpleName());
        }
    }

    private BluetoothGattService service;
    private boolean serviceAdded = false;

    private boolean buildService() {
        try {
            service = buildServiceObject();
            rxChar = new BluetoothGattCharacteristic(
                    UUID.fromString(ProtocolCodec.RX_CHAR_UUID),
                    BluetoothGattCharacteristic.PROPERTY_WRITE | BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
                    BluetoothGattCharacteristic.PERMISSION_WRITE);
            txChar = new BluetoothGattCharacteristic(
                    UUID.fromString(ProtocolCodec.TX_CHAR_UUID),
                    BluetoothGattCharacteristic.PROPERTY_NOTIFY | BluetoothGattCharacteristic.PROPERTY_READ,
                    BluetoothGattCharacteristic.PERMISSION_READ);
            BluetoothGattDescriptor cccd = new BluetoothGattDescriptor(
                    UUID.fromString(ProtocolCodec.CCCD_UUID),
                    BluetoothGattDescriptor.PERMISSION_READ | BluetoothGattDescriptor.PERMISSION_WRITE);
            txChar.addDescriptor(cccd);
            service.addCharacteristic(rxChar);
            service.addCharacteristic(txChar);
            return true;
        } catch (Exception e) {
            Log.w(TAG, "buildService failed", e);
            return false;
        }
    }

    private BluetoothGattService buildServiceObject() {
        return new BluetoothGattService(UUID.fromString(ProtocolCodec.SERVICE_UUID),
                BluetoothGattService.SERVICE_TYPE_PRIMARY);
    }

    /** 停止广播、关闭 GATT server。 */
    public void stop() {
        started = false;
        stopAdvertising();
        subscribed = false;
        connectedDevice = null;
        synchronized (txLock) {
            txQueue.clear();
            sending = false;
        }
        BluetoothGattServer s = server;
        server = null;
        if (s != null) {
            try { s.clearServices(); } catch (Exception ignored) { }
            try { s.close(); } catch (Exception ignored) { }
        }
        main.removeCallbacksAndMessages(null);
        serviceAdded = false;
        setState(STATE_IDLE, "蓝牙服务已停止");
    }

    private void fail(String message) {
        Log.w(TAG, "error: " + message);
        setState(STATE_ERROR, message);
        // 保持 started=false 以便重试
        started = false;
        stopAdvertising();
        BluetoothGattServer s = server;
        server = null;
        if (s != null) {
            try { s.clearServices(); } catch (Exception ignored) { }
            try { s.close(); } catch (Exception ignored) { }
        }
    }

    // ── 广播 ───────────────────────────────────────────────────

    private void startAdvertising() {
        if (!started || advertising || advertiser == null || adapter == null) return;
        if (connectedDevice != null) return;
        try {
            if (!adapter.isEnabled()) {
                fail("蓝牙未开启，请先打开手机蓝牙");
                return;
            }
            AdvertiseSettings settings = new AdvertiseSettings.Builder()
                    .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                    .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
                    .setConnectable(true)
                    .setTimeout(0)
                    .build();
            AdvertiseData data = new AdvertiseData.Builder()
                    .setIncludeDeviceName(false)
                    .setIncludeTxPowerLevel(false)
                    .addServiceUuid(new ParcelUuid(UUID.fromString(ProtocolCodec.SERVICE_UUID)))
                    // 手机标记（manufacturer id 0x4B57 + "CW2P"）：电脑端据此识别手机，配合「优先连接手机」开关
                    .addManufacturerData(0x4B57, new byte[]{0x43, 0x57, 0x32, 0x50})
                    .build();
            AdvertiseData scanResponse = new AdvertiseData.Builder()
                    .setIncludeDeviceName(true)
                    .build();
            advertiser.startAdvertising(settings, data, scanResponse, advertiseCallback);
        } catch (SecurityException se) {
            fail("缺少蓝牙广播权限，请在系统设置中允许“附近的设备”");
        } catch (Exception e) {
            fail("启动 BLE 广播失败: " + e.getClass().getSimpleName());
        }
    }

    private void stopAdvertising() {
        BluetoothLeAdvertiser a = advertiser;
        if (a != null && advertising) {
            try { a.stopAdvertising(advertiseCallback); } catch (Exception ignored) { }
        }
        advertising = false;
    }

    private final AdvertiseCallback advertiseCallback = new AdvertiseCallback() {
        @Override
        public void onStartSuccess(AdvertiseSettings settingsInEffect) {
            advertising = true;
            Log.i(TAG, "advertising started");
            setState(STATE_ADVERTISING, "正在等待电脑连接…");
        }

        @Override
        public void onStartFailure(int errorCode) {
            advertising = false;
            String reason;
            switch (errorCode) {
                case ADVERTISE_FAILED_DATA_TOO_LARGE: reason = "广播数据过长"; break;
                case ADVERTISE_FAILED_TOO_MANY_ADVERTISERS: reason = "蓝牙广播通道被占用"; break;
                case ADVERTISE_FAILED_ALREADY_STARTED: reason = "广播已在运行"; break;
                case ADVERTISE_FAILED_FEATURE_UNSUPPORTED: reason = "此设备不支持 BLE 广播"; break;
                default: reason = "内部错误(" + errorCode + ")"; break;
            }
            Log.w(TAG, "advertise failed " + errorCode + " " + reason);
            setState(STATE_ERROR, "BLE 广播失败：" + reason);
        }
    };

    private void setState(int newState, String detail) {
        state = newState;
        final Listener l = listener;
        if (l != null) main.post(() -> l.onGattState(newState, detail == null ? "" : detail));
    }

    // ── 发送（TX notify）──────────────────────────────────────

    /** 把手机消息 JSON 编码、分片、排队后经 TX 特征通知电脑。 */
    public boolean send(String json) {
        BluetoothDevice device = connectedDevice;
        if (device == null || !subscribed || server == null || txChar == null) return false;
        byte[] frame;
        try {
            frame = ProtocolCodec.encodeFrame(json);
        } catch (Exception e) {
            Log.w(TAG, "encode failed: " + e.getMessage());
            return false;
        }
        int size = Math.max(20, Math.min(512, mtu - 3));
        byte[][] chunks = ProtocolCodec.chunk(frame, size);
        synchronized (txLock) {
            for (byte[] c : chunks) txQueue.add(c);
        }
        sendNext();
        return true;
    }

    private void sendNext() {
        BluetoothDevice device;
        BluetoothGattServer srv;
        BluetoothGattCharacteristic tx;
        byte[] next;
        synchronized (txLock) {
            device = connectedDevice;
            srv = server;
            tx = txChar;
            if (sending || txQueue.isEmpty() || device == null || srv == null || tx == null || !subscribed) return;
            next = txQueue.peek();
            sending = true;
            final long seq = ++sendSeq;
            // 某些机型不会回调 onNotificationSent：1.2s 超时后继续下一片，避免卡死
            main.postDelayed(() -> {
                boolean resume = false;
                synchronized (txLock) {
                    if (sending && seq == sendSeq) {
                        sending = false;
                        if (!txQueue.isEmpty()) txQueue.poll();
                        resume = true;
                    }
                }
                if (resume) sendNext();
            }, 1200);
        }
        try {
            tx.setValue(next);
            boolean ok = srv.notifyCharacteristicChanged(device, tx, false);
            if (!ok) {
                synchronized (txLock) {
                    sending = false;
                    sendSeq++;
                    if (!txQueue.isEmpty()) txQueue.poll();
                }
                main.postDelayed(this::sendNext, 15);
            }
        } catch (SecurityException se) {
            synchronized (txLock) { sending = false; sendSeq++; txQueue.clear(); }
            setState(STATE_ERROR, "缺少蓝牙权限，无法发送");
        } catch (Exception e) {
            Log.w(TAG, "notify failed", e);
            synchronized (txLock) { sending = false; sendSeq++; txQueue.clear(); }
        }
    }

    private void onNotificationSent(int status) {
        synchronized (txLock) {
            sending = false;
            sendSeq++;
            if (!txQueue.isEmpty()) txQueue.poll();
        }
        if (status == BluetoothGatt.GATT_SUCCESS) {
            sendNext();
        } else {
            Log.w(TAG, "onNotificationSent status=" + status);
            sendNext();
        }
    }

    private void resetTx() {
        synchronized (txLock) {
            txQueue.clear();
            sending = false;
            sendSeq++;
        }
    }

    // ── GATT 回调 ─────────────────────────────────────────────

    private final class GattCallback extends BluetoothGattServerCallback {
        @Override
        public void onServiceAdded(int status, BluetoothGattService svc) {
            Log.i(TAG, "onServiceAdded status=" + status);
            if (status == BluetoothGatt.GATT_SUCCESS) {
                serviceAdded = true;
                if (started && connectedDevice == null) {
                    main.postDelayed(() -> { if (started && !advertising && connectedDevice == null) startAdvertising(); }, 50);
                }
            } else if (started) {
                fail("注册 BLE 服务失败");
            }
        }

        @Override
        public void onConnectionStateChange(BluetoothDevice device, int status, int newState) {
            Log.i(TAG, "conn state " + newState + " status=" + status);
            if (newState == BluetoothGatt.STATE_CONNECTED) {
                connectedDevice = device;
                subscribed = false;
                mtu = 23;
                assembler.reset();
                resetTx();
                stopAdvertising();
                setState(STATE_CONNECTED, "电脑已连上，等待订阅通知…");
                // 注意：GATT server 不能主动 requestMtu，由 central（电脑/Windows）发起 MTU 协商，
                // 结果通过 onMtuChanged 回调；未协商时按 23 → 每片 20 字节发送。
            } else if (newState == BluetoothGatt.STATE_DISCONNECTED) {
                boolean had = connectedDevice != null;
                connectedDevice = null;
                subscribed = false;
                mtu = 23;
                assembler.reset();
                resetTx();
                if (had) {
                    final Listener l = listener;
                    if (l != null) main.post(l::onGattDisconnected);
                }
                if (started) {
                    advertising = false;
                    main.postDelayed(() -> { if (started && connectedDevice == null) startAdvertising(); }, 150);
                    setState(STATE_ADVERTISING, "正在等待电脑连接…");
                }
            }
        }

        @Override
        public void onMtuChanged(BluetoothDevice device, int newMtu) {
            mtu = Math.max(23, Math.min(517, newMtu));
            Log.i(TAG, "mtu=" + mtu);
            setState(subscribed ? STATE_SUBSCRIBED : STATE_CONNECTED,
                    subscribed ? "已连接，MTU " + mtu : "电脑已连上，等待订阅通知…");
        }

        @Override
        public void onCharacteristicWriteRequest(BluetoothDevice device, int requestId,
                                                 BluetoothGattCharacteristic characteristic, boolean preparedWrite,
                                                 boolean responseNeeded, int offset, byte[] value) {
            if (characteristic == null || !ProtocolCodec.RX_CHAR_UUID.equals(characteristic.getUuid().toString())) {
                if (responseNeeded) try { server.sendResponse(device, requestId, BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED, offset, null); } catch (Exception ignored) { }
                return;
            }
            if (preparedWrite) {
                if (responseNeeded) try { server.sendResponse(device, requestId, BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED, offset, null); } catch (Exception ignored) { }
                return;
            }
            if (responseNeeded) {
                try { server.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value); } catch (Exception ignored) { }
            }
            final byte[] data = value == null ? new byte[0] : value.clone();
            try {
                List<String> frames = assembler.feed(data);
                for (String json : frames) {
                    final Listener l = listener;
                    if (l != null) main.post(() -> l.onGattMessage(json));
                }
            } catch (IllegalArgumentException e) {
                Log.w(TAG, "bad frame: " + e.getMessage());
                assembler.reset();
            }
        }

        @Override
        public void onCharacteristicReadRequest(BluetoothDevice device, int requestId, int offset,
                                                BluetoothGattCharacteristic characteristic) {
            byte[] value = new byte[0];
            try { server.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value); }
            catch (Exception ignored) { }
        }

        @Override
        public void onDescriptorReadRequest(BluetoothDevice device, int requestId, int offset,
                                            BluetoothGattDescriptor descriptor) {
            byte[] value = BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE;
            if (descriptor != null && ProtocolCodec.CCCD_UUID.equals(descriptor.getUuid().toString()) && subscribed) {
                value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE;
            }
            try { server.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value); }
            catch (Exception ignored) { }
        }

        @Override
        public void onDescriptorWriteRequest(BluetoothDevice device, int requestId, BluetoothGattDescriptor descriptor,
                                             boolean preparedWrite, boolean responseNeeded, int offset, byte[] value) {
            boolean isCccd = descriptor != null && ProtocolCodec.CCCD_UUID.equals(descriptor.getUuid().toString());
            if (!isCccd || preparedWrite) {
                if (responseNeeded) try { server.sendResponse(device, requestId, BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED, offset, null); } catch (Exception ignored) { }
                return;
            }
            boolean enable = value != null && value.length >= 2
                    && (value[0] == BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE[0]
                    || value[0] == BluetoothGattDescriptor.ENABLE_INDICATION_VALUE[0]);
            if (responseNeeded) {
                try { server.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value); } catch (Exception ignored) { }
            }
            if (enable) {
                subscribed = true;
                setState(STATE_SUBSCRIBED, "电脑已订阅通知");
                final Listener l = listener;
                if (l != null) main.post(l::onGattReady);
            } else {
                subscribed = false;
            }
        }

        @Override
        public void onNotificationSent(BluetoothDevice device, int status) {
            GattServerManager.this.onNotificationSent(status);
        }
    }
}