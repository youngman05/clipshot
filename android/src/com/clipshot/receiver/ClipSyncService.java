package com.clipshot.receiver;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

public class ClipSyncService extends Service {
    public static final String ACTION_START = "com.clipshot.receiver.START";
    public static final String ACTION_STOP = "com.clipshot.receiver.STOP";
    public static final String ACTION_PULL = "com.clipshot.receiver.PULL";
    public static final String ACTION_RECOPY = "com.clipshot.receiver.RECOPY";
    public static final String ACTION_UPDATE_FLOAT = "com.clipshot.receiver.UPDATE_FLOAT";

    private static final String CHANNEL_ID = "clipshot_bt_channel";
    private static final int NOTIF_ID = 1001;
    public static volatile boolean isAlive = false;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private volatile boolean running = false;
    private volatile BtClient activeClient;
    private volatile boolean connected = false;
    private volatile long lastPongAt = 0L;
    private Thread workerThread;
    private Thread heartbeatThread;

    private volatile JSONObject pendingMeta;
    private boolean btReceiverRegistered = false;

    private WindowManager windowManager;
    private LinearLayout floatingView;
    private View floatingDot;
    private TextView floatingLabel;
    private WindowManager.LayoutParams floatParams;

    private final BroadcastReceiver btStateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (!BluetoothAdapter.ACTION_STATE_CHANGED.equals(intent.getAction())) return;
            int state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR);
            if (state == BluetoothAdapter.STATE_ON && running) {
                updateStatus(Prefs.STATE_CONNECTING, "蓝牙已开启，正在自动连接...");
                BtClient c = activeClient;
                if (c != null) c.close();
            } else if (state == BluetoothAdapter.STATE_OFF || state == BluetoothAdapter.STATE_TURNING_OFF) {
                updateStatus(Prefs.STATE_CONNECTING, "平板蓝牙已关闭，等待重新开启...");
                BtClient c = activeClient;
                if (c != null) c.close();
            }
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        isAlive = true;
        createChannel();
        windowManager = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        registerBtReceiver();
    }

    private void registerBtReceiver() {
        if (btReceiverRegistered) return;
        IntentFilter filter = new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(btStateReceiver, filter, Context.RECEIVER_EXPORTED);
        } else {
            registerReceiver(btStateReceiver, filter);
        }
        btReceiverRegistered = true;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = (intent != null) ? intent.getAction() : ACTION_START;
        if (ACTION_STOP.equals(action)) {
            stopEverything();
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_PULL.equals(action)) {
            if (!running) {
                startForegroundAndLoop();
            } else {
                requestPullLatest();
            }
            return START_STICKY;
        }
        if (ACTION_RECOPY.equals(action)) {
            ClipWriter.recopyLatestLocal(this);
            return START_STICKY;
        }
        if (ACTION_UPDATE_FLOAT.equals(action)) {
            if (!running) {
                startForegroundAndLoop();
            } else {
                refreshFloatingOverlay();
            }
            return START_STICKY;
        }

        startForegroundAndLoop();
        return START_STICKY;
    }

    private void startForegroundAndLoop() {
        Prefs.setServiceRunning(this, true);
        String name = Prefs.getBtName(this);
        String msg = name.isEmpty() ? "正在自动搜索已配对电脑..." : ("正在蓝牙连接 " + name + "...");
        Prefs.setConnStatus(this, Prefs.STATE_CONNECTING, msg);
        ensureForeground(msg);
        refreshFloatingOverlay();

        if (running) {
            // Reconnect immediately if user switched paired PC or channel
            BtClient old = activeClient;
            if (old != null) old.close();
            return;
        }
        running = true;
        workerThread = new Thread(this::btLoop, "ClipShot-BT");
        workerThread.start();
        heartbeatThread = new Thread(this::heartbeatLoop, "ClipShot-HB");
        heartbeatThread.start();
    }

    private void requestPullLatest() {
        new Thread(() -> {
            BtClient c = activeClient;
            if (connected && c != null && c.sendJson("{\"type\":\"pull_latest\"}")) {
                flashFloatingText("拉取中");
            } else {
                mainHandler.post(() -> Toast.makeText(
                        ClipSyncService.this, "蓝牙未连接，正在重连电脑...", Toast.LENGTH_SHORT).show());
                if (c != null) c.close();
            }
        }, "ClipShot-Pull").start();
    }

    private boolean hasBtPermission() {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.S
                || checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
    }

    @SuppressWarnings("MissingPermission")
    private List<BluetoothDevice> candidateDevices(BluetoothAdapter adapter) {
        List<BluetoothDevice> list = new ArrayList<>();
        String savedAddr = Prefs.getBtAddress(this);
        Set<BluetoothDevice> bonded = adapter.getBondedDevices();
        if (bonded == null || bonded.isEmpty()) return list;

        if (!savedAddr.isEmpty()) {
            for (BluetoothDevice d : bonded) {
                if (savedAddr.equalsIgnoreCase(d.getAddress())) {
                    list.add(d);
                    return list; // Strictly try the chosen PC when explicitly selected
                }
            }
        }
        // Auto-probe computers first, then remaining paired devices
        List<BluetoothDevice> others = new ArrayList<>();
        for (BluetoothDevice d : bonded) {
            BluetoothClass cls = d.getBluetoothClass();
            if (cls != null && cls.getMajorDeviceClass() == BluetoothClass.Device.Major.COMPUTER) {
                list.add(d);
            } else {
                others.add(d);
            }
        }
        if (list.isEmpty()) {
            list.addAll(others);
        }
        return list;
    }

    @SuppressWarnings("MissingPermission")
    private void btLoop() {
        while (running) {
            if (!hasBtPermission()) {
                updateStatus(Prefs.STATE_CONNECTING, "请在 App 中授予「附近设备/蓝牙」权限");
                sleepQuietly(3000);
                continue;
            }
            BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
            if (adapter == null) {
                updateStatus(Prefs.STATE_STOPPED, "设备不支持蓝牙");
                break;
            }
            if (!adapter.isEnabled()) {
                updateStatus(Prefs.STATE_CONNECTING, "平板蓝牙未开启，等待开启后自动连接...");
                sleepQuietly(3000);
                continue;
            }

            List<BluetoothDevice> targets = candidateDevices(adapter);
            if (targets.isEmpty()) {
                updateStatus(Prefs.STATE_CONNECTING, "未找到已配对电脑，请先在系统蓝牙中配对");
                sleepQuietly(4000);
                continue;
            }

            int channel = Prefs.getBtChannel(this);
            boolean reachedAny = false;

            for (BluetoothDevice dev : targets) {
                if (!running) break;
                final String devAddr = dev.getAddress();
                final String devName = (dev.getName() != null && !dev.getName().isEmpty()) ? dev.getName() : devAddr;
                updateStatus(Prefs.STATE_CONNECTING, "正在连接 " + devName + " (通道 " + channel + ")...");

                final boolean[] opened = {false};
                BtClient client = new BtClient(adapter, devAddr, channel, new BtClient.Listener() {
                    @Override
                    public void onOpen() {
                        opened[0] = true;
                        connected = true;
                        lastPongAt = System.currentTimeMillis();
                        // Remember automatically discovered PC
                        if (Prefs.getBtAddress(ClipSyncService.this).isEmpty()) {
                            Prefs.setBtDevice(ClipSyncService.this, devAddr, devName);
                        }
                        updateStatus(Prefs.STATE_CONNECTED, "已连接 " + devName);
                    }

                    @Override
                    public void onJson(String jsonText) {
                        try {
                            JSONObject obj = new JSONObject(jsonText);
                            String type = obj.optString("type");
                            if ("pong".equals(type)) {
                                lastPongAt = System.currentTimeMillis();
                            } else if ("hello".equals(type)) {
                                String pcName = obj.optString("name", devName);
                                if (!pcName.isEmpty()) {
                                    Prefs.setBtDevice(ClipSyncService.this, devAddr, pcName);
                                    updateStatus(Prefs.STATE_CONNECTED, "已连接 " + pcName);
                                }
                            } else if ("image_meta".equals(type)) {
                                pendingMeta = obj;
                            } else if ("no_image".equals(type)) {
                                mainHandler.post(() -> Toast.makeText(
                                        ClipSyncService.this, "电脑端暂无截图", Toast.LENGTH_SHORT).show());
                            }
                        } catch (Exception ignored) {
                        }
                    }

                    @Override
                    public void onImage(byte[] pngBytes) {
                        JSONObject meta = pendingMeta;
                        pendingMeta = null;
                        String hash = (meta != null) ? meta.optString("hash", "") : "";
                        int w = (meta != null) ? meta.optInt("width", 0) : 0;
                        int h = (meta != null) ? meta.optInt("height", 0) : 0;
                        String msg = ClipWriter.saveAndCopy(
                                ClipSyncService.this, pngBytes, hash, w, h, true, false);
                        if (msg != null) {
                            updateStatus(Prefs.STATE_CONNECTED, msg);
                            flashFloatingText("已复制");
                        }
                    }

                    @Override
                    public void onClose(String reason) {
                        connected = false;
                        pendingMeta = null;
                        if (running && opened[0]) {
                            updateStatus(Prefs.STATE_CONNECTING, "连接断开，正在重连...");
                        }
                    }
                });

                activeClient = client;
                client.runBlocking();
                connected = false;

                if (opened[0]) {
                    reachedAny = true;
                    break;
                }
            }

            if (!running) break;
            if (!reachedAny) {
                updateStatus(Prefs.STATE_CONNECTING, "未连上电脑端 ClipShot，3 秒后自动重试...");
            }
            sleepQuietly(3000);
        }
    }

    private void heartbeatLoop() {
        while (running) {
            sleepQuietly(15000);
            if (!running) break;
            BtClient c = activeClient;
            if (connected && c != null) {
                if (System.currentTimeMillis() - lastPongAt > 40000L) {
                    c.close();
                } else {
                    c.sendJson("{\"type\":\"ping\"}");
                }
            }
        }
    }

    private void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
        }
    }

    private void ensureForeground(String text) {
        startForeground(NOTIF_ID, buildNotification(text));
    }

    private void updateStatus(String state, String text) {
        Prefs.setConnStatus(this, state, text);
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.notify(NOTIF_ID, buildNotification(text));
        }
        ClipWriter.broadcast(this, text, Prefs.getLastInfo(this));
        updateFloatingDotColor(state);
    }

    private void stopEverything() {
        running = false;
        connected = false;
        Prefs.setServiceRunning(this, false);
        Prefs.setConnStatus(this, Prefs.STATE_STOPPED, "后台蓝牙服务已停止");
        BtClient c = activeClient;
        if (c != null) c.close();
        if (workerThread != null) workerThread.interrupt();
        if (heartbeatThread != null) heartbeatThread.interrupt();
        removeFloatingOverlay();
        ClipWriter.broadcast(this, "后台蓝牙服务已停止", Prefs.getLastInfo(this));
    }

    private void refreshFloatingOverlay() {
        mainHandler.post(() -> {
            if (!Prefs.isFloatingEnabled(this) || !Settings.canDrawOverlays(this)) {
                removeFloatingOverlay();
                return;
            }
            if (floatingView != null) {
                updateFloatingDotColor(Prefs.getConnState(this));
                return;
            }
            try {
                LinearLayout pill = new LinearLayout(this);
                pill.setOrientation(LinearLayout.HORIZONTAL);
                pill.setGravity(Gravity.CENTER_VERTICAL);
                pill.setPadding(dp(12), dp(8), dp(14), dp(8));
                pill.setElevation(dp(6));

                GradientDrawable bg = new GradientDrawable();
                bg.setColor(0xF0FFFFFF);
                bg.setCornerRadius(dp(24));
                bg.setStroke(dp(1), 0xFFE2E8F0);
                pill.setBackground(bg);

                View dot = new View(this);
                LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(8), dp(8));
                dotLp.setMargins(0, 0, dp(7), 0);
                pill.addView(dot, dotLp);

                TextView label = new TextView(this);
                label.setText("拉图");
                label.setTextColor(Color.parseColor("#0F172A"));
                label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                label.getPaint().setFakeBoldText(true);
                pill.addView(label);

                floatingView = pill;
                floatingDot = dot;
                floatingLabel = label;
                updateFloatingDotColor(Prefs.getConnState(this));

                int overlayType = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                        ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_PHONE;

                floatParams = new WindowManager.LayoutParams(
                        WindowManager.LayoutParams.WRAP_CONTENT,
                        WindowManager.LayoutParams.WRAP_CONTENT,
                        overlayType,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                        PixelFormat.TRANSLUCENT
                );
                floatParams.gravity = Gravity.TOP | Gravity.END;
                floatParams.x = dp(18);
                floatParams.y = dp(180);

                pill.setOnTouchListener(new View.OnTouchListener() {
                    private int initialX, initialY;
                    private float touchX, touchY;
                    private boolean moved;

                    @Override
                    public boolean onTouch(View v, MotionEvent event) {
                        switch (event.getAction()) {
                            case MotionEvent.ACTION_DOWN:
                                initialX = floatParams.x;
                                initialY = floatParams.y;
                                touchX = event.getRawX();
                                touchY = event.getRawY();
                                moved = false;
                                pill.setAlpha(0.85f);
                                return true;
                            case MotionEvent.ACTION_MOVE:
                                float dx = touchX - event.getRawX();
                                float dy = event.getRawY() - touchY;
                                if (Math.abs(dx) > dp(6) || Math.abs(dy) > dp(6)) {
                                    moved = true;
                                }
                                if (moved && floatingView != null) {
                                    floatParams.x = Math.max(0, initialX + (int) dx);
                                    floatParams.y = Math.max(dp(24), initialY + (int) dy);
                                    windowManager.updateViewLayout(floatingView, floatParams);
                                }
                                return true;
                            case MotionEvent.ACTION_UP:
                            case MotionEvent.ACTION_CANCEL:
                                pill.setAlpha(1.0f);
                                if (!moved && event.getAction() == MotionEvent.ACTION_UP) {
                                    requestPullLatest();
                                }
                                return true;
                        }
                        return false;
                    }
                });

                windowManager.addView(floatingView, floatParams);
            } catch (Exception ignored) {
                floatingView = null;
            }
        });
    }

    private void updateFloatingDotColor(String state) {
        mainHandler.post(() -> {
            if (floatingDot == null) return;
            int color = Color.parseColor("#94A3B8");
            if (Prefs.STATE_CONNECTED.equals(state)) color = Color.parseColor("#10B981");
            else if (Prefs.STATE_CONNECTING.equals(state)) color = Color.parseColor("#F59E0B");
            GradientDrawable d = new GradientDrawable();
            d.setShape(GradientDrawable.OVAL);
            d.setColor(color);
            floatingDot.setBackground(d);
        });
    }

    private void flashFloatingText(String msg) {
        mainHandler.post(() -> {
            if (floatingLabel == null) return;
            floatingLabel.setText(msg);
            mainHandler.postDelayed(() -> {
                if (floatingLabel != null) {
                    floatingLabel.setText("拉图");
                }
            }, 1400);
        });
    }

    private void removeFloatingOverlay() {
        mainHandler.post(() -> {
            if (floatingView != null) {
                try {
                    windowManager.removeView(floatingView);
                } catch (Exception ignored) {
                }
                floatingView = null;
                floatingDot = null;
                floatingLabel = null;
            }
        });
    }

    private int dp(int v) {
        return (int) TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    private Notification buildNotification(String text) {
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;

        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent openPi = PendingIntent.getActivity(this, 0, openIntent, piFlags);

        Intent pullIntent = new Intent(this, ClipSyncService.class);
        pullIntent.setAction(ACTION_PULL);
        PendingIntent pullPi = PendingIntent.getService(this, 1, pullIntent, piFlags);

        Intent stopIntent = new Intent(this, ClipSyncService.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(this, 2, stopIntent, piFlags);

        return new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notif)
                .setColor(Color.parseColor("#2563EB"))
                .setContentTitle("ClipShot 蓝牙截图同步")
                .setContentText(text)
                .setContentIntent(openPi)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(new Notification.Action.Builder(null, "拉取最新", pullPi).build())
                .addAction(new Notification.Action.Builder(null, "停止", stopPi).build())
                .build();
    }

    private void createChannel() {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel ch = new NotificationChannel(
                CHANNEL_ID, "ClipShot 蓝牙同步", NotificationManager.IMPORTANCE_LOW);
        ch.setDescription("保持与电脑的蓝牙截图推送连接");
        nm.createNotificationChannel(ch);
    }

    @Override
    public void onDestroy() {
        isAlive = false;
        if (btReceiverRegistered) {
            try {
                unregisterReceiver(btStateReceiver);
            } catch (Exception ignored) {
            }
            btReceiverRegistered = false;
        }
        stopEverything();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
