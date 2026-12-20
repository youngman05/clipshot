package com.clipshot.receiver;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

public class MainActivity extends Activity {
    private static final int REQ_PERMISSIONS = 100;

    private static final int BG_PAGE = Color.parseColor("#F2F4F8");
    private static final int BG_CARD = Color.WHITE;
    private static final int BORDER_CARD = Color.parseColor("#E5E9F2");
    private static final int BG_INPUT = Color.parseColor("#F8FAFC");
    private static final int TEXT_PRIMARY = Color.parseColor("#0F172A");
    private static final int TEXT_SECONDARY = Color.parseColor("#475569");
    private static final int TEXT_MUTED = Color.parseColor("#64748B");
    private static final int ACCENT = Color.parseColor("#2563EB");
    private static final int ACCENT_SOFT = Color.parseColor("#EFF6FF");
    private static final int ACCENT_BORDER = Color.parseColor("#BFDBFE");
    private static final int EMERALD = Color.parseColor("#059669");
    private static final int EMERALD_SOFT = Color.parseColor("#ECFDF5");
    private static final int EMERALD_BORDER = Color.parseColor("#A7F3D0");
    private static final int AMBER = Color.parseColor("#D97706");
    private static final int AMBER_SOFT = Color.parseColor("#FFFBEB");
    private static final int SLATE = Color.parseColor("#64748B");
    private static final int SLATE_SOFT = Color.parseColor("#F1F5F9");
    private static final int DANGER = Color.parseColor("#DC2626");
    private static final int DANGER_SOFT = Color.parseColor("#FEF2F2");

    private View statusDot;
    private TextView statusPillText;
    private LinearLayout statusPill;
    private TextView connDetailText;
    private TextView boundDeviceText;
    private TextView channelPill;
    private LinearLayout pairedListContainer;
    private TextView dimsChip;
    private TextView sizeChip;
    private TextView timeChip;
    private ImageView previewImage;
    private LinearLayout emptyPlaceholder;
    private ToggleView vibrateSwitch;
    private ToggleView gallerySwitch;
    private ToggleView floatingSwitch;
    private TextView btPermBadge;
    private TextView batteryBadge;
    private TextView overlayBadge;
    private Button mainToggleBtn;

    private final BroadcastReceiver updateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            refreshStatusUi();
            refreshPairedDevices();
            refreshPreview();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        buildUi();
        requestNeededPermissions();

        // Always ensure live Bluetooth service starts cleanly on launch (ignores stale v1 prefs)
        if (hasBtPermission() && !ClipSyncService.isAlive) {
            Prefs.setConnStatus(this, Prefs.STATE_CONNECTING, "正在启动蓝牙自动连接...");
            startBtService();
        }

