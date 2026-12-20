package com.clipshot.receiver;

import android.Manifest;
import android.app.Activity;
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

public class MainActivity extends Activity {
    private static final int BG_PAGE = Color.parseColor("#F2F4F8");
    private static final int BG_CARD = Color.WHITE;
    private static final int BORDER_CARD = Color.parseColor("#E5E9F2");
    private static final int BG_INPUT = Color.parseColor("#F8FAFC");
    private static final int BORDER_INPUT = Color.parseColor("#CBD5E1");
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

    private EditText serverInput;
    private View statusDot;
    private TextView statusPillText;
    private LinearLayout statusPill;
    private TextView connDetailText;
    private TextView dimsChip;
    private TextView sizeChip;
    private TextView timeChip;
    private LinearLayout metaChipsRow;
    private ImageView previewImage;
    private LinearLayout emptyPlaceholder;
    private ToggleView vibrateSwitch;
    private ToggleView gallerySwitch;
    private ToggleView floatingSwitch;
    private TextView batteryBadge;
    private TextView overlayBadge;
    private Button mainToggleBtn;
    private Button discoverChip;

    private final BroadcastReceiver updateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            refreshStatusUi();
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
        refreshStatusUi();
        refreshPermissionsUi();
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
        floatingSwitch.setChecked(Prefs.isFloatingEnabled(this) && Settings.canDrawOverlays(this), false);
        refreshStatusUi();
        refreshPermissionsUi();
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

        // Constrain max content width nicely on ultra-wide tablets
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        outer.addView(container, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // ─── Hero Header ───
        container.addView(buildHeader(), lpMatchWrap(0, 0, 0, 18));

        // ─── Body (2-column on tablet wide, 1-column on narrow) ───
        LinearLayout leftCol = new LinearLayout(this);
        leftCol.setOrientation(LinearLayout.VERTICAL);
        leftCol.addView(buildConnectionCard(), lpMatchWrap(0, 0, 0, 16));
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
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.92f);
            leftLp.setMargins(0, 0, dp(18), 0);
            columns.addView(leftCol, leftLp);

