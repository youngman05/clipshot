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
import android.widget.LinearLayout;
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

    private WindowManager windowManager;
    private LinearLayout floatingView;
    private View floatingDot;
    private TextView floatingLabel;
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

        startForegroundAndLoop();
        return START_STICKY;
    }

    private void startForegroundAndLoop() {
        String target = Prefs.getServer(this);
        Prefs.setServiceRunning(this, true);
        Prefs.setConnStatus(this, Prefs.STATE_CONNECTING, "正在连接 " + target);
        ensureForeground("正在连接 " + target);
        refreshFloatingOverlay();

        if (running) {
            WsClient old = activeClient;
            if (old != null) old.close();
            return;
        }
        running = true;
        workerThread = new Thread(this::wsLoop, "ClipShot-WS");
        workerThread.start();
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
        ClipFetcher.broadcast(this, text, Prefs.getLastInfo(this));
        updateFloatingDotColor(state);
    }

    private void triggerManualPull() {
        new Thread(() -> {
            ClipFetcher.FetchResult res = ClipFetcher.fetchAndCopy(
                    ClipSyncService.this,
                    Prefs.getServer(ClipSyncService.this),
                    true,
                    true
            );
            updateStatus(Prefs.getConnState(ClipSyncService.this), res.message);
            flashFloatingText(res.ok ? "已复制" : "失败");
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
                    updateStatus(Prefs.STATE_CONNECTED, "已连接 " + currentAddr);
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
                            updateStatus(Prefs.STATE_CONNECTED, res.message);
                            if (res.ok) {
                                flashFloatingText("已复制");
                            }
                        }
                    } catch (Exception ignored) {
                    }
                }

                @Override
                public void onClose(String reason) {
                    if (running) {
                        updateStatus(Prefs.STATE_CONNECTING, "重连中 · " + reason);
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
        Prefs.setConnStatus(this, Prefs.STATE_STOPPED, "后台服务已停止");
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
                                    triggerManualPull();
                                    flashFloatingText("拉取中");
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
