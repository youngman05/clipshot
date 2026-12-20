package com.clipshot.receiver;

import android.content.Context;
import android.content.SharedPreferences;

public final class Prefs {
    private static final String NAME = "clipshot_prefs";
    private static final String KEY_SERVER = "server_addr";
    private static final String KEY_LAN_ADDR = "lan_addr";
    private static final String KEY_LAST_HASH = "last_hash";
    private static final String KEY_LAST_INFO = "last_info";
    private static final String KEY_VIBRATE = "vibrate";
    private static final String KEY_GALLERY_URI = "gallery_uri";
    private static final String KEY_FLOATING = "floating_enabled";
    private static final String KEY_SERVICE_RUNNING = "service_running";

    public static final String DEFAULT_SERVER = "127.0.0.1:18765";

    private Prefs() {}

    private static SharedPreferences sp(Context ctx) {
        return ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    public static String getServer(Context ctx) {
        return sp(ctx).getString(KEY_SERVER, DEFAULT_SERVER).trim();
    }

    public static void setServer(Context ctx, String addr) {
        sp(ctx).edit().putString(KEY_SERVER, normalizeAddr(addr)).apply();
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
        return sp(ctx).getString(KEY_LAST_INFO, "尚未接收过图片");
    }

    public static void setLastInfo(Context ctx, String info) {
        sp(ctx).edit().putString(KEY_LAST_INFO, info == null ? "" : info).apply();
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
}
