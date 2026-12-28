/* GAEMBOY 3DS self-update check; GPL-3.0-or-later */
package org.citra.citra_emu.gaemboy;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;

import org.citra.citra_emu.BuildConfig;
import org.citra.citra_emu.R;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * The APK is sideloaded, so nothing updates it automatically. On start we read a tiny
 * manifest published with the GAEMBOY site and offer the new APK. Builds older than
 * minVersionCode get a dialog that cannot be dismissed.
 */
public final class GaemboyUpdateCheck {
    private static final String MANIFEST_URL = "https://gaemboy.com/apps/gaemboy-3ds.json";
    private static final String DEFAULT_APK_URL =
            "https://github.com/DomenicoGonnelli/gaemboy-3ds-android/releases/latest/download/gaemboy-3ds.apk";
    private static final String PREFS = "gaemboy_update";
    private static final long REMIND_MS = 24L * 60 * 60 * 1000;
    private static boolean shownThisProcess;

    private GaemboyUpdateCheck() { }

    /** @param mandatoryOnly only interrupt for required updates (used while a game is starting). */
    public static void check(Activity activity, boolean mandatoryOnly) {
        new Thread(() -> {
            JSONObject manifest = fetch();
            if (manifest == null) return;
            long latest = manifest.optLong("versionCode", 0);
            long min = manifest.optLong("minVersionCode", 0);
            String url = manifest.optString("url", DEFAULT_APK_URL);
            String name = manifest.optString("versionName", "");
            long current = BuildConfig.VERSION_CODE;
            if (current >= latest && current >= min) return;
            boolean mandatory = current < min;
            if (!mandatory && mandatoryOnly) return;
            activity.runOnUiThread(() -> show(activity, mandatory, latest, name, url));
        }, "GaemboyUpdateCheck").start();
    }

    private static JSONObject fetch() {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(MANIFEST_URL + "?t=" + System.currentTimeMillis()).openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(8000);
            c.setUseCaches(false);
            if (c.getResponseCode() != HttpURLConnection.HTTP_OK) return null;
            StringBuilder sb = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"))) {
                for (String line; (line = r.readLine()) != null; ) sb.append(line);
            }
            return new JSONObject(sb.toString());
        } catch (Exception ignored) {
            return null; // Offline or manifest unavailable: never block the user.
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private static void show(Activity activity, boolean mandatory, long latest, String name,
                             String url) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        SharedPreferences prefs = activity.getSharedPreferences(PREFS, Activity.MODE_PRIVATE);
        String key = "dismissed_" + latest;
        if (!mandatory) {
            if (shownThisProcess) return;
            if (System.currentTimeMillis() - prefs.getLong(key, 0) < REMIND_MS) return;
        }
        shownThisProcess = true;
        String version = name.isEmpty() ? "" : " " + name;
        AlertDialog.Builder b = new AlertDialog.Builder(activity)
                .setTitle(mandatory ? R.string.gaemboy_update_required_title : R.string.gaemboy_update_title)
                .setMessage(activity.getString(
                        mandatory ? R.string.gaemboy_update_required_message : R.string.gaemboy_update_message,
                        version))
                .setCancelable(!mandatory)
                .setPositiveButton(R.string.gaemboy_update_action, (d, w) -> {
                    try {
                        activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    } catch (Exception ignored) { }
                    if (mandatory) activity.finish();
                });
        if (!mandatory) {
            b.setNegativeButton(R.string.gaemboy_update_later, (d, w) ->
                    prefs.edit().putLong(key, System.currentTimeMillis()).apply());
        }
        b.show();
    }
}
