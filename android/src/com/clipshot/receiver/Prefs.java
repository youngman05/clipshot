package com.clipshot.receiver;

import android.content.Context;
import android.content.SharedPreferences;

public final class Prefs {
    private static final String NAME = "clipshot_prefs";
    private static final String KEY_SERVER = "server_addr";
    private static final String KEY_LAN_ADDR = "lan_addr";
    private static final String KEY_LAST_HASH = "last_hash";
    private static final String KEY_LAST_INFO = "last_info";
    private static final String KEY_LAST_DIMS = "last_dims";
    private static final String KEY_LAST_SIZE = "last_size";
    private static final String KEY_LAST_TIME = "last_time";
    private static final String KEY_VIBRATE = "vibrate";
    private static final String KEY_GALLERY_URI = "gallery_uri";
    private static final String KEY_FLOATING = "floating_enabled";
    private static final String KEY_SERVICE_RUNNING = "service_running";
    private static final String KEY_CONN_STATE = "conn_state";
    private static final String KEY_CONN_MSG = "conn_msg";

    public static final String STATE_STOPPED = "stopped";
    public static final String STATE_CONNECTING = "connecting";
    public static final String STATE_CONNECTED = "connected";

    public static final String DEFAULT_SERVER = "127.0.0.1:18765";

    private Prefs() {}

    private static SharedPreferences sp(Context ctx) {
        return ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    public static String getServer(Context ctx) {
        return sp(ctx).getString(KEY_SERVER, DEFAULT_SERVER).trim();
    }

    public static void setServer(Context ctx, String addr) {
        String norm = normalizeAddr(addr);
        SharedPreferences.Editor ed = sp(ctx).edit().putString(KEY_SERVER, norm);
        if (!norm.startsWith("127.")) {
            ed.putString(KEY_LAN_ADDR, norm);
        }
        ed.apply();
    }

    public static String getSavedLanAddr(Context ctx) {
        return sp(ctx).getString(KEY_LAN_ADDR, "");
    }

    public static String normalizeAddr(String raw) {
        if (raw == null) return DEFAULT_SERVER;
        String s = raw.trim();
        if (s.startsWith("http://")) s = s.substring(7);
        if (s.startsWith("https://")) s = s.substring(8);
        if (s.startsWith("ws://")) s = s.substring(5);
        if (s.startsWith("wss://")) s = s.substring(6);
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        if (s.isEmpty()) return DEFAULT_SERVER;
        if (!s.contains(":")) s = s + ":18765";
        return s;
    }

    public static String getLastHash(Context ctx) {
        return sp(ctx).getString(KEY_LAST_HASH, "");
    }

    public static void setLastHash(Context ctx, String hash) {
        sp(ctx).edit().putString(KEY_LAST_HASH, hash == null ? "" : hash).apply();
    }

    public static String getLastInfo(Context ctx) {
        return sp(ctx).getString(KEY_LAST_INFO, "等待电脑端截图推送");
    }

    public static void setLastMeta(Context ctx, String info, String dims, String size, String time) {
        sp(ctx).edit()
                .putString(KEY_LAST_INFO, info == null ? "" : info)
                .putString(KEY_LAST_DIMS, dims == null ? "" : dims)
                .putString(KEY_LAST_SIZE, size == null ? "" : size)
                .putString(KEY_LAST_TIME, time == null ? "" : time)
                .apply();
    }

    public static String getLastDims(Context ctx) {
        return sp(ctx).getString(KEY_LAST_DIMS, "");
    }

    public static String getLastSize(Context ctx) {
        return sp(ctx).getString(KEY_LAST_SIZE, "");
    }

    public static String getLastTime(Context ctx) {
        return sp(ctx).getString(KEY_LAST_TIME, "");
    }

    public static boolean isVibrate(Context ctx) {
        return sp(ctx).getBoolean(KEY_VIBRATE, true);
    }

    public static void setVibrate(Context ctx, boolean v) {
        sp(ctx).edit().putBoolean(KEY_VIBRATE, v).apply();
    }

    public static boolean isGalleryUri(Context ctx) {
        return sp(ctx).getBoolean(KEY_GALLERY_URI, false);
    }

    public static void setGalleryUri(Context ctx, boolean v) {
        sp(ctx).edit().putBoolean(KEY_GALLERY_URI, v).apply();
    }

    public static boolean isFloatingEnabled(Context ctx) {
        return sp(ctx).getBoolean(KEY_FLOATING, false);
    }

    public static void setFloatingEnabled(Context ctx, boolean v) {
        sp(ctx).edit().putBoolean(KEY_FLOATING, v).apply();
    }

    public static boolean isServiceRunning(Context ctx) {
        return sp(ctx).getBoolean(KEY_SERVICE_RUNNING, false);
    }

    public static void setServiceRunning(Context ctx, boolean v) {
        sp(ctx).edit().putBoolean(KEY_SERVICE_RUNNING, v).apply();
    }

    public static String getConnState(Context ctx) {
        return sp(ctx).getString(KEY_CONN_STATE, STATE_STOPPED);
    }

    public static String getConnMsg(Context ctx) {
        return sp(ctx).getString(KEY_CONN_MSG, "后台服务未启动");
    }

    public static void setConnStatus(Context ctx, String state, String msg) {
        sp(ctx).edit()
                .putString(KEY_CONN_STATE, state == null ? STATE_STOPPED : state)
                .putString(KEY_CONN_MSG, msg == null ? "" : msg)
                .apply();
    }
}
