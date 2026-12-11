/* Sends in-game saves to the GAEMBOY app for its premium cloud backup. GPL-3.0-or-later */
package org.citra.citra_emu.gaemboy;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.TextView;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * While a game runs, polls its save folder (Azahar writes it on every in-game save)
 * and, once a change settles, zips it and hands it to GAEMBOY, which uploads it for
 * premium users and replies through a PendingIntent so we can show the toast.
 */
public final class GaemboyCloudSave {
    private static final String GAEMBOY_PACKAGE = "com.gaemboy.android";
    private static final String ACTION_SAVE = "com.gaemboy.android.N3DS_SAVE";
    private static final String ACTION_REPLY = ".GAEMBOY_CLOUD_SAVE_RESULT";
    private static final String ZEROS = "00000000000000000000000000000000";
    private static final long POLL_MS = 2000;
    private static final String EXTRA_RESTORE_TITLE = "gaemboy.restoreTitle";
    private static final String EXTRA_RESTORE_SAVE = "gaemboy.restoreSave";
    private static final int LOCAL_BG = 0xF234C759;
    private static final int CLOUD_BG = 0xF2007AFF;
    private static TextView toastView;

    private static Handler worker;
    private static Context app;
    private static volatile Activity current;
    private static boolean replyRegistered;
    private static long titleId;
    private static String lastFingerprint;
    private static String pendingFingerprint;

    private GaemboyCloudSave() { }

    private static final String TAG = "GaemboyCloudSave";

    static synchronized void start(Activity activity) {
        if (!gaemboyInstalled(activity)) { Log.i(TAG, "GAEMBOY not installed: cloud saves off"); return; }
        Log.i(TAG, "start");
        app = activity.getApplicationContext();
        if (worker == null) {
            HandlerThread thread = new HandlerThread("gaemboy-cloud-save");
            thread.start();
            worker = new Handler(thread.getLooper());
        }
        if (!replyRegistered) {
            ContextCompat.registerReceiver(app, new BroadcastReceiver() {
                @Override public void onReceive(Context context, Intent intent) { showResult(intent.getStringExtra("result")); }
            }, new IntentFilter(app.getPackageName() + ACTION_REPLY), ContextCompat.RECEIVER_NOT_EXPORTED);
            replyRegistered = true;
        }
        current = activity;
        worker.removeCallbacksAndMessages(null);
        worker.post(() -> { titleId = 0; lastFingerprint = null; pendingFingerprint = null; });
        worker.postDelayed(() -> poll(false), POLL_MS);
    }

