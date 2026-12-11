package org.citra.citra_emu.gaemboy;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Binder;
import android.os.ParcelFileDescriptor;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileNotFoundException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;

/** Read-only library metadata for the signed GAEMBOY app: display names and chosen covers. */
public final class GaemboyLibraryProvider extends ContentProvider {
    private static final String GAEMBOY_PACKAGE = "com.gaemboy.android";
    private static final String GAEMBOY_CERT_SHA256 =
            "86e1d0ef4ee5993fedb544b5c49364e6b781d9371282cd15fa32399a58f2a19b";

    @Override public boolean onCreate() { return true; }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sortOrder) {
        requireGaemboy();
        String rom = uri.getQueryParameter("uri");
        MatrixCursor cursor = new MatrixCursor(new String[]{"name", "cover"});
        JSONObject game = find(rom);
        if (game != null) cursor.addRow(new Object[]{game.optString("name", ""), cover(rom) == null ? 0 : 1});
        return cursor;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        requireGaemboy();
        if (!"r".equals(mode)) throw new FileNotFoundException("read only");
        File cover = cover(uri.getQueryParameter("uri"));
        if (cover == null) throw new FileNotFoundException("cover");
        return ParcelFileDescriptor.open(cover, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    private JSONObject find(String rom) {
        if (rom == null || rom.isEmpty()) return null;
        SharedPreferences prefs = getContext().getSharedPreferences("gaemboy_3ds_library_v1", Context.MODE_PRIVATE);
        try {
            JSONArray games = new JSONArray(prefs.getString("games", "[]"));
            for (int i = 0; i < games.length(); i++) {
                JSONObject game = games.optJSONObject(i);
                if (game != null && rom.equals(game.optString("uri"))) return game;
            }
        } catch (Exception ignored) { }
        return null;
    }

    private File cover(String rom) {
        if (find(rom) == null) return null;
        String id = sha12(rom);
        File custom = new File(new File(getContext().getFilesDir(), "gaemboy3ds-custom-covers"), id + ".png");
        if (custom.isFile()) return custom;
        File automatic = new File(new File(getContext().getCacheDir(), "gaemboy3ds-cover-art"), id + ".png");
        return automatic.isFile() ? automatic : null;
    }

    private void requireGaemboy() {
        PackageManager pm = getContext().getPackageManager();
        String[] callers = pm.getPackagesForUid(Binder.getCallingUid());
        if (callers != null) for (String caller : callers) {
            if (!GAEMBOY_PACKAGE.equals(caller)) continue;
            try {
                PackageInfo info = pm.getPackageInfo(caller, PackageManager.GET_SIGNING_CERTIFICATES);
                Signature[] signatures = info.signingInfo == null ? null : info.signingInfo.getApkContentsSigners();
                if (signatures != null) for (Signature signature : signatures)
                    if (GAEMBOY_CERT_SHA256.equals(sha256(signature.toByteArray()))) return;
            } catch (Exception ignored) { }
        }
        throw new SecurityException("GAEMBOY only");
    }

    private static String sha12(String value) {
        return sha256(value.getBytes(StandardCharsets.UTF_8)).substring(0, 24);
    }

    private static String sha256(byte[] value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value);
            StringBuilder out = new StringBuilder(digest.length * 2);
            for (byte b : digest) out.append(String.format(Locale.ROOT, "%02x", b & 255));
            return out.toString();
        } catch (Exception error) {
            return "";
        }
    }

    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String selection, String[] args) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { throw new UnsupportedOperationException(); }
}
