package com.clipshot.receiver;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.MediaStore;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public final class ClipWriter {
    public static final String ACTION_UPDATED = "com.clipshot.receiver.UPDATED";
    public static final String EXTRA_STATUS = "status";
    public static final String EXTRA_INFO = "info";
    public static final String LATEST_FILE_NAME = "latest.png";

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final byte[] PNG_MAGIC = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47};

    private ClipWriter() {}

    public static String saveAndCopy(
            Context ctx,
            byte[] pngBytes,
            String hash,
            int width,
            int height,
            boolean vibrateOnSuccess,
            boolean showToast
    ) {
        if (pngBytes == null || pngBytes.length < 8 || !startsWithPngMagic(pngBytes)) {
            return null;
        }
        try {
            File dir = ClipFileProvider.getStorageDir(ctx);
            File latest = new File(dir, LATEST_FILE_NAME);
            try (FileOutputStream fos = new FileOutputStream(latest)) {
                fos.write(pngBytes);
                fos.flush();
            }

            String uniqueName = "clip_" + System.currentTimeMillis() + ".png";
            File uniqueFile = new File(dir, uniqueName);
            try (FileOutputStream fos = new FileOutputStream(uniqueFile)) {
                fos.write(pngBytes);
                fos.flush();
            }
            cleanupOldFiles(dir, uniqueName);

            Uri clipUri;
            if (Prefs.isGalleryUri(ctx)) {
                Uri mediaUri = writeToMediaStore(ctx, pngBytes);
                clipUri = (mediaUri != null) ? mediaUri : ClipFileProvider.buildImageUri(uniqueName);
            } else {
                clipUri = ClipFileProvider.buildImageUri(uniqueName);
            }

            String ts = new SimpleDateFormat("HH:mm:ss", Locale.CHINA).format(new Date());
            String dims = (width > 0 && height > 0) ? (width + " × " + height) : "PNG";
            String sizeStr = (pngBytes.length / 1024) + " KB";
            String info = dims + "  ·  " + sizeStr + "  ·  " + ts;

            if (hash != null && !hash.isEmpty()) {
                Prefs.setLastHash(ctx, hash);
            }
            Prefs.setLastMeta(ctx, info, dims, sizeStr, ts);

            final Uri finalUri = clipUri;
            final String msg = "已通过蓝牙写入剪贴板 · " + dims;
            MAIN.post(() -> {
                copyUriToClipboard(ctx, finalUri);
                if (vibrateOnSuccess && Prefs.isVibrate(ctx)) {
                    vibrateShort(ctx);
                }
                if (showToast) {
                    Toast.makeText(ctx, "已复制图片到剪贴板", Toast.LENGTH_SHORT).show();
                }
                broadcast(ctx, msg, info);
            });
            return msg;
        } catch (Exception e) {
            return null;
        }
    }

    public static boolean recopyLatestLocal(Context ctx) {
        File dir = ClipFileProvider.getStorageDir(ctx);
        File latest = new File(dir, LATEST_FILE_NAME);
        if (!latest.exists() || latest.length() == 0) {
            MAIN.post(() -> Toast.makeText(ctx, "本地暂无缓存图片", Toast.LENGTH_SHORT).show());
            return false;
        }
        Uri uri = ClipFileProvider.buildImageUri(LATEST_FILE_NAME);
        final Uri finalUri = uri;
        MAIN.post(() -> {
            copyUriToClipboard(ctx, finalUri);
            Toast.makeText(ctx, "已重新写入剪贴板", Toast.LENGTH_SHORT).show();
        });
        return true;
    }

    public static void copyUriToClipboard(Context ctx, Uri uri) {
        ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm == null) return;
        ClipData clip = ClipData.newUri(ctx.getContentResolver(), "ClipShot", uri);
        cm.setPrimaryClip(clip);
    }

    private static Uri writeToMediaStore(Context ctx, byte[] pngBytes) {
        ContentResolver resolver = ctx.getContentResolver();
        try {
            String selection = MediaStore.Images.Media.DISPLAY_NAME + "=?";
            String[] args = new String[]{"ClipShot_Latest.png"};
            if (Build.VERSION.SDK_INT >= 29) {
                selection = MediaStore.Images.Media.RELATIVE_PATH + "=? AND " + MediaStore.Images.Media.DISPLAY_NAME + "=?";
                args = new String[]{Environment.DIRECTORY_PICTURES + "/ClipShot/", "ClipShot_Latest.png"};
            }
            try {
                resolver.delete(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, selection, args);
            } catch (Exception ignored) {
            }

            ContentValues values = new ContentValues();
            values.put(MediaStore.Images.Media.DISPLAY_NAME, "ClipShot_Latest.png");
            values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
            if (Build.VERSION.SDK_INT >= 29) {
                values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/ClipShot/");
                values.put(MediaStore.Images.Media.IS_PENDING, 1);
            }
            Uri uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
            if (uri == null) return null;
            try (OutputStream os = resolver.openOutputStream(uri)) {
                if (os == null) return null;
                os.write(pngBytes);
                os.flush();
            }
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues done = new ContentValues();
                done.put(MediaStore.Images.Media.IS_PENDING, 0);
                resolver.update(uri, done, null, null);
            }
            return uri;
        } catch (Exception e) {
            return null;
        }
    }

    private static void cleanupOldFiles(File dir, String keepName) {
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            String name = f.getName();
            if (name.startsWith("clip_") && !name.equals(keepName)) {
                if (System.currentTimeMillis() - f.lastModified() > 10 * 60 * 1000L) {
                    f.delete();
                }
            }
        }
    }

    private static void vibrateShort(Context ctx) {
        try {
            Vibrator v = (Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
            if (v == null || !v.hasVibrator()) return;
            v.vibrate(VibrationEffect.createOneShot(35, VibrationEffect.DEFAULT_AMPLITUDE));
        } catch (Exception ignored) {
        }
    }

    public static void broadcast(Context ctx, String status, String info) {
        Intent i = new Intent(ACTION_UPDATED);
        i.setPackage(ctx.getPackageName());
        i.putExtra(EXTRA_STATUS, status);
        i.putExtra(EXTRA_INFO, info);
        ctx.sendBroadcast(i);
    }

    private static boolean startsWithPngMagic(byte[] data) {
        for (int i = 0; i < PNG_MAGIC.length; i++) {
            if (data[i] != PNG_MAGIC[i]) return false;
        }
        return true;
    }
}
