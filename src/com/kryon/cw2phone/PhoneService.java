package com.kryon.cw2phone;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;

/** 前台服务：让 BLE GATT 服务在退出界面后继续等待/保持电脑连接。 */
public final class PhoneService extends Service {
    private static final String TAG = "CW2PhoneService";
    private static final String CHANNEL_ID = "cw2phone_link";
    private static final int NOTIFICATION_ID = 2102;

    private BroadcastReceiver bluetoothReceiver;

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
        // 后台保活时也持续检查预备铃 / 上课铃 / 下课铃
        try { CourseReminder.get(this).start(); } catch (Exception ignored) { }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        try {
            Notification notification = buildNotification();
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
            } else {
                startForeground(NOTIFICATION_ID, notification);
            }
        } catch (Exception e) {
            Log.w(TAG, "startForeground failed", e);
        }
        PhoneSession session = PhoneSession.get(this);
        if (!session.isStarted()) {
            session.startBridge();
        }
        registerBluetoothReceiver();
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        if (bluetoothReceiver != null) {
            try { unregisterReceiver(bluetoothReceiver); } catch (Exception ignored) { }
            bluetoothReceiver = null;
        }
        try {
            PhoneSession.get(this).stopBridge();
        } catch (Exception e) {
            Log.w(TAG, "stop session failed", e);
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel channel = new NotificationChannel(CHANNEL_ID, "课表同步后台服务", NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("在后台等待电脑上的 Class Widgets 2 连接");
        channel.setShowBadge(false);
        nm.createNotificationChannel(channel);
    }

    private Notification buildNotification() {
        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, flags);
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            b = new Notification.Builder(this, CHANNEL_ID);
        } else {
            b = new Notification.Builder(this);
        }
        b.setSmallIcon(R.drawable.ic_stat_class)
                .setContentTitle("CW2 课表")
                .setContentText("正在后台等待电脑连接")
                .setOngoing(true)
                .setContentIntent(pi);
        return b.build();
    }

    private void registerBluetoothReceiver() {
        if (bluetoothReceiver != null) return;
        bluetoothReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (intent == null || !BluetoothAdapter.ACTION_STATE_CHANGED.equals(intent.getAction())) return;
                int state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR);
                PhoneSession session = PhoneSession.get(PhoneService.this);
                if (state == BluetoothAdapter.STATE_ON) {
                    session.restartBridge();
                } else if (state == BluetoothAdapter.STATE_OFF) {
                    session.stopBridge();
                    session.notice("蓝牙已关闭");
                }
            }
        };
        IntentFilter filter = new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED);
        try { registerReceiver(bluetoothReceiver, filter); } catch (Exception e) { Log.w(TAG, "receiver failed", e); }
    }
}