    /**
     * GAEMBOY passes the cloud save the user picked along with the launch intent;
     * unpack it over the title's save folder before the game boots.
     */
    static void restore(Activity activity, Bundle state) {
        Intent intent = activity.getIntent();
        if (intent == null) return;
        String title = intent.getStringExtra(EXTRA_RESTORE_TITLE);
        Uri uri = intent.getParcelableExtra(EXTRA_RESTORE_SAVE);
        // Consume once: recreating the activity must not roll the save back again.
        intent.removeExtra(EXTRA_RESTORE_TITLE);
        intent.removeExtra(EXTRA_RESTORE_SAVE);
        if (state != null || title == null || uri == null || !title.matches("[0-9a-f]{16}")
                || !(GAEMBOY_PACKAGE + ".gaemboy_files").equals(uri.getAuthority())) return;
        File dir = saveDir(activity, Long.parseUnsignedLong(title, 16));
        // Same volume as the save folder so the final swap is an atomic rename.
        File staging = new File(dir.getParentFile(), "data.gaemboy-restore");
        try {
            deleteTree(staging);
            if (!staging.mkdirs()) throw new IllegalStateException("cannot create " + staging);
            int files = 0;
            try (InputStream raw = activity.getContentResolver().openInputStream(uri);
                 ZipInputStream zip = new ZipInputStream(raw)) {
                byte[] buffer = new byte[64 * 1024];
                String root = staging.getCanonicalPath() + File.separator;
                for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                    File out = new File(staging, e.getName());
                    if (!out.getCanonicalPath().startsWith(root)) throw new SecurityException("bad entry " + e.getName());
                    if (e.isDirectory()) { out.mkdirs(); continue; }
                    out.getParentFile().mkdirs();
                    try (FileOutputStream o = new FileOutputStream(out)) {
                        for (int n; (n = zip.read(buffer)) > 0; ) o.write(buffer, 0, n);
                    }
                    files++;
                }
            }
            if (files == 0) throw new IllegalStateException("empty save");
            deleteTree(dir);
            if (!staging.renameTo(dir)) throw new IllegalStateException("move failed");
            Log.i(TAG, "restored cloud save for " + title + " (" + files + " files)");
            showToast(text("Salvataggio cloud caricato", "Cloud save loaded"), CLOUD_BG);
        } catch (Exception e) {
            Log.w(TAG, "restore failed", e);
            deleteTree(staging);
        }
    }

    private static void deleteTree(File f) {
        File[] children = f.listFiles();
        if (children != null) for (File c : children) deleteTree(c);
        f.delete();
    }

    static synchronized void stop(Activity activity) {
        if (activity == null || activity != current) return;
        current = null;
        // Last look on exit so a save made right before quitting still goes out.
        if (worker != null) {
            worker.removeCallbacksAndMessages(null);
            worker.post(() -> poll(true));
        }
    }

    private static void poll(boolean last) {
        if (!last && current == null) return;
        try {
            if (titleId == 0 && !last) {
                titleId = GaemboyAzaharBridge.currentTitleId();
                if (titleId != 0) Log.i(TAG, String.format(Locale.ROOT, "title %016x", titleId));
            }
            File dir = titleId == 0 ? null : saveDir(app, titleId);
            if (dir != null && dir.isDirectory()) {
                String fingerprint = fingerprint(dir);
                if (lastFingerprint == null) {
                    lastFingerprint = fingerprint; // state at boot: nothing new to back up
                    Log.i(TAG, "baseline " + dir);
                } else if (!fingerprint.equals(lastFingerprint)) {
                    // Send once the folder stops changing between two polls (or on exit).
                    if (last || fingerprint.equals(pendingFingerprint)) {
                        lastFingerprint = fingerprint;
                        pendingFingerprint = null;
                        showToast(text("Dati salvati in locale", "Data saved locally"), LOCAL_BG);
                        send(app, dir);
                    } else {
                        pendingFingerprint = fingerprint;
                    }
                }
            }
        } catch (Exception e) { Log.w(TAG, "poll failed", e); }
        if (!last && current != null) worker.postDelayed(() -> poll(false), POLL_MS);
    }

    private static File saveDir(Context context, long title) {
        String path = String.format(Locale.ROOT, "sdmc/Nintendo 3DS/%s/%s/title/%08x/%08x/data",
                ZEROS, ZEROS, (int) (title >>> 32), (int) title);
        return new File(GaemboyStorage.INSTANCE.rootDir(context), path);
    }

    private static String fingerprint(File dir) {
        StringBuilder out = new StringBuilder();
        File[] files = dir.listFiles();
        if (files == null) return "";
        java.util.Arrays.sort(files);
        for (File f : files) {
            if (f.isDirectory()) out.append(f.getName()).append('{').append(fingerprint(f)).append('}');
            else out.append(f.getName()).append(':').append(f.length()).append(':').append(f.lastModified()).append(';');
        }
        return out.toString();
    }

    private static void send(Context a, File dir) throws Exception {
        File outDir = new File(a.getCacheDir(), "gaemboy-cloud-saves");
        outDir.mkdirs();
        String titleHex = String.format(Locale.ROOT, "%016x", titleId);
        File zip = new File(outDir, titleHex + ".zip");
        try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(zip))) {
            addTree(out, dir, "");
        }
        Uri uri = FileProvider.getUriForFile(a, a.getPackageName() + ".cloudsaves", zip);
        Intent reply = new Intent(a.getPackageName() + ACTION_REPLY).setPackage(a.getPackageName());
        int flags = PendingIntent.FLAG_UPDATE_CURRENT
                | (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ? PendingIntent.FLAG_MUTABLE : 0);
        Intent intent = new Intent(ACTION_SAVE)
                .setPackage(GAEMBOY_PACKAGE)
                .setData(uri)
                .putExtra("titleId", titleHex)
                .putExtra("savedAt", System.currentTimeMillis())
                .putExtra("reply", PendingIntent.getBroadcast(a, 7761, reply, flags))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        a.grantUriPermission(GAEMBOY_PACKAGE, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        a.sendBroadcast(intent);
        Log.i(TAG, "sent " + titleHex + " (" + zip.length() + " bytes)");
    }

    private static void addTree(ZipOutputStream out, File dir, String prefix) throws Exception {
        File[] files = dir.listFiles();
        if (files == null) return;
        byte[] buffer = new byte[64 * 1024];
        for (File f : files) {
            String name = prefix + f.getName();
            if (f.isDirectory()) { addTree(out, f, name + "/"); continue; }
            out.putNextEntry(new ZipEntry(name));
            try (InputStream in = new FileInputStream(f)) {
                for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
            }
            out.closeEntry();
        }
    }

    private static void showResult(String result) {
        Log.i(TAG, "result " + result);
        if (app == null || !"cloud".equals(result)) return;
        showToast(text("Dati salvati sul server", "Data saved on the server"), CLOUD_BG);
    }

    private static String text(String it, String en) {
        return "it".equals(Locale.getDefault().getLanguage()) ? it : en;
    }

    /** Same look as GAEMBOY's save toast: pill at the top, green = local, blue = server. */
    private static void showToast(String message, int color) {
        new Handler(Looper.getMainLooper()).post(() -> {
            Activity a = current;
            FrameLayout root = a == null ? null : a.findViewById(android.R.id.content);
            if (root == null) {
                if (app != null) Toast.makeText(app, message, Toast.LENGTH_SHORT).show();
                return;
            }
            if (toastView != null && toastView.getParent() instanceof ViewGroup) {
                ((ViewGroup) toastView.getParent()).removeView(toastView);
            }
            TextView view = new TextView(a);
            view.setText(message);
            view.setTextColor(Color.WHITE);
            view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            view.setTypeface(Typeface.DEFAULT_BOLD);
            view.setSingleLine(true);
            view.setPadding(GaemboyUi.dp(a, 22), GaemboyUi.dp(a, 12), GaemboyUi.dp(a, 22), GaemboyUi.dp(a, 12));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(color);
            bg.setCornerRadius(GaemboyUi.dp(a, 20));
            view.setBackground(bg);
            view.setElevation(GaemboyUi.dp(a, 8));
            int top = GaemboyUi.dp(a, 16);
            WindowInsets insets = root.getRootWindowInsets();
            if (insets != null) top += insets.getSystemWindowInsetTop();
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            lp.topMargin = top;
            root.addView(view, lp);
            toastView = view;
            view.setAlpha(0f);
            view.setTranslationY(-GaemboyUi.dp(a, 12));
            view.animate().alpha(1f).translationY(0f).setDuration(300).start();
            view.postDelayed(() -> {
                if (view.getParent() instanceof ViewGroup) ((ViewGroup) view.getParent()).removeView(view);
                if (toastView == view) toastView = null;
            }, 2200);
        });
    }

    private static boolean gaemboyInstalled(Context context) {
        try {
            context.getPackageManager().getPackageInfo(GAEMBOY_PACKAGE, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }
}
