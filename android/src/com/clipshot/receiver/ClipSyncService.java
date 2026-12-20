package com.clipshot.receiver;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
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
import android.widget.TextView;

import org.json.JSONObject;

public class ClipSyncService extends Service {
    public static final String ACTION_START = "com.clipshot.receiver.START";
    public static final String ACTION_STOP = "com.clipshot.receiver.STOP";
    public static final String ACTION_PULL = "com.clipshot.receiver.PULL";
    public static final String ACTION_RECOPY = "com.clipshot.receiver.RECOPY";
    public static final String ACTION_UPDATE_FLOAT = "com.clipshot.receiver.UPDATE_FLOAT";

    private static final String CHANNEL_ID = "clipshot_channel";
    private static final int NOTIF_ID = 1001;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private volatile boolean running = false;
    private volatile WsClient activeClient;
    private Thread workerThread;
    private String lastStatus = "等待连接...";

    private WindowManager windowManager;
    private TextView floatingView;
    private WindowManager.LayoutParams floatParams;

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
        windowManager = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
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
            ensureForeground("正在拉取最新图片...");
            triggerManualPull();
            return START_STICKY;
        }
        if (ACTION_RECOPY.equals(action)) {
            ClipFetcher.recopyLatestLocal(this);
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

        // ACTION_START or restart
        startForegroundAndLoop();
        return START_STICKY;
    }

    private void startForegroundAndLoop() {
        ensureForeground("正在连接 " + Prefs.getServer(this));
        Prefs.setServiceRunning(this, true);
        refreshFloatingOverlay();

        if (running) {
            // Restart socket so server address changes apply immediately
            WsClient old = activeClient;
            if (old != null) old.close();
            return;
        }
        running = true;
        workerThread = new Thread(this::wsLoop, "ClipShot-WS");
        workerThread.start();
    }

    private void ensureForeground(String text) {
        lastStatus = text;
        startForeground(NOTIF_ID, buildNotification(text));
    }

    private void updateNotification(String text) {
        lastStatus = text;
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.notify(NOTIF_ID, buildNotification(text));
        }
        ClipFetcher.broadcast(this, text, Prefs.getLastInfo(this));
    }

    private void triggerManualPull() {
        new Thread(() -> {
            ClipFetcher.FetchResult res = ClipFetcher.fetchAndCopy(
                    ClipSyncService.this,
                    Prefs.getServer(ClipSyncService.this),
                    true,
                    true
            );
            updateNotification(res.message);
        }, "ClipShot-Pull").start();
    }

    private void wsLoop() {
        while (running) {
            String addr = Prefs.normalizeAddr(Prefs.getServer(this));
            String host = addr;
            int port = 18765;
            int colon = addr.lastIndexOf(':');
            if (colon > 0) {
                host = addr.substring(0, colon);
                try {
                    port = Integer.parseInt(addr.substring(colon + 1));
                } catch (NumberFormatException ignored) {
                }
            }

            final String currentAddr = addr;
            WsClient client = new WsClient(host, port, "/ws", new WsClient.Listener() {
                @Override
                public void onOpen() {
                    updateNotification("已连接电脑 (" + currentAddr + ")，等待截图");
                }

                @Override
                public void onMessage(String text) {
                    try {
                        JSONObject obj = new JSONObject(text);
                        String type = obj.optString("type");
                        if ("image".equals(type)) {
                            String hash = obj.optString("hash", "");
                            if (!hash.isEmpty() && hash.equals(Prefs.getLastHash(ClipSyncService.this))) {
                                return;
                            }
                            ClipFetcher.FetchResult res = ClipFetcher.fetchAndCopy(
                                    ClipSyncService.this,
                                    currentAddr,
                                    true,
                                    false
                            );
                            if (res.ok) {
                                updateNotification(res.message);
                                flashFloatingText("已复制");
                            } else {
                                updateNotification(res.message);
                            }
                        }
                    } catch (Exception ignored) {
                    }
                }

                @Override
                public void onClose(String reason) {
                    if (running) {
                        updateNotification("未连接 (" + reason + ")，正在重连...");
                    }
                }
            });

            activeClient = client;
            client.runBlocking();

            if (!running) break;
            try {
                Thread.sleep(2500);
            } catch (InterruptedException e) {
                break;
            }
        }
    }

    private void stopEverything() {
        running = false;
        Prefs.setServiceRunning(this, false);
        WsClient c = activeClient;
        if (c != null) c.close();
        if (workerThread != null) workerThread.interrupt();
        removeFloatingOverlay();
        ClipFetcher.broadcast(this, "后台服务已停止", Prefs.getLastInfo(this));
    }

    private void refreshFloatingOverlay() {
        mainHandler.post(() -> {
            if (!Prefs.isFloatingEnabled(this) || !Settings.canDrawOverlays(this)) {
                removeFloatingOverlay();
                return;
            }
            if (floatingView != null) return;
            try {
                TextView btn = new TextView(this);
                btn.setText("拉图");
                btn.setTextColor(Color.WHITE);
                btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                btn.setGravity(Gravity.CENTER);
                int padH = dp(12);
                int padV = dp(8);
                btn.setPadding(padH, padV, padH, padV);

                GradientDrawable bg = new GradientDrawable();
                bg.setColor(0xDD2563EB);
                bg.setCornerRadius(dp(20));
                bg.setStroke(dp(1), 0x88FFFFFF);
                btn.setBackground(bg);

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
                floatParams.x = dp(16);
                floatParams.y = dp(180);

                btn.setOnTouchListener(new View.OnTouchListener() {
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
                                if (!moved) {
                                    triggerManualPull();
                                    flashFloatingText("拉取中");
                                }
                                return true;
                        }
                        return false;
                    }
                });

                floatingView = btn;
                windowManager.addView(floatingView, floatParams);
            } catch (Exception ignored) {
                floatingView = null;
            }
        });
    }

    private void flashFloatingText(String msg) {
        mainHandler.post(() -> {
            if (floatingView == null) return;
            floatingView.setText(msg);
            mainHandler.postDelayed(() -> {
                if (floatingView != null) {
                    floatingView.setText("拉图");
                }
            }, 1500);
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
                .setSmallIcon(R.drawable.ic_clip)
                .setContentTitle("ClipShot 截图同步")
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
                CHANNEL_ID, "ClipShot 后台接收", NotificationManager.IMPORTANCE_LOW);
        ch.setDescription("保持与电脑的截图推送连接");
        nm.createNotificationChannel(ch);
    }

    @Override
    public void onDestroy() {
        stopEverything();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
