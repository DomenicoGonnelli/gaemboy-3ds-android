/* GAEMBOY Android UX28: cached cover backdrop, no ROM IO and no network. GPL-3.0-or-later */
package org.citra.citra_emu.gaemboy;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.widget.ImageView;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class GaemboyBackdrop {
    private static final String PREFS = "gaemboy3ds_active_cover_v28";
    private static final ExecutorService IMAGES = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private GaemboyBackdrop() { }

    static void remember(Context context, Uri uri, String name) {
        if (uri == null) return;
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString("uri", uri.toString())
                .putString("name", name == null ? "" : name)
                .apply();
    }

    static void rememberLaunch(Activity activity) {
        Intent intent = activity.getIntent();
        Uri uri = intent == null ? null : intent.getData();
        if (uri == null) return;
        String saved = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("uri", "");
        if (uri.toString().equals(saved)) return;
        String name = null;
        try (android.database.Cursor c = activity.getContentResolver().query(uri,
                new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) name = c.getString(0);
        } catch (Exception ignored) { }
        remember(activity, uri, name != null ? name : uri.getLastPathSegment());
    }

    static Uri currentUri(Activity activity) {
        Intent intent = activity.getIntent();
        if (intent != null && intent.getData() != null) return intent.getData();
        String uri = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString("uri", "");
        return uri.isEmpty() ? null : Uri.parse(uri);
    }

    static String currentName(Activity activity) {
        String name = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString("name", "");
        if (TextUtils.isEmpty(name)) return "GAEMBOY 3DS";
        return name.replace('_', ' ').replaceAll("(?i)\\.(?:3ds|cci|cxi|3dsx|elf)$", "");
    }

    /** Shows only a *previously cached* original cover, never reads or hashes a ROM. */
    static void showCached(Activity activity, Uri uri, ImageView image) {
        if (uri == null) return;
        final String expected = uri.toString();
        image.setTag(expected);
        IMAGES.execute(() -> {
            try {
                File art = new File(new File(activity.getCacheDir(), "gaemboy3ds-cover-art"),
                        key(uri) + ".png");
                if (!art.isFile() || art.length() == 0 || art.length() > 5 * 1024 * 1024) return;
                BitmapFactory.Options probe = new BitmapFactory.Options();
                probe.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(art.getAbsolutePath(), probe);
                if (probe.outWidth < 1 || probe.outHeight < 1) return;
                BitmapFactory.Options options = new BitmapFactory.Options();
                int size = Math.max(probe.outWidth, probe.outHeight);
                options.inSampleSize = 1;
                while (size / options.inSampleSize > 512) options.inSampleSize *= 2;
                Bitmap decoded = BitmapFactory.decodeFile(art.getAbsolutePath(), options);
                if (decoded == null) return;
                MAIN.post(() -> {
                    if (activity.isFinishing() || activity.isDestroyed() ||
                            !expected.equals(image.getTag())) return;
                    image.setImageBitmap(decoded);
                    image.setVisibility(android.view.View.VISIBLE);
                });
            } catch (Exception ignored) {
                // Missing/invalid thumbnails never block emulation or pause.
            }
        });
    }

    private static String key(Uri uri) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(
                    uri.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder output = new StringBuilder(24);
            for (int i = 0; i < 12; i++)
                output.append(String.format(Locale.ROOT, "%02x", digest[i] & 255));
            return output.toString();
        } catch (Exception ignored) {
            return Integer.toHexString(uri.toString().hashCode());
        }
    }
}
