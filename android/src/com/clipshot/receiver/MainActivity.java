package com.clipshot.receiver;

import android.Manifest;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;

public class MainActivity extends Activity {
    private EditText serverInput;
    private TextView statusText;
    private TextView infoText;
    private ImageView previewImage;
    private CheckBox vibrateBox;
    private CheckBox galleryBox;
    private CheckBox floatingBox;

    private final BroadcastReceiver updateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String status = intent.getStringExtra(ClipFetcher.EXTRA_STATUS);
            String info = intent.getStringExtra(ClipFetcher.EXTRA_INFO);
            if (status != null) statusText.setText(status);
            if (info != null) infoText.setText(info);
            refreshPreview();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        buildUi();

        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 100);
            }
        }
        refreshPreview();
    }

    @Override
    protected void onResume() {
        super.onResume();
        IntentFilter filter = new IntentFilter(ClipFetcher.ACTION_UPDATED);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(updateReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(updateReceiver, filter);
        }
        floatingBox.setChecked(Prefs.isFloatingEnabled(this) && Settings.canDrawOverlays(this));
        infoText.setText(Prefs.getLastInfo(this));
        refreshPreview();
    }

    @Override
    protected void onPause() {
        super.onPause();
        try {
            unregisterReceiver(updateReceiver);
        } catch (Exception ignored) {
        }
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.parseColor("#F4F6FA"));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(22), dp(18), dp(24));
        scroll.addView(root);

        // Header
        TextView title = new TextView(this);
        title.setText("ClipShot 平板端");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        title.setTextColor(Color.parseColor("#111827"));
        title.getPaint().setFakeBoldText(true);
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText("电脑截图自动写入平板剪贴板，在享做笔记中长按粘贴即可插入");
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        sub.setTextColor(Color.parseColor("#6B7280"));
        root.addView(sub, lpWrap(0, 4, 0, 14));

        // Card: Connection
        LinearLayout connCard = makeCard();
        root.addView(connCard, lpMatchWrap(0, 0, 0, 12));

        connCard.addView(makeSectionTitle("电脑端服务地址"));

        serverInput = new EditText(this);
        serverInput.setSingleLine(true);
        serverInput.setText(Prefs.getServer(this));
        serverInput.setHint("例如 10.16.148.28:18765 或 127.0.0.1:18765");
        serverInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        connCard.addView(serverInput, lpMatchWrap(0, 6, 0, 8));

        // Preset buttons
        LinearLayout presets = new LinearLayout(this);
        presets.setOrientation(LinearLayout.HORIZONTAL);
        presets.addView(makeChip("USB线", "127.0.0.1:18765"), lpWeight(0, 0, 6, 0));
        presets.addView(makeChip("局域网", "192.168.1.100:18765"), lpWeight(0, 0, 6, 0));
        presets.addView(makeChip("Tailscale", "100.64.0.1:18765"), lpWeight(0, 0, 0, 0));
        connCard.addView(presets, lpMatchWrap(0, 0, 0, 10));

        // Main action buttons
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);

        Button startBtn = makePrimaryButton("启动后台接收", "#2563EB");
        startBtn.setOnClickListener(v -> {
            saveServer();
            Intent i = new Intent(this, ClipSyncService.class);
            i.setAction(ClipSyncService.ACTION_START);
            startForegroundService(i);
            statusText.setText("正在连接 " + Prefs.getServer(this) + "...");
        });
        actions.addView(startBtn, lpWeight(0, 0, 8, 0));

        Button stopBtn = makePrimaryButton("停止", "#6B7280");
        stopBtn.setOnClickListener(v -> {
            Intent i = new Intent(this, ClipSyncService.class);
            i.setAction(ClipSyncService.ACTION_STOP);
            startService(i);
            statusText.setText("已停止");
        });
        actions.addView(stopBtn, lpWrap(0, 0, 0, 0));
        connCard.addView(actions, lpMatchWrap(0, 0, 0, 8));

        Button pullBtn = makePrimaryButton("立即拉取最新图片并复制", "#059669");
        pullBtn.setOnClickListener(v -> {
            saveServer();
            statusText.setText("正在拉取...");
            new Thread(() -> {
                ClipFetcher.FetchResult res = ClipFetcher.fetchAndCopy(
                        getApplicationContext(),
                        Prefs.getServer(getApplicationContext()),
                        true,
                        true
                );
                runOnUiThread(() -> {
                    statusText.setText(res.message);
                    refreshPreview();
                });
            }).start();
        });
        connCard.addView(pullBtn, lpMatchWrap(0, 0, 0, 8));

        statusText = new TextView(this);
        statusText.setText(Prefs.isServiceRunning(this) ? "服务运行中" : "状态：未启动");
        statusText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        statusText.setTextColor(Color.parseColor("#1F2937"));
        connCard.addView(statusText, lpMatchWrap(0, 2, 0, 0));

        // Card: Options
        LinearLayout optCard = makeCard();
        root.addView(optCard, lpMatchWrap(0, 0, 0, 12));
        optCard.addView(makeSectionTitle("选项与享做笔记兼容"));

        vibrateBox = new CheckBox(this);
        vibrateBox.setText("收到新截图并写入剪贴板时轻震提示");
        vibrateBox.setChecked(Prefs.isVibrate(this));
        vibrateBox.setOnCheckedChangeListener((b, c) -> Prefs.setVibrate(this, c));
        optCard.addView(vibrateBox, lpMatchWrap(0, 4, 0, 2));

        galleryBox = new CheckBox(this);
        galleryBox.setText("相册兼容 URI 模式（若享做笔记粘贴失败时开启）");
        galleryBox.setChecked(Prefs.isGalleryUri(this));
        galleryBox.setOnCheckedChangeListener((b, c) -> Prefs.setGalleryUri(this, c));
        optCard.addView(galleryBox, lpMatchWrap(0, 0, 0, 2));

        floatingBox = new CheckBox(this);
        floatingBox.setText("显示桌面悬浮球「拉图」（可在笔记上方一键拉图）");
        floatingBox.setChecked(Prefs.isFloatingEnabled(this));
        floatingBox.setOnCheckedChangeListener((b, checked) -> {
            if (checked && !Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "请先授予悬浮窗权限", Toast.LENGTH_SHORT).show();
                Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName()));
                startActivity(intent);
                floatingBox.setChecked(false);
                return;
            }
            Prefs.setFloatingEnabled(this, checked);
            Intent i = new Intent(this, ClipSyncService.class);
            i.setAction(ClipSyncService.ACTION_UPDATE_FLOAT);
            startForegroundService(i);
        });
        optCard.addView(floatingBox, lpMatchWrap(0, 0, 0, 6));

        LinearLayout permRow = new LinearLayout(this);
        permRow.setOrientation(LinearLayout.HORIZONTAL);
        Button batteryBtn = makeOutlineButton("关闭省电限制");
        batteryBtn.setOnClickListener(v -> requestIgnoreBattery());
        permRow.addView(batteryBtn, lpWeight(0, 0, 8, 0));

        Button overlayBtn = makeOutlineButton("悬浮窗权限");
        overlayBtn.setOnClickListener(v -> {
            Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        });
        permRow.addView(overlayBtn, lpWeight(0, 0, 0, 0));
        optCard.addView(permRow, lpMatchWrap(0, 4, 0, 0));

        // Card: Preview
        LinearLayout prevCard = makeCard();
        root.addView(prevCard, lpMatchWrap(0, 0, 0, 0));
        prevCard.addView(makeSectionTitle("最新接收截图"));

        infoText = new TextView(this);
        infoText.setText(Prefs.getLastInfo(this));
        infoText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        infoText.setTextColor(Color.parseColor("#6B7280"));
        prevCard.addView(infoText, lpMatchWrap(0, 4, 0, 8));

        previewImage = new ImageView(this);
        previewImage.setAdjustViewBounds(true);
        previewImage.setMaxHeight(dp(260));
        previewImage.setScaleType(ImageView.ScaleType.FIT_CENTER);
        previewImage.setBackgroundColor(Color.parseColor("#EEF2F7"));
        prevCard.addView(previewImage, lpMatchWrap(0, 0, 0, 8));

        Button recopyBtn = makeOutlineButton("重新写入本地这张图片到剪贴板");
        recopyBtn.setOnClickListener(v -> ClipFetcher.recopyLatestLocal(this));
        prevCard.addView(recopyBtn, lpMatchWrap(0, 0, 0, 0));

        setContentView(scroll);
    }

    private void saveServer() {
        String normalized = Prefs.normalizeAddr(serverInput.getText().toString());
        Prefs.setServer(this, normalized);
        serverInput.setText(normalized);
    }

    private void refreshPreview() {
        File latest = new File(ClipFileProvider.getStorageDir(this), ClipFetcher.LATEST_FILE_NAME);
        if (!latest.exists()) {
            previewImage.setImageDrawable(null);
            return;
        }
        Bitmap bmp = BitmapFactory.decodeFile(latest.getAbsolutePath());
        if (bmp != null) {
            previewImage.setImageBitmap(bmp);
        }
    }

    private void requestIgnoreBattery() {
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm != null && !pm.isIgnoringBatteryOptimizations(getPackageName())) {
            try {
                Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
                i.setData(Uri.parse("package:" + getPackageName()));
                startActivity(i);
            } catch (Exception e) {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            }
        } else {
            Toast.makeText(this, "已在省电白名单中", Toast.LENGTH_SHORT).show();
        }
    }

    private LinearLayout makeCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.WHITE);
        bg.setCornerRadius(dp(12));
        bg.setStroke(dp(1), Color.parseColor("#E5E7EB"));
        card.setBackground(bg);
        return card;
    }

    private TextView makeSectionTitle(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        tv.setTextColor(Color.parseColor("#111827"));
        tv.getPaint().setFakeBoldText(true);
        return tv;
    }

    private Button makeChip(String label, String addr) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        b.setTextColor(Color.parseColor("#1D4ED8"));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#EFF6FF"));
        bg.setCornerRadius(dp(8));
        bg.setStroke(dp(1), Color.parseColor("#BFDBFE"));
        b.setBackground(bg);
        b.setPadding(dp(8), dp(6), dp(8), dp(6));
        b.setMinimumHeight(dp(36));
        b.setOnClickListener(v -> {
            serverInput.setText(addr);
            Prefs.setServer(this, addr);
        });
        return b;
    }

    private Button makePrimaryButton(String label, String colorHex) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor(colorHex));
        bg.setCornerRadius(dp(8));
        b.setBackground(bg);
        b.setPadding(dp(14), dp(10), dp(14), dp(10));
        b.setGravity(Gravity.CENTER);
        return b;
    }

    private Button makeOutlineButton(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(Color.parseColor("#374151"));
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#F9FAFB"));
        bg.setCornerRadius(dp(8));
        bg.setStroke(dp(1), Color.parseColor("#D1D5DB"));
        b.setBackground(bg);
        b.setPadding(dp(10), dp(8), dp(10), dp(8));
        return b;
    }

    private LinearLayout.LayoutParams lpMatchWrap(int l, int t, int r, int b) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(l), dp(t), dp(r), dp(b));
        return lp;
    }

    private LinearLayout.LayoutParams lpWrap(int l, int t, int r, int b) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(l), dp(t), dp(r), dp(b));
        return lp;
    }

    private LinearLayout.LayoutParams lpWeight(int l, int t, int r, int b) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(l), dp(t), dp(r), dp(b));
        return lp;
    }

    private int dp(int v) {
        return (int) TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }
}
