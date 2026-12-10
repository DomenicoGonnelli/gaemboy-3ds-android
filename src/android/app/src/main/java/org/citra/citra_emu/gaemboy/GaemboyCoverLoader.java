/*
 * GAEMBOY 3DS: local-header ROM identity + optional Libretro boxart.
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * Only a small portion of the ROM header is read; the ROM is never uploaded or hashed.
 * All I/O and bitmap decoding happens outside the Android UI thread.
 */
package org.citra.citra_emu.gaemboy;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class GaemboyCoverLoader {
    private static final String LOG = "Gaemboy3DSCover";
    private static final String LIBRETRO = "https://raw.githubusercontent.com/libretro-thumbnails/Nintendo_-_Nintendo_3DS/master/Named_Boxarts/";
    private static final int MAX_ART_BYTES = 4 * 1024 * 1024;
    private static final int MAX_PARTITION_OFFSET = 32 * 1024 * 1024;
    private final Activity activity;
    private final SharedPreferences metadata;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService queue = Executors.newFixedThreadPool(2);
    private final File imageCache;
    private JSONObject titles;
    private JSONObject serials;
    private JSONObject names;
    private volatile boolean closed;

    GaemboyCoverLoader(Activity activity) {
        this.activity = activity;
        this.metadata = activity.getSharedPreferences("gaemboy_3ds_cover_matches_v1", Activity.MODE_PRIVATE);
        this.imageCache = new File(activity.getCacheDir(), "gaemboy3ds-cover-art");
    }

    void close() {
        closed = true;
        queue.shutdownNow();
    }

    /** Returns only an app-owned cached cover file; no raw content:// access from WebView. */
    File cachedFile(Uri uri) {
        return new File(imageCache, stableKey(uri) + ".png");
    }

    /** Warm artwork on the cover loader's existing workers; never hash/upload the ROM. */
    void prefetch(Uri uri, String gameName, Runnable onReady) {
        File destination=cachedFile(uri);
        if (closed || destination.isFile()) return;
        // Construct this placeholder on the UI thread, not in the worker.
        ImageView placeholder=new ImageView(activity);
        placeholder.setTag(uri.toString());
        try {
            queue.execute(() -> {
                load(uri, gameName, stableKey(uri), placeholder, null);
                if (destination.isFile() && !closed && onReady!=null) ui.post(onReady);
            });
        } catch (java.util.concurrent.RejectedExecutionException ignored) { }
    }

    /** Immediately renders a locally generated cover; an online image may replace it later. */
    View create(Uri uri, String gameName, boolean large) {
        return create(uri, gameName, large, null);
    }

    /** The optional backdrop uses the same decoded cover, without more ROM or network reads. */
    View create(Uri uri, String gameName, boolean large, ImageView backdrop) {
        FrameLayout root = new FrameLayout(activity);
        root.setBackground(round(0xFF351C42, 9));
        root.setClipToOutline(true);
        root.setContentDescription("Copertina: " + gameName);

        String title = readableTitle(gameName);
        LinearLayout fake = new LinearLayout(activity);
        fake.setOrientation(LinearLayout.HORIZONTAL);
        fake.setGravity(Gravity.CENTER_VERTICAL);
        TextView spine = new TextView(activity);
        spine.setText("3DS");
        spine.setRotation(270f);
        spine.setGravity(Gravity.CENTER);
        spine.setTextColor(0xFFF9E5F0);
        spine.setTextSize(9);
        spine.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        spine.setBackground(round(0xFFB32D6B, 3));
        fake.addView(spine, new LinearLayout.LayoutParams(dp(20), -1));
        LinearLayout coverBody = new LinearLayout(activity);
        coverBody.setOrientation(LinearLayout.VERTICAL);
        coverBody.setGravity(Gravity.CENTER);
        coverBody.setPadding(dp(7), dp(6), dp(7), dp(6));
        TextView emblem = new TextView(activity);
        emblem.setText("GAEMBOY 3DS");
        emblem.setTextSize(large ? 10 : 8);
        emblem.setTextColor(0xFFF8B8D7);
        emblem.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        emblem.setGravity(Gravity.CENTER);
        coverBody.addView(emblem);
        TextView heading = new TextView(activity);
        heading.setText(title);
        heading.setGravity(Gravity.CENTER);
        heading.setTextColor(Color.WHITE);
        heading.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        heading.setTextSize(large ? 14 : 12);
        heading.setMaxLines(4);
        heading.setEllipsize(TextUtils.TruncateAt.END);
        coverBody.addView(heading, new LinearLayout.LayoutParams(-1, -2));
        fake.addView(coverBody, new LinearLayout.LayoutParams(0, -1, 1f));
        root.addView(fake, new FrameLayout.LayoutParams(-1, -1));

        ImageView image = new ImageView(activity);
        // Fill the rounded cover bounds edge to edge, cropping instead of letterboxing.
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        // No inner background: the original boxart touches the rounded edges.
        image.setVisibility(View.GONE);
        image.setTag(uri.toString());
        root.addView(image, new FrameLayout.LayoutParams(-1, -1));
        if (backdrop != null) backdrop.setTag(uri.toString());
        final String key = stableKey(uri);
        try {
            queue.execute(() -> load(uri, gameName, key, image, backdrop));
        } catch (java.util.concurrent.RejectedExecutionException ignored) { }
        return root;
    }

    private void load(Uri uri, String label, String key, ImageView image, ImageView backdrop) {
        if (closed) return;
        try {
            File cached = new File(imageCache, key + ".png");
            if (cached.isFile()) {
                Bitmap b = decodeScaled(cached);
                if (b != null) { present(uri, image, backdrop, b); return; }
                // Corrupt cached thumbnails can be replaced without affecting saves.
                cached.delete();
            }
            String cover = metadata.getString("cover:" + key, null);
            if (cover == null) {
                ensureIndex();
                String[] identity = readHeader(uri);
                cover = identity == null ? null : titles.optString(identity[0], "");
                if (TextUtils.isEmpty(cover) && identity != null)
                    cover = serials.optString(identity[1], "");
                if (TextUtils.isEmpty(cover))
                    cover = names.optString(normalize(label), "");
                if (cover == null) cover = "";
                metadata.edit().putString("cover:" + key, cover).apply();
            }
            // Fallback remains generated: never send any ROM bytes to the network.
            if (closed || cover.isEmpty() || cover.contains("/") || cover.contains("\\")) return;
            Bitmap result = fetchAndCache(cover, cached);
            if (result != null) present(uri, image, backdrop, result);
        } catch (Exception exception) {
            Log.d(LOG, "Boxart not available: " + exception.getClass().getSimpleName());
        }
    }

    private void present(Uri uri, ImageView image, ImageView backdrop, Bitmap result) {
        if (closed) return;
        ui.post(() -> {
            if (closed || activity.isFinishing() || activity.isDestroyed() ||
                    !uri.toString().equals(image.getTag())) return;
            image.setImageBitmap(result);
            image.setVisibility(View.VISIBLE);
            if (backdrop != null && uri.toString().equals(backdrop.getTag())) {
                backdrop.setImageBitmap(result);
                backdrop.setVisibility(View.VISIBLE);
            }
        });
    }

    private synchronized void ensureIndex() throws Exception {
        if (titles != null) return;
        try (InputStream input = activity.getAssets().open("gaemboy3ds_cover_index.json")) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = input.read(buf)) != -1;) bytes.write(buf, 0, n);
            JSONObject index = new JSONObject(bytes.toString("UTF-8"));
            JSONObject parsedTitles = index.getJSONObject("byTitle");
            JSONObject parsedSerials = index.getJSONObject("bySerial");
            JSONObject parsedNames = index.getJSONObject("byName");
            titles = parsedTitles;
            serials = parsedSerials;
            names = parsedNames;
        }
    }

    /** NCCH header can be nested in NCSD. Read a few bytes, not a 1-4 GB ROM. */
    private String[] readHeader(Uri uri) {
        try (InputStream input = activity.getContentResolver().openInputStream(uri)) {
            if (input == null) return null;
            byte[] header = new byte[512];
            if (!readExactly(input, header)) return null;
            String magic = new String(header, 0x100, 4, StandardCharsets.US_ASCII);
            if ("NCSD".equals(magic)) {
                long mediaOffset = uint32le(header, 0x120);
                long mediaSize = uint32le(header, 0x124);
                long offset = mediaOffset * 512L;
                if (mediaSize <= 0 || offset < 512 || offset > MAX_PARTITION_OFFSET)
                    return null;
                skipExactly(input, offset - 512);
                if (!readExactly(input, header)) return null;
            } else if (!"NCCH".equals(magic)) {
                return null;
            }
            if (!"NCCH".equals(new String(header, 0x100, 4, StandardCharsets.US_ASCII)))
                return null;
            String serial = new String(header, 0x150, 16, StandardCharsets.US_ASCII);
            int zero = serial.indexOf(0);
            if (zero >= 0) serial = serial.substring(0, zero);
            serial = serial.trim().toUpperCase(Locale.ROOT);
            if (!serial.matches("(?:CTR|KTR)-(?:P-)?[A-Z0-9]{4}")) serial = "";
            StringBuilder id = new StringBuilder(16);
            for (int i = 0x11f; i >= 0x118; i--)
                id.append(String.format(Locale.ROOT, "%02X", header[i] & 0xFF));
            return new String[]{id.toString(), serial};
        } catch (Exception exception) {
            return null;
        }
    }

    private static boolean readExactly(InputStream input, byte[] bytes) throws java.io.IOException {
        int n = 0;
        while (n < bytes.length) {
            int k = input.read(bytes, n, bytes.length - n);
            if (k < 0) return false;
            if (k == 0) continue;
            n += k;
        }
        return true;
    }

    private static void skipExactly(InputStream input, long count) throws java.io.IOException {
        while (count > 0) {
            long skipped = input.skip(count);
            if (skipped > 0) { count -= skipped; continue; }
            if (input.read() == -1) throw new java.io.EOFException();
            count--;
        }
    }

    private static long uint32le(byte[] b, int i) {
        return ((long) b[i] & 255L) | (((long) b[i + 1] & 255L) << 8) |
                (((long) b[i + 2] & 255L) << 16) | (((long) b[i + 3] & 255L) << 24);
    }

    private Bitmap fetchAndCache(String filename, File target) {
        HttpURLConnection conn = null;
        try {
            String path = URLEncoder.encode(filename, "UTF-8").replace("+", "%20");
            URL address = new URL(LIBRETRO + path);
            conn = (HttpURLConnection) address.openConnection();
            conn.setConnectTimeout(3500);
            conn.setReadTimeout(6000);
            conn.setInstanceFollowRedirects(true);
            if (conn.getResponseCode() != 200 || conn.getContentLength() > MAX_ART_BYTES) return null;
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(64 * 1024);
            try (InputStream stream = conn.getInputStream()) {
                byte[] buf = new byte[16 * 1024];
                for (int n; (n = stream.read(buf)) != -1;) {
                    if (bytes.size() + n > MAX_ART_BYTES) return null;
                    bytes.write(buf, 0, n);
                }
            }
            byte[] raw = bytes.toByteArray();
            Bitmap bitmap = decodeScaled(raw);
            if (bitmap == null) return null;
            imageCache.mkdirs();
            File tmp = new File(imageCache, target.getName() + ".tmp");
            try (FileOutputStream stream = new FileOutputStream(tmp)) {
                stream.write(raw);
            }
            if (!tmp.renameTo(target)) tmp.delete();
            return bitmap;
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static Bitmap decodeScaled(File file) {
        BitmapFactory.Options size = new BitmapFactory.Options();
        size.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), size);
        if (size.outWidth <= 0 || size.outHeight <= 0 ||
                size.outWidth > 4096 || size.outHeight > 4096) return null;
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample(size.outWidth, size.outHeight);
        return BitmapFactory.decodeFile(file.getAbsolutePath(), opts);
    }

    private static Bitmap decodeScaled(byte[] raw) {
        BitmapFactory.Options size = new BitmapFactory.Options();
        size.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(raw, 0, raw.length, size);
        if (size.outWidth <= 0 || size.outHeight <= 0 ||
                size.outWidth > 4096 || size.outHeight > 4096) return null;
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample(size.outWidth, size.outHeight);
        return BitmapFactory.decodeByteArray(raw, 0, raw.length, opts);
    }
    private static int sample(int w, int h) {
        int n = 1;
        while (w / n > 512 || h / n > 512) n *= 2;
        return n;
    }

    static String normalize(String s) {
        if (s == null) return "";
        s = s.replaceAll("(?i)\\.(?:3ds|cci|cxi|3dsx|elf|png)$", "");
        s = s.replaceAll("\\([^)]*\\)|\\[[^]]*\\]", " ");
        s = java.text.Normalizer.normalize(s.replace("&", " and "), java.text.Normalizer.Form.NFKD)
                .replaceAll("\\p{M}", "");
        return s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim();
    }
    private static String readableTitle(String s) {
        if (s == null) return "3DS";
        return s.replace('_', ' ').replaceAll("(?i)\\.(3ds|cci|cxi|3dsx|elf)$", "");
    }
    private static String stableKey(Uri uri) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(
                    uri.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder(24);
            for (int i = 0; i < 12; i++) out.append(String.format(Locale.ROOT, "%02x", digest[i] & 255));
            return out.toString();
        } catch (Exception ignored) {
            return Integer.toHexString(uri.toString().hashCode());
        }
    }
    private int dp(int value) { return Math.round(activity.getResources().getDisplayMetrics().density * value); }
    private GradientDrawable round(int color, int radius) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(radius));
        return bg;
    }
}