        refreshStatusUi();
        refreshPermissionsUi();
        refreshPairedDevices();
        refreshPreview();
    }

    @Override
    protected void onResume() {
        super.onResume();
        IntentFilter filter = new IntentFilter(ClipWriter.ACTION_UPDATED);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(updateReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(updateReceiver, filter);
        }
        floatingSwitch.setChecked(Prefs.isFloatingEnabled(this) && Settings.canDrawOverlays(this), false);
        refreshStatusUi();
        refreshPermissionsUi();
        refreshPairedDevices();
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

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_PERMISSIONS) return;
        refreshPermissionsUi();
        refreshPairedDevices();
        if (hasBtPermission() && !ClipSyncService.isAlive) {
            startBtService();
        }
    }

    private boolean hasBtPermission() {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.S
                || checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestNeededPermissions() {
        List<String> req = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                req.add(Manifest.permission.BLUETOOTH_CONNECT);
            }
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) {
                req.add(Manifest.permission.BLUETOOTH_SCAN);
            }
        }
        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                req.add(Manifest.permission.POST_NOTIFICATIONS);
            }
        }
        if (!req.isEmpty()) {
            requestPermissions(req.toArray(new String[0]), REQ_PERMISSIONS);
        }
    }

    private void startBtService() {
        Intent i = new Intent(this, ClipSyncService.class);
        i.setAction(ClipSyncService.ACTION_START);
        startForegroundService(i);
        Prefs.setServiceRunning(this, true);
        refreshStatusUi();
    }

    private void stopBtService() {
        Intent i = new Intent(this, ClipSyncService.class);
        i.setAction(ClipSyncService.ACTION_STOP);
        startService(i);
        Prefs.setServiceRunning(this, false);
        Prefs.setConnStatus(this, Prefs.STATE_STOPPED, "后台蓝牙服务已停止");
        refreshStatusUi();
    }

    private void buildUi() {
        boolean isWide = getResources().getConfiguration().screenWidthDp >= 640;

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG_PAGE);
        scroll.setFillViewport(true);

        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        int padH = dp(isWide ? 28 : 18);
        int padV = dp(isWide ? 24 : 18);
        outer.setPadding(padH, padV, padH, dp(28));
        scroll.addView(outer);

        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        outer.addView(container, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        container.addView(buildHeader(), lpMatchWrap(0, 0, 0, 18));

        LinearLayout leftCol = new LinearLayout(this);
        leftCol.setOrientation(LinearLayout.VERTICAL);
        leftCol.addView(buildBluetoothCard(), lpMatchWrap(0, 0, 0, 16));
        leftCol.addView(buildOptionsCard(), lpMatchWrap(0, 0, 0, 0));

        LinearLayout rightCol = new LinearLayout(this);
        rightCol.setOrientation(LinearLayout.VERTICAL);
        rightCol.addView(buildPreviewCard(isWide), lpMatchWrap(0, 0, 0, isWide ? 16 : 0));
        if (isWide) {
            rightCol.addView(buildQuickGuideCard(), lpMatchWrap(0, 0, 0, 0));
        }

        if (isWide) {
            LinearLayout columns = new LinearLayout(this);
            columns.setOrientation(LinearLayout.HORIZONTAL);
            columns.setGravity(Gravity.TOP);

            LinearLayout.LayoutParams leftLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.96f);
            leftLp.setMargins(0, 0, dp(18), 0);
            columns.addView(leftCol, leftLp);

            LinearLayout.LayoutParams rightLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.12f);
            columns.addView(rightCol, rightLp);

            container.addView(columns, lpMatchWrap(0, 0, 0, 0));
        } else {
            container.addView(leftCol, lpMatchWrap(0, 0, 0, 16));
            container.addView(rightCol, lpMatchWrap(0, 0, 0, 0));
        }

        setContentView(scroll);
    }

    private View buildHeader() {
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.ic_clip);
        logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        logo.setElevation(dp(3));
        LinearLayout.LayoutParams logoLp = new LinearLayout.LayoutParams(dp(46), dp(46));
        logoLp.setMargins(0, 0, dp(14), 0);
        header.addView(logo, logoLp);

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);

        TextView title = new TextView(this);
        title.setText("ClipShot");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 23);
        title.setTextColor(TEXT_PRIMARY);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        titles.addView(title);

        TextView sub = new TextView(this);
        sub.setText("蓝牙自动直连 · 电脑截图秒传平板剪贴板");
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        sub.setTextColor(TEXT_MUTED);
        titles.addView(sub, lpWrap(0, 1, 0, 0));

        header.addView(titles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        statusPill = new LinearLayout(this);
        statusPill.setOrientation(LinearLayout.HORIZONTAL);
        statusPill.setGravity(Gravity.CENTER_VERTICAL);
        statusPill.setPadding(dp(12), dp(7), dp(14), dp(7));

        statusDot = new View(this);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(8), dp(8));
        dotLp.setMargins(0, 0, dp(7), 0);
        statusPill.addView(statusDot, dotLp);

        statusPillText = new TextView(this);
        statusPillText.setText("未启动");
        statusPillText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        statusPillText.setTypeface(Typeface.DEFAULT_BOLD);
        statusPill.addView(statusPillText);

        header.addView(statusPill, lpWrap(8, 0, 0, 0));
        return header;
    }

    private View buildBluetoothCard() {
        LinearLayout card = makeCard();

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(makeSectionTitle("蓝牙自动连接"),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        channelPill = makeMetaPill("通道 " + Prefs.getBtChannel(this));
        channelPill.setOnClickListener(v -> showChannelDialog());
        head.addView(channelPill, lpWrap(0, 0, 0, 0));
        card.addView(head, lpMatchWrap(0, 0, 0, 6));

        boundDeviceText = new TextView(this);
        boundDeviceText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        boundDeviceText.setTextColor(TEXT_MUTED);
        card.addView(boundDeviceText, lpMatchWrap(0, 0, 0, 10));

        // Paired Bluetooth device list
        pairedListContainer = new LinearLayout(this);
        pairedListContainer.setOrientation(LinearLayout.VERTICAL);
        card.addView(pairedListContainer, lpMatchWrap(0, 0, 0, 10));

        // Helper chips row
        LinearLayout helperRow = new LinearLayout(this);
        helperRow.setOrientation(LinearLayout.HORIZONTAL);

        Button refreshChip = makeSoftChip("刷新设备", TEXT_SECONDARY, SLATE_SOFT, BORDER_CARD);
        refreshChip.setOnClickListener(v -> {
            if (!hasBtPermission()) {
                requestNeededPermissions();
                return;
            }
            refreshPairedDevices();
            Toast.makeText(this, "已刷新已配对蓝牙设备", Toast.LENGTH_SHORT).show();
        });
        helperRow.addView(refreshChip, lpWeight(0, 0, 6, 0));

        Button sysBtChip = makeSoftChip("系统蓝牙设置", ACCENT, ACCENT_SOFT, ACCENT_BORDER);
        sysBtChip.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)));
        helperRow.addView(sysBtChip, lpWeight(6, 0, 0, 0));
        card.addView(helperRow, lpMatchWrap(0, 0, 0, 14));

        // Main actions
        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);

        mainToggleBtn = makeFilledButton("自动连接电脑", ACCENT, 12);
        mainToggleBtn.setOnClickListener(v -> {
            if (!hasBtPermission()) {
                requestNeededPermissions();
                return;
            }
            startBtService();
        });
        btnRow.addView(mainToggleBtn, lpWeight(0, 0, 8, 0));

        Button stopBtn = makeSoftActionButton("断开", DANGER, DANGER_SOFT, Color.parseColor("#FECACA"));
        stopBtn.setMinWidth(dp(84));
        stopBtn.setMinimumWidth(dp(84));
        stopBtn.setOnClickListener(v -> stopBtService());
        btnRow.addView(stopBtn, lpWrap(0, 0, 0, 0));
        card.addView(btnRow, lpMatchWrap(0, 0, 0, 10));

        Button pullBtn = makeSoftActionButton("拉取最新截图并复制", EMERALD, EMERALD_SOFT, EMERALD_BORDER);
        pullBtn.setOnClickListener(v -> {
            Intent i = new Intent(this, ClipSyncService.class);
            i.setAction(ClipSyncService.ACTION_PULL);
            startForegroundService(i);
        });
        card.addView(pullBtn, lpMatchWrap(0, 0, 0, 10));

        connDetailText = new TextView(this);
        connDetailText.setText("后台蓝牙服务未启动");
        connDetailText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        connDetailText.setTextColor(TEXT_MUTED);
        card.addView(connDetailText, lpMatchWrap(2, 0, 0, 0));

        return card;
    }

    @SuppressWarnings("MissingPermission")
    private void refreshPairedDevices() {
        pairedListContainer.removeAllViews();
        String savedAddr = Prefs.getBtAddress(this);
        String savedName = Prefs.getBtName(this);
        channelPill.setText("通道 " + Prefs.getBtChannel(this));

        if (!savedAddr.isEmpty()) {
            boundDeviceText.setText("当前绑定：" + (savedName.isEmpty() ? savedAddr : savedName) + "  (" + savedAddr + ")");
        } else {
            boundDeviceText.setText("未绑定设备：点击下方已配对电脑，或启动后自动探测");
        }

        if (!hasBtPermission()) {
            pairedListContainer.addView(makeEmptyDeviceHint("请先授予「附近设备 / 蓝牙」权限"));
            return;
        }
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter == null) {
            pairedListContainer.addView(makeEmptyDeviceHint("当前平板不支持蓝牙"));
            return;
        }
        if (!adapter.isEnabled()) {
            pairedListContainer.addView(makeEmptyDeviceHint("平板蓝牙未开启，打开后将自动重连"));
            return;
        }
        Set<BluetoothDevice> bonded = adapter.getBondedDevices();
        if (bonded == null || bonded.isEmpty()) {
            pairedListContainer.addView(makeEmptyDeviceHint("还没有已配对设备，请先去「系统蓝牙设置」配对电脑"));
            return;
        }

        List<BluetoothDevice> devices = new ArrayList<>(bonded);
        Collections.sort(devices, (a, b) -> {
            boolean aSaved = savedAddr.equalsIgnoreCase(a.getAddress());
            boolean bSaved = savedAddr.equalsIgnoreCase(b.getAddress());
            if (aSaved != bSaved) return aSaved ? -1 : 1;
            boolean aPc = isComputer(a);
            boolean bPc = isComputer(b);
            if (aPc != bPc) return aPc ? -1 : 1;
            String an = a.getName() == null ? "" : a.getName();
            String bn = b.getName() == null ? "" : b.getName();
            return an.compareToIgnoreCase(bn);
        });

        int limit = Math.min(devices.size(), 4);
        boolean hasPc = false;
        for (BluetoothDevice d : devices) {
            if (isComputer(d)) { hasPc = true; break; }
        }
        if (!hasPc) {
            pairedListContainer.addView(
                    makeEmptyDeviceHint("已配对列表中暂未检测到电脑，请先点「系统蓝牙设置」配对这台 Windows 电脑"),
                    lpMatchWrap(0, 0, 0, 8));
        }
        for (int idx = 0; idx < limit; idx++) {
            BluetoothDevice d = devices.get(idx);
            String addr = d.getAddress();
            String name = (d.getName() != null && !d.getName().isEmpty()) ? d.getName() : addr;
            boolean selected = savedAddr.equalsIgnoreCase(addr);
            pairedListContainer.addView(makeDeviceRow(name, addr, selected, isComputer(d)),
                    lpMatchWrap(0, 0, 0, idx == limit - 1 ? 0 : 8));
        }
        if (devices.size() > limit) {
            TextView moreBtn = new TextView(this);
            moreBtn.setText("查看全部 " + devices.size() + " 台已配对设备");
            moreBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            moreBtn.setTextColor(ACCENT);
            moreBtn.setGravity(Gravity.CENTER);
            moreBtn.setPadding(dp(8), dp(6), dp(8), dp(2));
            moreBtn.setOnClickListener(v -> showAllDevicesDialog(devices, savedAddr));
            pairedListContainer.addView(moreBtn, lpMatchWrap(0, 4, 0, 0));
        }
    }

    @SuppressWarnings("MissingPermission")
    private boolean isComputer(BluetoothDevice d) {
        BluetoothClass cls = d.getBluetoothClass();
        return cls != null && cls.getMajorDeviceClass() == BluetoothClass.Device.Major.COMPUTER;
    }

    @SuppressWarnings("MissingPermission")
    private void showAllDevicesDialog(List<BluetoothDevice> devices, String savedAddr) {
        String[] labels = new String[devices.size()];
        for (int i = 0; i < devices.size(); i++) {
            BluetoothDevice d = devices.get(i);
            String n = (d.getName() != null && !d.getName().isEmpty()) ? d.getName() : d.getAddress();
            String tag = isComputer(d) ? " [电脑]" : "";
            String sel = savedAddr.equalsIgnoreCase(d.getAddress()) ? " ✓" : "";
            labels[i] = n + tag + sel + "\n" + d.getAddress();
        }
        new AlertDialog.Builder(this)
                .setTitle("选择已配对设备")
                .setItems(labels, (dlg, which) -> {
                    BluetoothDevice d = devices.get(which);
                    String n = (d.getName() != null && !d.getName().isEmpty()) ? d.getName() : d.getAddress();
                    Prefs.setBtDevice(this, d.getAddress(), n);
                    refreshPairedDevices();
                    startBtService();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private View makeDeviceRow(String name, String addr, boolean selected, boolean isPc) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12), dp(10), dp(12), dp(10));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(selected ? ACCENT_SOFT : BG_INPUT);
        bg.setCornerRadius(dp(12));
        bg.setStroke(dp(1), selected ? ACCENT_BORDER : BORDER_CARD);
        row.setBackground(new RippleDrawable(ColorStateList.valueOf(Color.parseColor("#18000000")), bg, null));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);

        TextView nameTv = new TextView(this);
        nameTv.setText(isPc ? (name + "  · 电脑") : name);
        nameTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        nameTv.setTypeface(Typeface.DEFAULT_BOLD);
        nameTv.setTextColor(selected ? ACCENT : TEXT_PRIMARY);
        texts.addView(nameTv);

        TextView addrTv = new TextView(this);
        addrTv.setText(addr);
        addrTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        addrTv.setTypeface(Typeface.MONOSPACE);
        addrTv.setTextColor(TEXT_MUTED);
        texts.addView(addrTv, lpWrap(0, 1, 0, 0));

        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView badge = new TextView(this);
        badge.setText(selected ? "✓ 已选" : "连接");
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setTextColor(selected ? ACCENT : TEXT_SECONDARY);
        row.addView(badge, lpWrap(8, 0, 0, 0));

        row.setOnClickListener(v -> {
            Prefs.setBtDevice(this, addr, name);
            refreshPairedDevices();
            startBtService();
            Toast.makeText(this, "正在蓝牙连接 " + name, Toast.LENGTH_SHORT).show();
        });
        return row;
    }

    private View makeEmptyDeviceHint(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tv.setTextColor(TEXT_MUTED);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(12), dp(14), dp(12), dp(14));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(BG_INPUT);
        bg.setCornerRadius(dp(12));
        bg.setStroke(dp(1), BORDER_CARD);
        tv.setBackground(bg);
        return tv;
    }

    private void showChannelDialog() {
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setText(String.valueOf(Prefs.getBtChannel(this)));
        input.setHint("1 - 30，默认 12");
        int pad = dp(20);
        LinearLayout wrap = new LinearLayout(this);
        wrap.setPadding(pad, dp(8), pad, 0);
        wrap.addView(input, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        new AlertDialog.Builder(this)
                .setTitle("RFCOMM 蓝牙通道")
                .setMessage("需与电脑端显示的通道号一致（默认 12，避免与 JustSayIt 的 10 冲突）")
                .setView(wrap)
                .setPositiveButton("保存并重连", (d, w) -> {
                    try {
                        int ch = Integer.parseInt(input.getText().toString().trim());
                        if (ch >= 1 && ch <= 30) {
                            Prefs.setBtChannel(this, ch);
                            channelPill.setText("通道 " + ch);
                            if (Prefs.isServiceRunning(this)) startBtService();
                        } else {
                            Toast.makeText(this, "请输入 1 到 30 之间的数字", Toast.LENGTH_SHORT).show();
                        }
                    } catch (Exception e) {
                        Toast.makeText(this, "通道号无效", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private View buildOptionsCard() {
        LinearLayout card = makeCard();
        card.addView(makeSectionTitle("偏好与权限"));

        vibrateSwitch = new ToggleView(this);
        vibrateSwitch.setChecked(Prefs.isVibrate(this), false);
        vibrateSwitch.setOnCheckedChangeListener(c -> Prefs.setVibrate(this, c));
        card.addView(makeSwitchRow("震动提醒", "新截图写入剪贴板时轻震反馈", vibrateSwitch),
                lpMatchWrap(0, 10, 0, 0));

        card.addView(makeDivider());

        gallerySwitch = new ToggleView(this);
        gallerySwitch.setChecked(Prefs.isGalleryUri(this), false);
        gallerySwitch.setOnCheckedChangeListener(c -> Prefs.setGalleryUri(this, c));
        card.addView(makeSwitchRow("相册兼容 URI 模式", "单图覆盖写入，兼容不支持私有 URI 的应用", gallerySwitch),
                lpMatchWrap(0, 0, 0, 0));

        card.addView(makeDivider());

        floatingSwitch = new ToggleView(this);
        floatingSwitch.setChecked(Prefs.isFloatingEnabled(this), false);
        floatingSwitch.setOnCheckedChangeListener(checked -> {
            if (checked && !Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "请先授予悬浮窗权限", Toast.LENGTH_SHORT).show();
                openOverlaySettings();
                floatingSwitch.setChecked(false, false);
                return;
            }
            Prefs.setFloatingEnabled(this, checked);
            Intent i = new Intent(this, ClipSyncService.class);
            i.setAction(ClipSyncService.ACTION_UPDATE_FLOAT);
            startForegroundService(i);
        });
        card.addView(makeSwitchRow("悬浮球「拉图」", "在享做笔记画布上方一键拉取截图", floatingSwitch),
                lpMatchWrap(0, 0, 0, 0));

        card.addView(makeDivider());

        LinearLayout permRow = new LinearLayout(this);
        permRow.setOrientation(LinearLayout.HORIZONTAL);

        btPermBadge = makePermissionCard("蓝牙权限", v -> requestNeededPermissions());
        permRow.addView(btPermBadge, lpWeight(0, 0, 5, 0));

        batteryBadge = makePermissionCard("省电白名单", v -> requestIgnoreBattery());
        permRow.addView(batteryBadge, lpWeight(3, 0, 3, 0));

        overlayBadge = makePermissionCard("悬浮窗", v -> openOverlaySettings());
        permRow.addView(overlayBadge, lpWeight(5, 0, 0, 0));

        card.addView(permRow, lpMatchWrap(0, 12, 0, 0));
        return card;
    }

    private View buildPreviewCard(boolean isWide) {
        LinearLayout card = makeCard();

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        titleRow.addView(makeSectionTitle("最新接收截图"),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        timeChip = makeMetaPill("—");
        titleRow.addView(timeChip, lpWrap(0, 0, 0, 0));
        card.addView(titleRow, lpMatchWrap(0, 0, 0, 12));

        FrameLayout previewBox = new FrameLayout(this);
        previewBox.setMinimumHeight(dp(isWide ? 310 : 220));
        GradientDrawable boxBg = new GradientDrawable();
        boxBg.setColor(Color.parseColor("#F1F5F9"));
        boxBg.setCornerRadius(dp(14));
        boxBg.setStroke(dp(1), BORDER_CARD);
        previewBox.setBackground(boxBg);
        previewBox.setClipToOutline(true);
        previewBox.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(14));
            }
        });

        previewImage = new ImageView(this);
        previewImage.setAdjustViewBounds(true);
        previewImage.setMaxHeight(dp(isWide ? 420 : 320));
        previewImage.setScaleType(ImageView.ScaleType.FIT_CENTER);
        previewBox.addView(previewImage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER));

        emptyPlaceholder = new LinearLayout(this);
        emptyPlaceholder.setOrientation(LinearLayout.VERTICAL);
        emptyPlaceholder.setGravity(Gravity.CENTER);
        emptyPlaceholder.setPadding(dp(20), dp(36), dp(20), dp(36));

        ImageView emptyIcon = new ImageView(this);
        emptyIcon.setImageResource(R.drawable.ic_clip);
        emptyIcon.setAlpha(0.28f);
        emptyPlaceholder.addView(emptyIcon, new LinearLayout.LayoutParams(dp(56), dp(56)));

        TextView emptyTitle = new TextView(this);
        emptyTitle.setText("还没有接收到截图");
        emptyTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        emptyTitle.setTextColor(TEXT_SECONDARY);
        emptyTitle.setTypeface(Typeface.DEFAULT_BOLD);
        emptyPlaceholder.addView(emptyTitle, lpWrap(0, 12, 0, 4));

        TextView emptyDesc = new TextView(this);
        emptyDesc.setText("电脑截图后将通过蓝牙自动传输并写入剪贴板");
        emptyDesc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        emptyDesc.setTextColor(TEXT_MUTED);
        emptyDesc.setGravity(Gravity.CENTER);
        emptyPlaceholder.addView(emptyDesc, lpWrap(0, 0, 0, 0));

        previewBox.addView(emptyPlaceholder, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        card.addView(previewBox, lpMatchWrap(0, 0, 0, 12));

        LinearLayout metaChipsRow = new LinearLayout(this);
        metaChipsRow.setOrientation(LinearLayout.HORIZONTAL);
        metaChipsRow.setGravity(Gravity.CENTER_VERTICAL);
        dimsChip = makeMetaPill("未接收");
        sizeChip = makeMetaPill("PNG");
        metaChipsRow.addView(dimsChip, lpWrap(0, 0, 8, 0));
        metaChipsRow.addView(sizeChip, lpWrap(0, 0, 0, 0));
        card.addView(metaChipsRow, lpMatchWrap(0, 0, 0, 14));

        Button recopyBtn = makeSoftActionButton("重新写入这张图片到剪贴板", ACCENT, ACCENT_SOFT, ACCENT_BORDER);
        recopyBtn.setOnClickListener(v -> ClipWriter.recopyLatestLocal(this));
        card.addView(recopyBtn, lpMatchWrap(0, 0, 0, 0));

        return card;
    }

    private View buildQuickGuideCard() {
        LinearLayout card = makeCard();
        card.addView(makeSectionTitle("蓝牙使用流程"));

        LinearLayout steps = new LinearLayout(this);
        steps.setOrientation(LinearLayout.HORIZONTAL);
        steps.addView(makeStepItem("1", "蓝牙配对", "系统设置配对电脑一次"), lpWeight(0, 0, 10, 0));
        steps.addView(makeStepItem("2", "自动接收", "截图经蓝牙写进剪贴板"), lpWeight(0, 0, 10, 0));
        steps.addView(makeStepItem("3", "笔记粘贴", "享做笔记长按「粘贴」"), lpWeight(0, 0, 0, 0));
        card.addView(steps, lpMatchWrap(0, 12, 0, 0));
        return card;
    }

    private View makeStepItem(String num, String title, String desc) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(12), dp(12), dp(12), dp(12));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(BG_INPUT);
        bg.setCornerRadius(dp(12));
        bg.setStroke(dp(1), BORDER_CARD);
        box.setBackground(bg);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);

        TextView badge = new TextView(this);
        badge.setText(num);
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setTextColor(ACCENT);
        badge.setGravity(Gravity.CENTER);
        GradientDrawable bBg = new GradientDrawable();
        bBg.setShape(GradientDrawable.OVAL);
        bBg.setColor(ACCENT_SOFT);
        badge.setBackground(bBg);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(dp(20), dp(20));
        bLp.setMargins(0, 0, dp(7), 0);
        head.addView(badge, bLp);

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(TEXT_PRIMARY);
        head.addView(t);

        box.addView(head);

        TextView d = new TextView(this);
        d.setText(desc);
        d.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        d.setTextColor(TEXT_MUTED);
        box.addView(d, lpWrap(0, 5, 0, 0));
        return box;
    }

    private void refreshStatusUi() {
        String state = Prefs.getConnState(this);
        String msg = Prefs.getConnMsg(this);

        int dotColor = SLATE;
        int pillBgColor = SLATE_SOFT;
        int textColor = SLATE;
        String pillLabel = "未启动";

        if (Prefs.STATE_CONNECTED.equals(state)) {
            dotColor = Color.parseColor("#10B981");
            pillBgColor = EMERALD_SOFT;
            textColor = EMERALD;
            pillLabel = "蓝牙已连接";
            mainToggleBtn.setText("重新连接");
        } else if (Prefs.STATE_CONNECTING.equals(state)) {
            dotColor = AMBER;
            pillBgColor = AMBER_SOFT;
            textColor = AMBER;
            pillLabel = "自动连接中";
            mainToggleBtn.setText("立即重试");
        } else {
            mainToggleBtn.setText("自动连接电脑");
        }

        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setColor(pillBgColor);
        pillBg.setCornerRadius(dp(999));
        statusPill.setBackground(pillBg);

        GradientDrawable dotBg = new GradientDrawable();
        dotBg.setShape(GradientDrawable.OVAL);
        dotBg.setColor(dotColor);
        statusDot.setBackground(dotBg);

        statusPillText.setText(pillLabel);
        statusPillText.setTextColor(textColor);
        connDetailText.setText(msg);
    }

    private void refreshPermissionsUi() {
        stylePermissionBadge(btPermBadge, "蓝牙权限", hasBtPermission());
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        boolean batteryOk = pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
        stylePermissionBadge(batteryBadge, "省电白名单", batteryOk);
        stylePermissionBadge(overlayBadge, "悬浮窗", Settings.canDrawOverlays(this));
    }

    private void stylePermissionBadge(TextView tv, String name, boolean granted) {
        if (granted) {
            tv.setText("✓ " + name);
            tv.setTextColor(EMERALD);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(EMERALD_SOFT);
            bg.setCornerRadius(dp(10));
            bg.setStroke(dp(1), EMERALD_BORDER);
            tv.setBackground(bg);
        } else {
            tv.setText("去授权 " + name);
            tv.setTextColor(TEXT_SECONDARY);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(SLATE_SOFT);
            bg.setCornerRadius(dp(10));
            bg.setStroke(dp(1), BORDER_CARD);
            tv.setBackground(bg);
        }
    }

    private void refreshPreview() {
        File latest = new File(ClipFileProvider.getStorageDir(this), ClipWriter.LATEST_FILE_NAME);
        if (!latest.exists() || latest.length() == 0) {
            previewImage.setVisibility(View.GONE);
            emptyPlaceholder.setVisibility(View.VISIBLE);
            dimsChip.setText("未接收");
            sizeChip.setText("PNG");
            timeChip.setText("等待截图");
            return;
        }
        Bitmap bmp = BitmapFactory.decodeFile(latest.getAbsolutePath());
        if (bmp != null) {
            previewImage.setImageBitmap(bmp);
            previewImage.setVisibility(View.VISIBLE);
            emptyPlaceholder.setVisibility(View.GONE);
            String dims = Prefs.getLastDims(this);
            if (dims.isEmpty()) dims = bmp.getWidth() + " × " + bmp.getHeight();
            String sz = Prefs.getLastSize(this);
            if (sz.isEmpty()) sz = (latest.length() / 1024) + " KB";
            String tm = Prefs.getLastTime(this);
            dimsChip.setText(dims);
            sizeChip.setText(sz);
            timeChip.setText(tm.isEmpty() ? "已接收" : tm);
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

    private void openOverlaySettings() {
        Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + getPackageName()));
        startActivity(intent);
    }

    private LinearLayout makeCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(20), dp(18), dp(20), dp(18));
        card.setElevation(dp(1));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(BG_CARD);
        bg.setCornerRadius(dp(18));
        bg.setStroke(dp(1), BORDER_CARD);
        card.setBackground(bg);
        return card;
    }

    private TextView makeSectionTitle(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        tv.setTextColor(TEXT_PRIMARY);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        return tv;
    }

    private View makeSwitchRow(String title, String subtitle, ToggleView sw) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(10), 0, dp(10));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        t.setTextColor(TEXT_PRIMARY);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        texts.addView(t);

        TextView s = new TextView(this);
        s.setText(subtitle);
        s.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        s.setTextColor(TEXT_MUTED);
        texts.addView(s, lpWrap(0, 2, 0, 0));

        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tLp.setMargins(0, 0, dp(12), 0);
        row.addView(texts, tLp);

        row.addView(sw, lpWrap(0, 0, 0, 0));
        row.setOnClickListener(v -> sw.toggle());
        return row;
    }

    private interface OnToggleListener {
        void onChanged(boolean checked);
    }

    private final class ToggleView extends FrameLayout {
        private final View thumb;
        private final GradientDrawable trackBg;
        private boolean checked = false;
        private OnToggleListener listener;

        ToggleView(Context ctx) {
            super(ctx);
            int w = dp(48);
            int h = dp(28);
            int thumbSize = dp(22);
            setLayoutParams(new LinearLayout.LayoutParams(w, h));
            setMinimumWidth(w);
            setMinimumHeight(h);

            trackBg = new GradientDrawable();
            trackBg.setShape(GradientDrawable.RECTANGLE);
            trackBg.setCornerRadius(dp(999));
            trackBg.setColor(Color.parseColor("#CBD5E1"));
            setBackground(trackBg);

            thumb = new View(ctx);
            GradientDrawable thumbBg = new GradientDrawable();
            thumbBg.setShape(GradientDrawable.OVAL);
            thumbBg.setColor(Color.WHITE);
            thumb.setBackground(thumbBg);
            thumb.setElevation(dp(2));

            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(thumbSize, thumbSize);
            lp.gravity = Gravity.CENTER_VERTICAL | Gravity.START;
            lp.leftMargin = dp(3);
            addView(thumb, lp);

            setOnClickListener(v -> toggle());
        }

        void setOnCheckedChangeListener(OnToggleListener l) {
            this.listener = l;
        }

        void toggle() {
            setChecked(!checked, true);
        }

        void setChecked(boolean value, boolean notify) {
            checked = value;
            trackBg.setColor(value ? ACCENT : Color.parseColor("#CBD5E1"));
            float targetX = value ? dp(20) : 0f;
            if (notify) {
                thumb.animate().translationX(targetX).setDuration(140).start();
                if (listener != null) listener.onChanged(checked);
            } else {
                thumb.setTranslationX(targetX);
            }
        }
    }

    private View makeDivider() {
        View v = new View(this);
        v.setBackgroundColor(Color.parseColor("#F1F5F9"));
        v.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
        return v;
    }

    private TextView makeMetaPill(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tv.setTextColor(TEXT_SECONDARY);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setPadding(dp(10), dp(4), dp(10), dp(4));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(SLATE_SOFT);
        bg.setCornerRadius(dp(999));
        tv.setBackground(bg);
        return tv;
    }

    private TextView makePermissionCard(String label, View.OnClickListener onClick) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(6), dp(9), dp(6), dp(9));
        tv.setOnClickListener(onClick);
        return tv;
    }

    private Button makeSoftChip(String label, int textColor, int bgColor, int borderColor) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setStateListAnimator(null);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(textColor);
        b.setPadding(dp(8), dp(8), dp(8), dp(8));
        b.setMinHeight(0);
        b.setMinimumHeight(dp(36));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(bgColor);
        bg.setCornerRadius(dp(10));
        bg.setStroke(dp(1), borderColor);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(Color.parseColor("#20000000")), bg, null));
        return b;
    }

    private Button makeFilledButton(String label, int color, int radiusDp) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setStateListAnimator(null);
        b.setTextColor(Color.WHITE);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setPadding(dp(16), dp(12), dp(16), dp(12));
        b.setMinHeight(0);
        b.setMinimumHeight(dp(46));
        b.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(radiusDp));
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(Color.parseColor("#33FFFFFF")), bg, null));
        return b;
    }

    private Button makeSoftActionButton(String label, int textColor, int bgColor, int borderColor) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setStateListAnimator(null);
        b.setTextColor(textColor);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setPadding(dp(16), dp(12), dp(16), dp(12));
        b.setMinHeight(0);
        b.setMinimumHeight(dp(46));
        b.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(bgColor);
        bg.setCornerRadius(dp(12));
        bg.setStroke(dp(1), borderColor);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(Color.parseColor("#18000000")), bg, null));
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