            LinearLayout.LayoutParams rightLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.15f);
            columns.addView(rightCol, rightLp);

            container.addView(columns, lpMatchWrap(0, 0, 0, 0));
        } else {
            container.addView(leftCol, lpMatchWrap(0, 0, 0, 16));
            container.addView(rightCol, lpMatchWrap(0, 0, 0, 0));
        }

        // Subtle footer hint (shown on narrow screens since wide screens have the guide card)
        if (!isWide) {
            TextView footer = new TextView(this);
            footer.setText("电脑按 Win + Shift + S 截图后，切回享做笔记长按画布点击「粘贴」即可插入");
            footer.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            footer.setTextColor(TEXT_MUTED);
            footer.setGravity(Gravity.CENTER);
            container.addView(footer, lpMatchWrap(0, 20, 0, 0));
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
        title.setLetterSpacing(-0.01f);
        titles.addView(title);

        TextView sub = new TextView(this);
        sub.setText("电脑截图秒传平板剪贴板");
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        sub.setTextColor(TEXT_MUTED);
        titles.addView(sub, lpWrap(0, 1, 0, 0));

        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        header.addView(titles, titleLp);

        // Live Status Pill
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

    private View buildConnectionCard() {
        LinearLayout card = makeCard();
        card.addView(makeSectionTitle("连接电脑端"));

        TextView hint = new TextView(this);
        hint.setText("输入电脑端显示的局域网地址，或点「自动发现」一键搜索");
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        hint.setTextColor(TEXT_MUTED);
        card.addView(hint, lpMatchWrap(0, 4, 0, 12));

        // Rounded input field
        serverInput = new EditText(this);
        serverInput.setSingleLine(true);
        serverInput.setText(Prefs.getServer(this));
        serverInput.setHint("例如 192.168.1.100:18765");
        serverInput.setTextColor(TEXT_PRIMARY);
        serverInput.setHintTextColor(Color.parseColor("#94A3B8"));
        serverInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        serverInput.setTypeface(Typeface.MONOSPACE);
        serverInput.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable inputBg = new GradientDrawable();
        inputBg.setColor(BG_INPUT);
        inputBg.setCornerRadius(dp(12));
        inputBg.setStroke(dp(1), BORDER_INPUT);
        serverInput.setBackground(inputBg);
        card.addView(serverInput, lpMatchWrap(0, 0, 0, 10));

        // Preset pills
        LinearLayout presets = new LinearLayout(this);
        presets.setOrientation(LinearLayout.HORIZONTAL);

        Button usbChip = makeSoftChip("USB 直连", ACCENT, ACCENT_SOFT, ACCENT_BORDER);
        usbChip.setOnClickListener(v -> {
            serverInput.setText("127.0.0.1:18765");
            Prefs.setServer(this, "127.0.0.1:18765");
            Toast.makeText(this, "已填入 USB 通道地址", Toast.LENGTH_SHORT).show();
        });
        presets.addView(usbChip, lpWeight(0, 0, 6, 0));

        Button lanChip = makeSoftChip("最近局域网", TEXT_SECONDARY, SLATE_SOFT, BORDER_CARD);
        lanChip.setOnClickListener(v -> {
            String saved = Prefs.getSavedLanAddr(this);
            if (saved.isEmpty()) {
                Toast.makeText(this, "暂无记录，请点「自动发现」", Toast.LENGTH_SHORT).show();
            } else {
                serverInput.setText(saved);
                Prefs.setServer(this, saved);
            }
        });
        presets.addView(lanChip, lpWeight(0, 0, 6, 0));

        discoverChip = makeSoftChip("自动发现", EMERALD, EMERALD_SOFT, EMERALD_BORDER);
        discoverChip.setOnClickListener(v -> runLanDiscover());
        presets.addView(discoverChip, lpWeight(0, 0, 0, 0));

        card.addView(presets, lpMatchWrap(0, 0, 0, 16));

        // Primary action button + Stop button
        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);

        mainToggleBtn = makeFilledButton("启动后台接收", ACCENT, 12);
        mainToggleBtn.setOnClickListener(v -> {
            saveServer();
            Intent i = new Intent(this, ClipSyncService.class);
            i.setAction(ClipSyncService.ACTION_START);
            startForegroundService(i);
            Prefs.setServiceRunning(this, true);
            Prefs.setConnStatus(this, Prefs.STATE_CONNECTING, "正在连接 " + Prefs.getServer(this));
            refreshStatusUi();
        });
        btnRow.addView(mainToggleBtn, lpWeight(0, 0, 8, 0));

        Button stopBtn = makeSoftActionButton("停止", DANGER, DANGER_SOFT, Color.parseColor("#FECACA"));
        stopBtn.setMinWidth(dp(84));
        stopBtn.setMinimumWidth(dp(84));
        stopBtn.setOnClickListener(v -> {
            Intent i = new Intent(this, ClipSyncService.class);
            i.setAction(ClipSyncService.ACTION_STOP);
            startService(i);
            Prefs.setServiceRunning(this, false);
            Prefs.setConnStatus(this, Prefs.STATE_STOPPED, "后台服务已停止");
            refreshStatusUi();
        });
        btnRow.addView(stopBtn, lpWrap(0, 0, 0, 0));
        card.addView(btnRow, lpMatchWrap(0, 0, 0, 10));

        // Manual pull secondary primary button
        Button pullBtn = makeSoftActionButton("立即拉取最新图片并复制", EMERALD, EMERALD_SOFT, EMERALD_BORDER);
        pullBtn.setOnClickListener(v -> {
            saveServer();
            connDetailText.setText("正在拉取最新图片...");
            new Thread(() -> {
                ClipFetcher.FetchResult res = ClipFetcher.fetchAndCopy(
                        getApplicationContext(),
                        Prefs.getServer(getApplicationContext()),
                        true,
                        true
                );
                runOnUiThread(() -> {
                    connDetailText.setText(res.message);
                    refreshPreview();
                });
            }).start();
        });
        card.addView(pullBtn, lpMatchWrap(0, 0, 0, 10));

        connDetailText = new TextView(this);
        connDetailText.setText("后台服务未启动");
        connDetailText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        connDetailText.setTextColor(TEXT_MUTED);
        card.addView(connDetailText, lpMatchWrap(2, 0, 0, 0));

        return card;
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

        // Permission status chips row
        LinearLayout permRow = new LinearLayout(this);
        permRow.setOrientation(LinearLayout.HORIZONTAL);

        batteryBadge = makePermissionCard("省电白名单", v -> requestIgnoreBattery());
        permRow.addView(batteryBadge, lpWeight(0, 0, 6, 0));

        overlayBadge = makePermissionCard("悬浮窗权限", v -> openOverlaySettings());
        permRow.addView(overlayBadge, lpWeight(6, 0, 0, 0));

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

        // Rounded image container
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
        emptyDesc.setText("在电脑上按 Win + Shift + S 截图后将自动出现在这里");
        emptyDesc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        emptyDesc.setTextColor(TEXT_MUTED);
        emptyDesc.setGravity(Gravity.CENTER);
        emptyPlaceholder.addView(emptyDesc, lpWrap(0, 0, 0, 0));

        previewBox.addView(emptyPlaceholder, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        card.addView(previewBox, lpMatchWrap(0, 0, 0, 12));

        // Meta chips row
        metaChipsRow = new LinearLayout(this);
        metaChipsRow.setOrientation(LinearLayout.HORIZONTAL);
        metaChipsRow.setGravity(Gravity.CENTER_VERTICAL);
        dimsChip = makeMetaPill("未接收");
        sizeChip = makeMetaPill("PNG");
        metaChipsRow.addView(dimsChip, lpWrap(0, 0, 8, 0));
        metaChipsRow.addView(sizeChip, lpWrap(0, 0, 0, 0));
        card.addView(metaChipsRow, lpMatchWrap(0, 0, 0, 14));

        // Recopy button
        Button recopyBtn = makeSoftActionButton("重新写入这张图片到剪贴板", ACCENT, ACCENT_SOFT, ACCENT_BORDER);
        recopyBtn.setOnClickListener(v -> ClipFetcher.recopyLatestLocal(this));
        card.addView(recopyBtn, lpMatchWrap(0, 0, 0, 0));

        return card;
    }

    private void runLanDiscover() {
        discoverChip.setText("搜索中...");
        discoverChip.setEnabled(false);
        new Thread(() -> {
            LanDiscovery.FoundServer found = LanDiscovery.discover(2200);
            runOnUiThread(() -> {
                discoverChip.setText("自动发现");
                discoverChip.setEnabled(true);
                if (found != null) {
                    serverInput.setText(found.addr);
                    Prefs.setServer(this, found.addr);
                    String label = found.hostname.isEmpty() ? found.addr : (found.hostname + " (" + found.addr + ")");
                    Toast.makeText(this, "已发现电脑：" + label, Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(this, "局域网未发现 ClipShot 电脑端，请确认在同一 Wi-Fi 且电脑端已启动", Toast.LENGTH_LONG).show();
                }
            });
        }).start();
    }

    private void saveServer() {
        String normalized = Prefs.normalizeAddr(serverInput.getText().toString());
        Prefs.setServer(this, normalized);
        serverInput.setText(normalized);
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
            pillLabel = "已连接";
            mainToggleBtn.setText("重新连接");
        } else if (Prefs.STATE_CONNECTING.equals(state)) {
            dotColor = AMBER;
            pillBgColor = AMBER_SOFT;
            textColor = AMBER;
            pillLabel = "连接中";
            mainToggleBtn.setText("重新连接");
        } else {
            mainToggleBtn.setText("启动后台接收");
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
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        boolean batteryOk = pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
        stylePermissionBadge(batteryBadge, "省电白名单", batteryOk);

        boolean overlayOk = Settings.canDrawOverlays(this);
        stylePermissionBadge(overlayBadge, "悬浮窗权限", overlayOk);
    }

    private void stylePermissionBadge(TextView tv, String name, boolean granted) {
        if (granted) {
            tv.setText("✓  " + name);
            tv.setTextColor(EMERALD);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(EMERALD_SOFT);
            bg.setCornerRadius(dp(10));
            bg.setStroke(dp(1), EMERALD_BORDER);
            tv.setBackground(bg);
        } else {
            tv.setText("去开启  " + name);
            tv.setTextColor(TEXT_SECONDARY);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(SLATE_SOFT);
            bg.setCornerRadius(dp(10));
            bg.setStroke(dp(1), BORDER_CARD);
            tv.setBackground(bg);
        }
    }

    private void refreshPreview() {
        File latest = new File(ClipFileProvider.getStorageDir(this), ClipFetcher.LATEST_FILE_NAME);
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

    private View buildQuickGuideCard() {
        LinearLayout card = makeCard();
        card.addView(makeSectionTitle("使用流程"));

        LinearLayout steps = new LinearLayout(this);
        steps.setOrientation(LinearLayout.HORIZONTAL);
        steps.addView(makeStepItem("1", "电脑截图", "按 Win + Shift + S"), lpWeight(0, 0, 10, 0));
        steps.addView(makeStepItem("2", "自动接收", "平板轻震写入剪贴板"), lpWeight(0, 0, 10, 0));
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

    /** Crisp custom pill toggle immune to HarmonyOS/OEM Switch track alpha quirks. */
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
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        v.setLayoutParams(lp);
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
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(10), dp(10), dp(10), dp(10));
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
