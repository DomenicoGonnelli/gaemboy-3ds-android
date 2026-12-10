/* Gaemboy 3DS: local preview gallery indexed by the currently running ROM.
 * Actual savestates remain owned by Azahar. SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.citra.citra_emu.gaemboy;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.view.PixelCopy;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

final class GaemboyStatePreview {
    private GaemboyStatePreview() { }
    private static final String INDEX = "gaemboy_3ds_previews_index_v32";
    private static String key(Uri uri) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(
                uri.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 12; i++) sb.append(String.format(Locale.ROOT, "%02x", digest[i] & 255));
            return sb.toString();
        } catch (Exception ignored) { return Integer.toHexString(uri.toString().hashCode()); }
    }
    private static File dir(Activity a, long title) {
        return new File(a.getFilesDir(), "gaemboy_3ds_previews/" + Long.toHexString(title));
    }
    private static File file(Activity a, int slot) {
        long title = GaemboyAzaharBridge.currentTitleId();
        return title == 0L ? null : new File(dir(a, title), "slot_" + slot + ".jpg");
    }
    static Bitmap cached(Activity a, int slot) {
        File f = file(a, slot);
        if (f == null || !f.isFile()) return null;
        BitmapFactory.Options opt = new BitmapFactory.Options();
        opt.inSampleSize = 2;
        return BitmapFactory.decodeFile(f.getAbsolutePath(), opt);
    }
    static final class Preview {
        final int slot;
        final long modified;
        final File image;
        Preview(int slot, long modified, File image) {
            this.slot = slot; this.modified = modified; this.image = image;
        }
    }
    /** Only previews captured by the GAEMBOY pause menu can be listed offline. */
    static List<Preview> listForGame(Activity a, Uri uri) {
        if (uri == null) return Collections.emptyList();
        String title = a.getSharedPreferences(INDEX, Context.MODE_PRIVATE).getString(key(uri), "");
        if (!title.matches("[0-9a-f]{1,16}")) return Collections.emptyList();
        final long id;
        try { id = Long.parseUnsignedLong(title, 16); }
        catch (NumberFormatException invalid) { return Collections.emptyList(); }
        List<Preview> out = new ArrayList<>();
        for (int slot = 0; slot <= 10; slot++) {
            File f = new File(dir(a, id), "slot_" + slot + ".jpg");
            if (f.isFile() && f.length() > 0 && f.length() < 3 * 1024 * 1024)
                out.add(new Preview(slot, f.lastModified(), f));
        }
        out.sort((left, right) -> Long.compare(right.modified, left.modified));
        return out;
    }
    static Bitmap previewBitmap(Preview preview) {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = 2;
        return BitmapFactory.decodeFile(preview.image.getAbsolutePath(), options);
    }
    static void captureState(Activity a, int slot) {
        capture(a, bitmap -> {
            long title = GaemboyAzaharBridge.currentTitleId();
            File f = title == 0L ? null : new File(dir(a, title), "slot_" + slot + ".jpg");
            if (f == null) return;
            if (!f.getParentFile().exists() && !f.getParentFile().mkdirs()) return;
            try (FileOutputStream stream = new FileOutputStream(f)) {
                Bitmap preview = thumbnail(bitmap, 360);
                boolean ok = preview.compress(Bitmap.CompressFormat.JPEG, 82, stream);
                if (preview != bitmap) preview.recycle();
                if (ok) {
                    Uri uri = GaemboyBackdrop.currentUri(a);
                    if (uri != null) {
                        SharedPreferences prefs = a.getSharedPreferences(INDEX, Context.MODE_PRIVATE);
                        prefs.edit().putString(key(uri), Long.toHexString(title)).apply();
                    }
                }
            } catch (Exception ignored) { }
        });
    }
    static void screenshot(Activity a) {
        capture(a, bitmap -> {
            try {
                String name = "Gaemboy3DS_" + System.currentTimeMillis() + ".png";
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ContentValues cv = new ContentValues();
                    cv.put(MediaStore.Images.Media.DISPLAY_NAME, name);
                    cv.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
                    cv.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Gaemboy3DS");
                    android.net.Uri uri = a.getContentResolver().insert(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
                    if (uri == null) throw new Exception("MediaStore non disponibile");
                    try (OutputStream out = a.getContentResolver().openOutputStream(uri)) {
                        if (out == null) throw new Exception("Impossibile scrivere lo screenshot");
                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
                    }
                } else {
                    File dest = new File(a.getExternalFilesDir(Environment.DIRECTORY_PICTURES), name);
                    try (FileOutputStream out = new FileOutputStream(dest)) {
                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
                    }
                }
                Toast.makeText(a, "Screenshot salvato", Toast.LENGTH_SHORT).show();
            } catch (Exception e) {
                Toast.makeText(a, "Screenshot non salvato: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        });
    }
    /**
     * The old portrait screenshots are left untouched. A derived thumbnail is
     * generated on the WebView image-request thread (not the Android UI thread).
     * PixelCopy captures the emulator surface, never the Android buttons.
     * Standard portrait layouts are rearranged as 400:240 + 320:240, side by side.
     * Unrecognized landscape/custom layouts are shown intact, never center-cropped.
     */
    static synchronized File horizontalPreview(File source) {
        if (source == null || !source.isFile() || !source.getName().matches("slot_[0-9]+\\.jpg"))
            return source;
        File output = new File(source.getParentFile(),
                source.getName().replace(".jpg", "_dual_v36.jpg"));
        if (output.isFile() && output.length() > 0 &&
                output.lastModified() >= source.lastModified()) return output;
        Bitmap input = null;
        Bitmap combined = null;
        File temp = new File(output.getParentFile(), output.getName() + ".tmp");
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(source.getAbsolutePath(), bounds);
            if (bounds.outWidth < 16 || bounds.outHeight < 16 ||
                    bounds.outWidth > 12000 || bounds.outHeight > 12000) return source;
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = 1;
            while (bounds.outWidth / options.inSampleSize > 1400 ||
                    bounds.outHeight / options.inSampleSize > 2400) options.inSampleSize *= 2;
            input = BitmapFactory.decodeFile(source.getAbsolutePath(), options);
            if (input == null) return source;
            combined = composeScreens(input);
            if (combined == null) return source;
            try (FileOutputStream stream = new FileOutputStream(temp)) {
                if (!combined.compress(Bitmap.CompressFormat.JPEG, 88, stream)) return source;
            }
            // Avoid touching existing images if storage space is exhausted.
            if (!temp.renameTo(output)) return source;
            if (output.lastModified() < source.lastModified())
                output.setLastModified(source.lastModified());
            return output;
        } catch (Exception problem) {
            return source;
        } finally {
            if (input != null) input.recycle();
            if (combined != null) combined.recycle();
            if (temp.isFile()) temp.delete();
        }
    }

    /** Compose two 3DS panels without stretching either native screen ratio. */
    private static Bitmap composeScreens(Bitmap input) {
        final int outW = 752, outH = 264;
        Bitmap output = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(output);
        canvas.drawColor(Color.rgb(34, 22, 47));
        Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
        int width = input.getWidth(), height = input.getHeight();
        if (height >= width * 1.25f) {
            // Typical 3DS portrait configuration: wide top and narrower bottom,
            // stacked on one SurfaceView. Screen geometry is 5:3 and 4:3.
            int topY = firstContentRow(input);
            int screenH = Math.min(Math.round(width * 3f / 5f), (height - topY) / 2);
            if (screenH < 4) return output;
            int topW = Math.min(width, Math.round(screenH * 5f / 3f));
            int bottomW = Math.min(width, Math.round(screenH * 4f / 3f));
            int topX = (width - topW) / 2;
            int bottomY = Math.min(height - screenH,
                    findLowerStart(input, topY + screenH, screenH));
            int bottomX = (width - bottomW) / 2;
            canvas.drawBitmap(input,
                    new Rect(topX, topY, topX + topW, topY + screenH),
                    new Rect(8, 12, 408, 252), paint);
            canvas.drawBitmap(input,
                    new Rect(bottomX, bottomY, bottomX + bottomW, bottomY + screenH),
                    new Rect(424, 12, 744, 252), paint);
        } else {
            // Side-by-side/custom landscape: retain both native-screen regions
            // in the original framebuffer without assuming a cropping layout.
            float scale = Math.min(736f / width, 240f / height);
            int destW = Math.max(1, Math.round(width * scale));
            int destH = Math.max(1, Math.round(height * scale));
            int left = (outW - destW) / 2;
            int top = (outH - destH) / 2;
            canvas.drawBitmap(input, new Rect(0, 0, width, height),
                    new Rect(left, top, left + destW, top + destH), paint);
        }
        return output;
    }

    /** Detect an initial letterbox above the emulator screens, if present. */
    private static int firstContentRow(Bitmap bitmap) {
        int w = bitmap.getWidth(), h = bitmap.getHeight();
        int step = Math.max(1, h / 300);
        int limit = Math.min(h / 3, Math.round(w * .29f));
        int background = bitmap.getPixel(w / 40, h - 1);
        for (int y = 0; y < limit; y += step) {
            if (activeRow(bitmap, y, background)) return y;
        }
        return 0;
    }

    private static int findLowerStart(Bitmap bitmap, int expected, int screenH) {
        int h = bitmap.getHeight(), w = bitmap.getWidth();
        int start = Math.min(h - screenH, Math.max(0, expected));
        int bg = bitmap.getPixel(w / 40, h - 1);
        // Scan only forward across a possible small gap between the screens.
        if (activeRow(bitmap, start, bg)) return start;
        int end = Math.min(h - screenH, start + Math.max(1, screenH / 5));
        int step = Math.max(1, screenH / 120);
        for (int y = start + step; y <= end; y += step) {
            if (activeRow(bitmap, y, bg)) return y;
        }
        return start;
    }

    private static boolean activeRow(Bitmap bmp, int y, int background) {
        int w = bmp.getWidth();
        int hits = 0;
        int r = Color.red(background), g = Color.green(background), b = Color.blue(background);
        for (int i = 0; i < 44; i++) {
            int c = bmp.getPixel((i + 2) * (w - 1) / 48, y);
            int delta = Math.abs(Color.red(c) - r) +
                    Math.abs(Color.green(c) - g) + Math.abs(Color.blue(c) - b);
            if (delta > 62 && ++hits >= 8) return true;
        }
        return false;
    }

    private interface Callback { void done(Bitmap bitmap); }
    private static SurfaceView gameSurface(View v) {
        if (v instanceof SurfaceView) {
            SurfaceView surface = (SurfaceView) v;
            if (surface.getWidth() > 0 && surface.getHeight() > 0 && surface.getHolder().getSurface().isValid())
                return surface;
        }
        if (v instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) v;
            for (int i = 0; i < group.getChildCount(); i++) {
                SurfaceView s = gameSurface(group.getChildAt(i));
                if (s != null) return s;
            }
        }
        return null;
    }
    private static void capture(Activity a, Callback callback) {
        if (Build.VERSION.SDK_INT < 26) {
            Toast.makeText(a, "Screenshot supportati da Android 8 in poi", Toast.LENGTH_SHORT).show();
            return;
        }
        SurfaceView surface = gameSurface(a.findViewById(android.R.id.content));
        if (surface == null) {
            Toast.makeText(a, "Schermo di gioco non disponibile", Toast.LENGTH_SHORT).show();
            return;
        }
        Bitmap bitmap = Bitmap.createBitmap(Math.max(1, surface.getWidth()),
                Math.max(1, surface.getHeight()), Bitmap.Config.ARGB_8888);
        PixelCopy.request(surface, bitmap, result -> {
            if (result == PixelCopy.SUCCESS) callback.done(bitmap);
            bitmap.recycle();
        }, new Handler(Looper.getMainLooper()));
    }
    private static Bitmap thumbnail(Bitmap input, int maxWidth) {
        float scale = Math.min(1f, ((float) maxWidth) / Math.max(1, input.getWidth()));
        int width = Math.max(1, Math.round(input.getWidth() * scale));
        int height = Math.max(1, Math.round(input.getHeight() * scale));
        return Bitmap.createScaledBitmap(input, width, height, true);
    }
}
