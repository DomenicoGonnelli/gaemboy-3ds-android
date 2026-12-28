/*
 * GAEMBOY 3DS Android UX33 - home parity with the web v5.5 library.
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * Only URI access granted by Android's Storage Access Framework is used. No
 * blanket storage permission and no ROM copying. Emulation is still Azahar.
 */
package org.citra.citra_emu.gaemboy;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.drawable.GradientDrawable;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.text.TextUtils;
import android.text.InputFilter;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.DateFormat;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** GAEMBOY: Home -> Gioco -> Menu. Other Azahar screens are opt-in only. */
public final class GaemboyHomeActivity extends Activity {
    // Home-only palette measured from web/azahar-web/web/home-v5.css and home-v5-5.css.
    // Never change GaemboyUi's global palette: the Azahar in-game UI stays intact.
    private static final int WEB_BG = 0xFF230020;
    private static final int WEB_SOFT = 0xFF7E2A63;
    private static final int WEB_PINK = 0xFFD61750;
    private static final int WEB_TEXT = 0xFFFFFFFF;
    private static final int WEB_DIM = 0xFFAFA1AE;
    private static final int WEB_BORDER = 0xFF743250;
    private static final int PICK_FILES = 3035;
    private static final int PICK_FOLDER = 3036;
    private static final int EXPORT_ROM = 3037;
    private static final int PICK_COVER = 3038;
    private static final String STORAGE = "gaemboy_3ds_library_v1";
    public static final String EXTRA_DETAILS_URI = "gaemboy.details_uri";
    private static final String KEY_GAMES = "games";
    private static final String KEY_FOLDER = "folder_tree_uri";
    private static final String KEY_HIDDEN = "hidden_uri_v32";
    private static final String[] EXTENSIONS = {".3ds", ".cci", ".cxi", ".3dsx", ".elf"};

    private final List<Game> games = new ArrayList<>();
    // Hidden ROMs stay hidden after a folder re-scan; explicit file import restores them.
    private final Set<String> hiddenUris = new HashSet<>();
    private final ExecutorService scanner = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private GaemboyCoverLoader covers;
    private LinearLayout content;
    private boolean screenBuilt;
    private boolean refreshOnReturn;
    private boolean scanning;
    private Uri pendingExport;
    private Uri pendingCoverGame;
    private GaemboyWebHome webHome;
    private final Set<String> warmingCovers = new HashSet<>();
    private String knownGames = "";

    private static final class Game {
        final Uri uri;
        String name;                 // GAEMBOY library alias; never renames the ROM
        final String originalName;   // stable original file name for cover lookup/export
        final long added;
        long played;
        Game(Uri uri, String name, long added, long played) {
            this(uri, name, name, added, played);
        }
        Game(Uri uri, String name, String originalName, long added, long played) {
            this.uri = uri;
            this.name = name;
            this.originalName = originalName;
            this.added = added;
            this.played = played;
        }
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(WEB_BG);
        getWindow().setNavigationBarColor(WEB_BG);
        prefs = getSharedPreferences(STORAGE, MODE_PRIVATE);
        if (state == null) GaemboyUpdateCheck.check(this, false);
        if (state != null && state.containsKey("gaemboy_pending_export"))
            pendingExport = Uri.parse(state.getString("gaemboy_pending_export", ""));
        if (state != null && state.containsKey("gaemboy_pending_cover"))
            pendingCoverGame = Uri.parse(state.getString("gaemboy_pending_cover", ""));
        covers = new GaemboyCoverLoader(this);
        GaemboyGameHud.register(getApplication());
        restore();
        drawHome();
        openRequestedDetails(getIntent());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        restore();
        drawHome();
        openRequestedDetails(intent);
    }

    /** GAEMBOY's "Più dettagli" opens this game's management sheet directly. */
    private void openRequestedDetails(Intent intent) {
        String uri = intent == null ? null : intent.getStringExtra(EXTRA_DETAILS_URI);
        if (uri == null) return;
        intent.removeExtra(EXTRA_DETAILS_URI);
        Game game = findGame(uri);
        if (game != null) showDetails(game);
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        if (pendingExport != null) out.putString("gaemboy_pending_export", pendingExport.toString());
        if (pendingCoverGame != null) out.putString("gaemboy_pending_cover", pendingCoverGame.toString());
        super.onSaveInstanceState(out);
    }

    @Override protected void onResume() {
        super.onResume();
        if(webHome!=null)webHome.resume();
        // Games launched from the GAEMBOY app are added to the stored library meanwhile.
        if (screenBuilt && !prefs.getString(KEY_GAMES, "[]").equals(knownGames)) {
            restore();
            refreshOnReturn = false;
            drawHome();
        } else if (screenBuilt && refreshOnReturn) {
            refreshOnReturn = false;
            drawHome();
        }
    }

    @Override protected void onPause() {
        if(webHome!=null)webHome.pause();
        super.onPause();
    }

    @Override protected void onDestroy() {
        if (webHome != null) {webHome.close();webHome=null;}
        scanner.shutdownNow();
        if (covers != null) covers.close();
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        if (webHome != null) webHome.onBack(() -> GaemboyHomeActivity.super.onBackPressed());
        else super.onBackPressed();
    }

    private int d(int n) { return GaemboyUi.dp(this, n); }
    private int screenWidthDp() {
        int width = getResources().getConfiguration().screenWidthDp;
        if (width > 0) return width;
        return Math.round(getResources().getDisplayMetrics().widthPixels /
                getResources().getDisplayMetrics().density);
    }
    private LinearLayout.LayoutParams lp(int w, int h) {
        return new LinearLayout.LayoutParams(w < 0 ? w : d(w), h < 0 ? h : d(h));
    }
    private FrameLayout.LayoutParams fp(int w, int h) {
        return new FrameLayout.LayoutParams(w < 0 ? w : d(w), h < 0 ? h : d(h));
    }
    private void pad(View v, int left, int top, int right, int bottom) {
        v.setPadding(d(left), d(top), d(right), d(bottom));
    }
    private String title(String file) {
        String s = file == null ? "Gioco 3DS" : file;
        s = s.replace('_', ' ').replaceAll("(?i)\\.(3ds|cci|cxi|3dsx|elf)$", "").trim();
        return s.isEmpty() ? "Gioco 3DS" : s;
    }
    private static boolean accepted(String raw) {
        if (raw == null) return false;
        String low = raw.toLowerCase(Locale.ROOT);
        for (String extension : EXTENSIONS) if (low.endsWith(extension)) return true;
        return false;
    }
    private String docName(Uri uri) { return docName(this, uri); }
    private static String docName(Context context, Uri uri) {
        try (Cursor c = context.getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst() && !c.isNull(0)) return c.getString(0);
        } catch (Exception ignored) { }
        String seg = uri.getLastPathSegment();
        return seg == null ? "" : seg;
    }
    private void restore() {
        knownGames = prefs.getString(KEY_GAMES, "[]");
        games.clear();
        hiddenUris.clear();
        try {
            JSONArray hidden = new JSONArray(prefs.getString(KEY_HIDDEN, "[]"));
            for (int h = 0; h < hidden.length(); h++) {
                String value = hidden.optString(h, "");
                if (!value.isEmpty()) hiddenUris.add(value);
            }
        } catch (Exception ignored) { }
        try {
            JSONArray entries = new JSONArray(prefs.getString(KEY_GAMES, "[]"));
            for (int i = 0; i < entries.length(); i++) {
                JSONObject row = entries.getJSONObject(i);
                Uri uri = Uri.parse(row.optString("uri", ""));
                if (!"content".equals(uri.getScheme())) continue;
                String alias = row.optString("name", "Gioco 3DS");
                String original = row.optString("fileName", alias);
                games.add(new Game(uri, alias, original,
                        row.optLong("added", 0), row.optLong("played", 0)));
            }
        } catch (Exception ignored) { }
        sort();
    }
    private void sort() {
        Collections.sort(games, (a, b) -> Long.compare(
                b.played > 0 ? b.played : b.added,
                a.played > 0 ? a.played : a.added));
    }
    private void persist() {
        JSONArray json = new JSONArray();
        for (Game g : games) {
            JSONObject j = new JSONObject();
            try {
                j.put("uri", g.uri.toString());
                j.put("name", g.name);
                j.put("fileName", g.originalName);
                j.put("added", g.added);
                j.put("played", g.played);
                json.put(j);
            } catch (Exception ignored) { }
        }
        JSONArray hidden = new JSONArray();
        for (String value : hiddenUris) hidden.put(value);
        knownGames = json.toString();
        prefs.edit().putString(KEY_GAMES, knownGames)
                .putString(KEY_HIDDEN, hidden.toString()).apply();
    }
    private String played(Game game) {
        if (game.played == 0) return "Non ancora avviato";
        return "Ultima partita · " + DateFormat.getDateTimeInstance(DateFormat.SHORT,
                DateFormat.SHORT).format(new Date(game.played));
    }
    private String added(Game game) {
        if (game.added <= 0) return "Gioco 3DS nella libreria";
        return "In libreria dal " + DateFormat.getDateInstance(DateFormat.SHORT)
                .format(new Date(game.added));
    }

    /*
     * UX34: the actual website's DOM/CSS/gestures render in a local WebView.
     * ROM access, import, state previews, editing and play remain Android-native.
     * Re-running drawHome refreshes data without destroying the WebView/scroll.
     */
    private void drawHome() {
        if (webHome == null) {
            webHome = new GaemboyWebHome(this,this::handleWebAction);
            setContentView(webHome.view());
        }
        screenBuilt=true;
        refreshWebHome();
    }

    private static String assetId(Uri uri) {
        try {
            byte[] digest=MessageDigest.getInstance("SHA-256").digest(
                    uri.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder id=new StringBuilder();
            for(int i=0;i<12;i++)id.append(String.format(Locale.ROOT,"%02x",digest[i]&255));
            return id.toString();
        } catch(Exception error) {return Integer.toHexString(uri.toString().hashCode());}
    }

    private File customCover(Uri uri) {
        return new File(new File(getFilesDir(),"gaemboy3ds-custom-covers"),assetId(uri)+".png");
    }

    private void refreshWebHome() {
        if (webHome==null || isFinishing() || isDestroyed()) return;
        JSONObject payload=new JSONObject();
        JSONArray jsonGames=new JSONArray();
        Map<String,File> resources=new HashMap<>();
        try {
            payload.put("hiddenCount",hiddenUris.size());
            payload.put("canScan",!prefs.getString(KEY_FOLDER,"").isEmpty());
            for (int position=0;position<games.size();position++) {
                Game game=games.get(position);
                JSONObject row=new JSONObject();
                String id=assetId(game.uri);
                row.put("uri",game.uri.toString());
                row.put("fileName",game.originalName);
                row.put("name",game.name);
                row.put("played",game.played);
                row.put("added",game.added);
                File custom=customCover(game.uri);
                File automatic=covers.cachedFile(game.uri);
                File cover=custom.isFile()?custom:automatic;
                if (cover.isFile()) {
                    String path="/gaemboy3ds-native/cover/"+id+".png";
                    row.put("cover",GaemboyWebHome.url(path,cover.lastModified()));
                    resources.put(path,cover);
                } else if (position<24 && warmingCovers.add(id)) {
                    // Index by ROM Title ID/serial via existing native cover loader.
                    covers.prefetch(game.uri,game.originalName,()->refreshWebHome());
                }
                JSONArray images=new JSONArray();
                for (GaemboyStatePreview.Preview shot:GaemboyStatePreview.listForGame(this,game.uri)) {
                    String path="/gaemboy3ds-native/preview/"+id+"-"+shot.slot+".jpg";
                    JSONObject preview=new JSONObject();
                    preview.put("slot",shot.slot);
                    preview.put("modified",shot.modified);
                    preview.put("url",GaemboyWebHome.url(path,shot.modified));
                    images.put(preview);
                    resources.put(path,shot.image);
                }
                row.put("previews",images);
                jsonGames.put(row);
            }
            payload.put("games",jsonGames);
            webHome.update(payload,resources);
        } catch(Exception error) {
            message("Non riesco ad aggiornare la libreria: "+error.getMessage());
        }
    }

    private Game findGame(String uriText) {
        for (Game game:games) if(game.uri.toString().equals(uriText))return game;
        return null;
    }

    private void handleWebAction(String operation,String gameUri,String value) {
        Game game=findGame(gameUri);
        switch(operation) {
            case "add":showImportChoice();break;
            case "scan":refreshFolder();break;
            case "restore":
                if(hiddenUris.isEmpty())return;
                hiddenUris.clear();persist();
                if (!prefs.getString(KEY_FOLDER,"").isEmpty())refreshFolder();
                else {drawHome();message("Per ripristinare i giochi rimossi, seleziona nuovamente le ROM.");}
                break;
            case "play":if(game!=null)play(game);break;
            case "rename":
                if (game==null)return;
                String label=value.trim();
                if (label.isEmpty() || label.length()>120) {message("Nome non valido.");return;}
                game.name=label;persist();drawHome();break;
            case "cover":if(game!=null)chooseCover(game);break;
            case "remove-cover":
                if(game!=null){
                    File custom=customCover(game.uri);
                    if (custom.isFile() && !custom.delete()) {message("Impossibile rimuovere la copertina personalizzata.");return;}
                    drawHome();
                }
                break;
            case "external":
                try {
                    Uri destination=Uri.parse(value);
                    String hostname=destination.getHost();
                    if (!"https".equals(destination.getScheme()) || hostname==null ||
                        !(hostname.equals("github.com") || hostname.equals("www.gnu.org")))return;
                    startActivity(new Intent(Intent.ACTION_VIEW,destination));
                } catch(Exception ignored) { }
                break;
            case "share":if(game!=null)shareGame(game);break;
            case "export":if(game!=null)exportGame(game);break;
            case "remove":if(game!=null)removeDialog(game);break;
            default:break;
        }
    }

    private void chooseCover(Game game) {
        pendingCoverGame=game.uri;
        Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("image/*");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {startActivityForResult(intent,PICK_COVER);}
        catch(Exception error) {pendingCoverGame=null;message("Non riesco ad aprire le immagini.");}
    }

    /** Bounded image import; neither the ROM nor an arbitrary file URL reaches JS. */
    private void saveCustomCover(Uri imageUri,Uri gameUri) {
        scanner.execute(()->{
            String error=null;
            try(InputStream input=getContentResolver().openInputStream(imageUri)) {
                if (input==null)throw new java.io.IOException("Immagine non leggibile");
                ByteArrayOutputStream bytes=new ByteArrayOutputStream();
                byte[] chunk=new byte[32768];int length,total=0;
                while((length=input.read(chunk))!=-1) {
                    total+=length;
                    if (total>6*1024*1024)throw new java.io.IOException("Immagine superiore a 6 MB");
                    bytes.write(chunk,0,length);
                }
                byte[] encoded=bytes.toByteArray();
                BitmapFactory.Options info=new BitmapFactory.Options();info.inJustDecodeBounds=true;
                BitmapFactory.decodeByteArray(encoded,0,encoded.length,info);
                if(info.outWidth<1 || info.outHeight<1 || info.outWidth>16000 || info.outHeight>16000)
                    throw new java.io.IOException("Dimensioni immagine non valide");
                BitmapFactory.Options scale=new BitmapFactory.Options();
                scale.inSampleSize=1;
                while(info.outWidth/scale.inSampleSize>900 || info.outHeight/scale.inSampleSize>900)
                    scale.inSampleSize*=2;
                Bitmap decoded=BitmapFactory.decodeByteArray(encoded,0,encoded.length,scale);
                if(decoded==null)throw new java.io.IOException("Formato immagine non supportato");
                File target=customCover(gameUri);
                File dir=target.getParentFile();
                if (!dir.isDirectory() && !dir.mkdirs())throw new java.io.IOException("Spazio locale non disponibile");
                File temp=new File(dir,target.getName()+".tmp");
                try(FileOutputStream output=new FileOutputStream(temp)) {
                    if(!decoded.compress(Bitmap.CompressFormat.PNG,90,output))
                        throw new java.io.IOException("Conversione immagine fallita");
                } finally {decoded.recycle();}
                File old=new File(dir,target.getName()+".previous");
                if(old.exists() && !old.delete())throw new java.io.IOException("Backup copertina occupato");
                boolean backedUp=target.exists() && target.renameTo(old);
                if(target.exists() && !backedUp)throw new java.io.IOException("Impossibile salvare la copertina precedente");
                if(!temp.renameTo(target)) {
                    if(backedUp)old.renameTo(target);
                    throw new java.io.IOException("Scrittura copertina fallita");
                }
                if(backedUp)old.delete();
            } catch(Exception failure) {error=failure.getMessage();}
            String finalError=error;
            main.post(()->{
                if(isFinishing()||isDestroyed())return;
                drawHome();
                if(finalError!=null)message("Copertina non aggiornata: "+finalError);
            });
        });
    }

    private TextView webButton(String text, boolean accent) {
        TextView b = GaemboyUi.label(this, text, 12.5f, WEB_TEXT, true);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(d(42));
        pad(b, 10, 7, 10, 7);
        b.setBackground(accent
                ? GaemboyUi.gradient(this, 0xFFE01E58, 0xFFA91648, 12)
                : GaemboyUi.outline(this, 0xFF42223D, 12, 0xFF75536A));
        b.setClickable(true);
        return b;
    }

    private void addHeader() {
        LinearLayout row = GaemboyUi.row(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        ImageView logo = new ImageView(this);
        logo.setImageResource(org.citra.citra_emu.R.drawable.gaemboy3ds_web_logo);
        logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        row.addView(logo, lp(46, 46));
        LinearLayout brand = GaemboyUi.col(this);
        LinearLayout.LayoutParams brandP = new LinearLayout.LayoutParams(0, -2, 1);
        brandP.leftMargin = d(11);
        TextView name = GaemboyUi.label(this, "GAEMBOY", 20, WEB_TEXT, true);
        name.setLetterSpacing(0.06f);
        brand.addView(name);
        TextView sub = GaemboyUi.label(this, "3DS", 10, 0xFFED7EA6, true);
        sub.setLetterSpacing(0.18f);
        brand.addView(sub);
        row.addView(brand, brandP);
        TextView settings = webButton("Impostazioni", false);
        settings.setTextSize(11);
        settings.setSingleLine(true);
        settings.setMinHeight(d(39));
        settings.setContentDescription("Impostazioni Gaemboy 3DS");
        settings.setOnClickListener(v -> showSettings());
        row.addView(settings, lp(104, 39));
        content.addView(row, lp(-1, 52));
        GaemboyUi.gap(content, this, 13);
        View line = new View(this);
        line.setBackgroundColor(0x24FFFFFF);
        content.addView(line, new LinearLayout.LayoutParams(-1, d(1)));
    }

    private void addImportPanel() {
        LinearLayout panel = GaemboyUi.col(this);
        panel.setBackground(GaemboyUi.outline(this, 0xFF3B1033, 19, WEB_BORDER));
        panel.setElevation(d(2));
        pad(panel, 13, 14, 13, 13);
        LinearLayout top = GaemboyUi.row(this);
        TextView icon = GaemboyUi.label(this, "+", 26, 0xFFF898B7, true);
        icon.setGravity(Gravity.CENTER);
        icon.setBackground(GaemboyUi.outline(this, 0xFF58213F, 13, WEB_BORDER));
        top.addView(icon, lp(45, 45));
        LinearLayout copy = GaemboyUi.col(this);
        LinearLayout.LayoutParams copyP = new LinearLayout.LayoutParams(0, -2, 1);
        copyP.leftMargin = d(13);
        TextView eyebrow = GaemboyUi.label(this, "LA TUA LIBRERIA", 10, 0xFFEF86AA, true);
        eyebrow.setLetterSpacing(.12f);
        copy.addView(eyebrow);
        GaemboyUi.gap(copy, this, 4);
        TextView title = GaemboyUi.label(this, games.isEmpty()
                ? "Pronto per giocare" : games.size() + (games.size() == 1 ? " gioco disponibile" : " giochi disponibili"),
                14, WEB_TEXT, true);
        copy.addView(title);
        GaemboyUi.gap(copy, this, 3);
        copy.addView(GaemboyUi.label(this, "I tuoi giochi restano sul dispositivo", 11, 0xFFD6C7D3, false));
        top.addView(copy, copyP);
        panel.addView(top, lp(-1, -2));
        GaemboyUi.gap(panel, this, 12);
        TextView add = webButton("+  Aggiungi gioco", true);
        add.setContentDescription("Aggiungi giochi 3DS dalla memoria del dispositivo");
        add.setOnClickListener(v -> showImportChoice());
        panel.addView(add, lp(-1, 43));
        content.addView(panel, lp(-1, -2));
    }

    private void addSection(String name, String trailing) {
        LinearLayout row = GaemboyUi.row(this);
        TextView heading = GaemboyUi.label(this, name, 12, 0xFFED91B6, true);
        heading.setLetterSpacing(.14f);
        row.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        if (trailing != null) row.addView(GaemboyUi.label(this, trailing, 11, WEB_DIM, false));
        content.addView(row, lp(-1, -2));
    }

    private void addEmpty() {
        LinearLayout box = GaemboyUi.col(this);
        box.setGravity(Gravity.CENTER);
        pad(box, 23, 29, 23, 30);
        box.setBackground(GaemboyUi.outline(this, 0xFF391431, 21, WEB_BORDER));
        TextView tile = GaemboyUi.label(this, "3DS", 29, 0xFFF48AAF, true);
        tile.setGravity(Gravity.CENTER);
        tile.setBackground(GaemboyUi.bg(this, 0xFF58233E, 18));
        box.addView(tile, lp(72, 72));
        GaemboyUi.gap(box, this, 14);
        box.addView(GaemboyUi.label(this, "Pronto a giocare?", 21, WEB_TEXT, true));
        GaemboyUi.gap(box, this, 10);
        TextView hint = GaemboyUi.label(this,
                "Aggiungi uno o più giochi 3DS. Puoi cominciare subito, senza configurazioni.",
                13, 0xFFD0BBC9, false);
        hint.setGravity(Gravity.CENTER);
        box.addView(hint);
        GaemboyUi.gap(box, this, 17);
        TextView action = webButton("+  Aggiungi gioco", true);
        action.setOnClickListener(v -> showImportChoice());
        box.addView(action, lp(-1, 43));
        content.addView(box, lp(-1, -2));
    }

    private View cover(Game g, boolean large, ImageView matchingBackdrop) {
        // Preserve the UX32 cover lookup, including locally renamed ROM aliases.
        return covers.create(g.uri, g.originalName, large, matchingBackdrop);
    }

    private ImageView addCardWash(FrameLayout card, boolean featured) {
        // Web: blurred/grayscale artwork is decorative, clipped inside rounded card.
        ImageView wash = new ImageView(this);
        wash.setScaleType(ImageView.ScaleType.CENTER_CROP);
        wash.setAlpha(featured ? .34f : .28f);
        ColorMatrix desaturate = new ColorMatrix();
        desaturate.setSaturation(0);
        wash.setColorFilter(new ColorMatrixColorFilter(desaturate));
        card.addView(wash, new FrameLayout.LayoutParams(-1, -1));
        View veil = new View(this);
        if (featured) {
            veil.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                    new int[]{WEB_BG, 0xF5230020, 0xBB230020, 0x4D230020}));
        } else {
            veil.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{0x66230020, 0xBF230020, 0xDD7E2A63}));
        }
        card.addView(veil, new FrameLayout.LayoutParams(-1, -1));
        return wash;
    }

    private View featuredFace(Game game) {
        FrameLayout feature = new FrameLayout(this);
        feature.setBackground(GaemboyUi.outline(this, WEB_BG, 18, WEB_BORDER));
        feature.setClipToOutline(true);
        feature.setClipChildren(true);
        feature.setElevation(d(2));
        ImageView wash = addCardWash(feature, true);

        LinearLayout foreground = GaemboyUi.col(this);
        LinearLayout row = GaemboyUi.row(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        pad(row, 12, 12, 12, 12);
        int width = screenWidthDp();
        // Web v5.5: 132 CSS px on phones, 115 px on compact phones, 164 on tablets.
        int coverDp = width <= 360 ? 110 : (width <= 720 ? 126 : 164);
        View art = cover(game, true, wash);
        art.setElevation(d(8));
        row.addView(art, lp(coverDp, coverDp));

        LinearLayout info = GaemboyUi.col(this);
        LinearLayout.LayoutParams infoP = new LinearLayout.LayoutParams(0, -2, 1);
        infoP.leftMargin = d(12);
        TextView platform = GaemboyUi.label(this, "3DS", 10, WEB_TEXT, true);
        platform.setGravity(Gravity.CENTER);
        platform.setBackground(GaemboyUi.outline(this, 0xFF51152F, 14, WEB_PINK));
        info.addView(platform, lp(48, 23));
        GaemboyUi.gap(info, this, 7);
        TextView name = GaemboyUi.label(this, title(game.name), width <= 360 ? 16 : 18, WEB_TEXT, true);
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(name, lp(-1, -2));
        GaemboyUi.gap(info, this, 7);
        List<GaemboyStatePreview.Preview> states = GaemboyStatePreview.listForGame(this, game.uri);
        if (states.isEmpty()) {
            info.addView(GaemboyUi.label(this, "Nessun salvataggio registrato", 11, 0xFFCAB6C5, false));
        } else {
            info.addView(GaemboyUi.label(this, "Ultimo salvataggio locale:", 10, 0xFFBDA9B8, false));
            GaemboyUi.gap(info, this, 3);
            info.addView(GaemboyUi.label(this, formatDate(states.get(0).modified), 12, WEB_TEXT, true));
        }
        if (game.played > 0) {
            GaemboyUi.gap(info, this, 4);
            info.addView(GaemboyUi.label(this,
                    "Ultima partita: " + formatDate(game.played), 10, 0xFFBFAEBC, false));
        }
        GaemboyUi.gap(info, this, 9);
        TextView more = webButton("Maggiori dettagli  ⌄", false);
        more.setTextSize(width <= 360 ? 10 : 11);
        more.setMinHeight(d(33));
        more.setSingleLine(true);
        more.setOnClickListener(v -> showDetails(game));
        info.addView(more, lp(-1, 33));
        row.addView(info, infoP);
        // Clicking artwork/summary plays; the "details" button opens ROM management.
        art.setOnClickListener(v -> play(game));
        row.setOnClickListener(v -> play(game));
        row.setOnLongClickListener(v -> { showDetails(game); return true; });
        foreground.addView(row, lp(-1, -2));

        // Web's expanded hero has an integrated Save state rail, not an external card.
        LinearLayout savePanel = GaemboyUi.col(this);
        pad(savePanel, 14, 7, 14, 16);
        savePanel.setBackgroundColor(0x66230020);
        addSaveGallery(savePanel, game, false, true);
        foreground.addView(savePanel, lp(-1, -2));
        feature.addView(foreground, new FrameLayout.LayoutParams(-1, -2));
        feature.setContentDescription("Gioco " + title(game.name) + ". " + played(game));
        return feature;
    }

    private void addFeatured(Game game) {
        GaemboySwipeReveal swipe = new GaemboySwipeReveal(this,
                featuredFace(game), () -> rename(game), () -> shareGame(game),
                () -> removeDialog(game));
        // No artificial second card: this IS the one game's featured card.
        content.addView(swipe, lp(-1, -2));
    }

    private void addLibrary(Game highlighted) {
        int width = Math.min(screenWidthDp(), 1120);
        final int columns = width >= 980 ? 4 : (width >= 600 ? 3 : 2);
        final int cellDp = Math.max(100, (width - 32 - columns * 10) / columns);
        // Web v5.5 mini artwork: 72-78 CSS pixels, never a full-height poster.
        final int artSize = width <= 720 ? 72 : 78;
        List<Game> others = new ArrayList<>(games);
        others.remove(highlighted);
        for (int i = 0; i < others.size(); i += columns) {
            LinearLayout row = GaemboyUi.row(this);
            row.setGravity(Gravity.TOP);
            for (int j = 0; j < columns; j++) {
                int index = i + j;
                if (index >= others.size()) {
                    LinearLayout.LayoutParams empty = new LinearLayout.LayoutParams(0, d(1), 1);
                    empty.setMargins(d(5), 0, d(5), 0);
                    row.addView(new View(this), empty);
                    continue;
                }
                Game g = others.get(index);
                FrameLayout face = new FrameLayout(this);
                face.setBackground(GaemboyUi.outline(this, 0xFF30072B, 16, WEB_BORDER));
                face.setClipToOutline(true);
                face.setClipChildren(true);
                face.setElevation(d(2));
                ImageView wash = addCardWash(face, false);
                LinearLayout cardBody = GaemboyUi.col(this);
                cardBody.setGravity(Gravity.TOP | Gravity.CENTER_HORIZONTAL);
                pad(cardBody, 8, 11, 8, 12);
                TextView name = GaemboyUi.label(this, title(g.name), 12, WEB_TEXT, true);
                name.setGravity(Gravity.CENTER);
                name.setMaxLines(2);
                name.setEllipsize(TextUtils.TruncateAt.END);
                name.setMinHeight(d(29));
                cardBody.addView(name, lp(-1, -2));
                TextView date = GaemboyUi.label(this, shortSaveDate(g), 10, 0xFFC8AFC0, false);
                date.setGravity(Gravity.CENTER);
                date.setMaxLines(1);
                date.setEllipsize(TextUtils.TruncateAt.END);
                cardBody.addView(date, lp(-1, 19));
                GaemboyUi.gap(cardBody, this, 8);
                View art = cover(g, false, wash);
                art.setElevation(d(7));
                cardBody.addView(art, lp(Math.min(artSize, cellDp - 20), artSize));
                GaemboyUi.gap(cardBody, this, 5);
                face.addView(cardBody, new FrameLayout.LayoutParams(-1, -2));
                face.setMinimumHeight(d(168));
                face.setContentDescription("Avvia " + title(g.name) + ". " + shortSaveDate(g));
                face.setOnClickListener(v -> play(g));
                face.setOnLongClickListener(v -> { showDetails(g); return true; });
                GaemboySwipeReveal swipe = new GaemboySwipeReveal(this, face,
                        () -> rename(g), () -> shareGame(g), () -> removeDialog(g));
                LinearLayout.LayoutParams cell = new LinearLayout.LayoutParams(0, -2, 1);
                cell.setMargins(d(5), 0, d(5), 0);
                row.addView(swipe, cell);
            }
            content.addView(row, lp(-1, -2));
            GaemboyUi.gap(content, this, 11);
        }
    }

    private String shortSaveDate(Game g) {
        List<GaemboyStatePreview.Preview> states = GaemboyStatePreview.listForGame(this, g.uri);
        if (states.isEmpty()) return "Nessun salvataggio";
        return "Ultimo salvataggio: " + DateFormat.getDateInstance(DateFormat.SHORT)
                .format(new Date(states.get(0).modified));
    }

    private String savedSummary(Game game) {
        List<GaemboyStatePreview.Preview> states = GaemboyStatePreview.listForGame(this, game.uri);
        return states.isEmpty() ? "Nessun salvataggio registrato" :
                "Ultimo salvataggio · " + formatDate(states.get(0).modified);
    }
    private String formatDate(long millis) {
        return DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                .format(new Date(millis));
    }
    private void addSaveGallery(LinearLayout target, Game game, boolean compact) {
        addSaveGallery(target, game, compact, false);
    }
    private void addSaveGallery(LinearLayout target, Game game, boolean compact, boolean inHero) {
        if (inHero) {
            TextView label = GaemboyUi.label(this, "Save state", 14, WEB_TEXT, true);
            target.addView(label, lp(-1, -2));
        } else {
            addSectionTo(target, "SALVATAGGI", "Gestiti da Azahar");
        }
        GaemboyUi.gap(target, this, 10);
        List<GaemboyStatePreview.Preview> previews = GaemboyStatePreview.listForGame(this, game.uri);
        if (previews.isEmpty()) {
            TextView empty = GaemboyUi.label(this, inHero
                            ? "Non ci sono ancora screenshot di save state registrati."
                            : "Gli screenshot dei save state creati dal menu Gaemboy compariranno qui. " +
                              "I salvataggi nativi restano disponibili durante il gioco.",
                    12, 0xFFC9B5C4, false);
            if (!inHero) {
                empty.setBackground(GaemboyUi.outline(this, 0xFF35122F, 12, WEB_BORDER));
                pad(empty, 13, 13, 13, 13);
            }
            target.addView(empty, lp(-1, -2));
            return;
        }
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setTag("gaemboy_scrollable_gallery");
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setFillViewport(false);
        LinearLayout rail = GaemboyUi.row(this);
        rail.setGravity(Gravity.TOP);
        for (int idx = 0; idx < previews.size() && idx < 8; idx++) {
            GaemboyStatePreview.Preview state = previews.get(idx);
            LinearLayout tile = GaemboyUi.col(this);
            ImageView image = new ImageView(this);
            Bitmap thumb = GaemboyStatePreview.previewBitmap(state);
            if (thumb != null) image.setImageBitmap(thumb);
            image.setBackground(GaemboyUi.outline(this, 0xFF28142A, 12, 0xFF5F4256));
            image.setClipToOutline(true);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            tile.addView(image, lp(compact ? 100 : 144, compact ? 75 : 108));
            GaemboyUi.gap(tile, this, 5);
            String line = (state.slot == 0 ? "Rapido" : "Slot " + state.slot) + " · " + formatDate(state.modified);
            TextView date = GaemboyUi.label(this, line, 10, 0xFFBFAEBB, false);
            date.setMaxLines(1);
            date.setEllipsize(TextUtils.TruncateAt.END);
            tile.addView(date, lp(compact ? 100 : 144, -2));
            tile.setOnClickListener(v -> new AlertDialog.Builder(this)
                    .setTitle("Salvataggio " + state.slot)
                    .setMessage("Per caricare questo save state, apri il gioco e seleziona " +
                            "Menu → Carica stato. I file nativi non sono stati modificati.")
                    .setNegativeButton("Chiudi", null)
                    .setPositiveButton("Apri gioco", (dialog, which) -> play(game)).show());
            LinearLayout.LayoutParams tp = lp(-2, -2);
            tp.rightMargin = d(12);
            rail.addView(tile, tp);
        }
        scroll.addView(rail);
        target.addView(scroll, lp(-1, -2));
    }
    private void addSectionTo(LinearLayout target, String name, String trailing) {
        LinearLayout row = GaemboyUi.row(this);
        TextView heading = GaemboyUi.label(this, name, 12, 0xFFED91B6, true);
        heading.setLetterSpacing(.12f);
        row.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        if (trailing != null) row.addView(GaemboyUi.label(this, trailing, 10, WEB_DIM, false));
        target.addView(row);
    }

    private void showDetails(Game game) {
        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(false);
        LinearLayout panel = GaemboyUi.col(this);
        pad(panel, 18, 19, 18, 24);
        panel.setBackground(GaemboyUi.gradient(this, 0xFF351B36, GaemboyUi.BG, 23));
        TextView headline = GaemboyUi.label(this, "Più dettagli", 21, GaemboyUi.WHITE, true);
        panel.addView(headline);
        GaemboyUi.gap(panel, this, 13);
        LinearLayout summary = GaemboyUi.row(this);
        View art = cover(game, true, null);
        summary.addView(art, lp(74, 94));
        LinearLayout description = GaemboyUi.col(this);
        LinearLayout.LayoutParams descP = new LinearLayout.LayoutParams(0, -2, 1);
        descP.leftMargin = d(12);
        TextView name = GaemboyUi.label(this, title(game.name), 15, GaemboyUi.WHITE, true);
        name.setMaxLines(2);
        description.addView(name);
        GaemboyUi.gap(description, this, 7);
        description.addView(GaemboyUi.label(this, played(game), 11, GaemboyUi.MUTED, false));
        GaemboyUi.gap(description, this, 4);
        description.addView(GaemboyUi.label(this, added(game), 11, GaemboyUi.MUTED, false));
        summary.addView(description, descP);
        panel.addView(summary);
        GaemboyUi.gap(panel, this, 17);
        TextView play = GaemboyUi.button(this, "Gioca", true);
        play.setOnClickListener(v -> { dialog.dismiss(); play(game); });
        panel.addView(play, lp(-1, 44));
        GaemboyUi.gap(panel, this, 18);
        addSaveGallery(panel, game, true);
        GaemboyUi.gap(panel, this, 18);
        addSectionTo(panel, "GESTISCI GIOCO", null);
        GaemboyUi.gap(panel, this, 9);
        addSetting(panel, "Rinomina", "Cambia solo il nome nella libreria", () -> {
            dialog.dismiss(); rename(game);
        });
        addSetting(panel, "Importa ROM", "Aggiungi altri giochi", () -> {
            dialog.dismiss(); showImportChoice();
        });
        addSetting(panel, "Esporta ROM", "Salva una copia nel percorso scelto", () -> {
            dialog.dismiss(); exportGame(game);
        });
        addSetting(panel, "Condividi ROM", "Condividi il tuo backup tramite Android", () -> {
            dialog.dismiss(); shareGame(game);
        });
        addSetting(panel, "Elimina dalla libreria", "Non cancella ROM né salvataggi", () -> {
            dialog.dismiss(); removeDialog(game);
        });
        GaemboyUi.gap(panel, this, 6);
        TextView close = GaemboyUi.button(this, "Chiudi", false);
        close.setOnClickListener(v -> dialog.dismiss());
        panel.addView(close, lp(-1, 42));
        scroll.addView(panel);
        dialog.setContentView(scroll);
        dialog.show();
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setDimAmount(.65f);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.setGravity(Gravity.BOTTOM);
            w.setLayout(-1, Math.min(getResources().getDisplayMetrics().heightPixels * 9 / 10,
                    getResources().getDisplayMetrics().heightPixels - d(28)));
        }
    }

    private void rename(Game game) {
        EditText edit = new EditText(this);
        edit.setSingleLine(true);
        edit.setFilters(new InputFilter[]{new InputFilter.LengthFilter(80)});
        edit.setText(title(game.name));
        edit.setSelectAllOnFocus(true);
        LinearLayout wrapper = GaemboyUi.col(this);
        pad(wrapper, 18, 6, 18, 0);
        wrapper.addView(edit);
        new AlertDialog.Builder(this)
                .setTitle("Rinomina nella libreria")
                .setMessage("Il nome del file originale non cambierà.")
                .setView(wrapper)
                .setNegativeButton("Annulla", null)
                .setPositiveButton("Salva", (dialog, which) -> {
                    String changed = edit.getText().toString().trim();
                    if (changed.isEmpty()) { message("Inserisci un nome valido."); return; }
                    game.name = changed;
                    persist(); drawHome();
                }).show();
    }

    private void exportGame(Game game) {
        pendingExport = game.uri;
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/octet-stream");
        i.putExtra(Intent.EXTRA_TITLE, game.originalName);
        try { startActivityForResult(i, EXPORT_ROM); }
        catch (Exception e) { pendingExport = null; message("Esportazione non disponibile: " + e.getMessage()); }
    }
    private void shareGame(Game game) {
        // SAF grants the receiving app temporary read access; no public URL is created.
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("application/octet-stream");
        send.putExtra(Intent.EXTRA_STREAM, game.uri);
        send.setClipData(ClipData.newUri(getContentResolver(), "3DS", game.uri));
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { startActivity(Intent.createChooser(send, "Condividi backup ROM")); }
        catch (Exception e) { message("Condivisione non disponibile: " + e.getMessage()); }
    }
    private void copyExport(Uri source, Uri target) {
        if (source.equals(target)) { message("Origine e destinazione coincidono."); return; }
        final AlertDialog progress = new AlertDialog.Builder(this)
                .setTitle("Esportazione ROM")
                .setMessage("Copia in corso. Mantieni aperta l'app fino alla conferma.")
                .setCancelable(false).create();
        progress.show();
        scanner.execute(() -> {
            String failure = null;
            try (InputStream input = getContentResolver().openInputStream(source);
                 OutputStream output = getContentResolver().openOutputStream(target, "w")) {
                if (input == null || output == null) throw new java.io.IOException("Accesso al file negato");
                byte[] buffer = new byte[256 * 1024];
                int n;
                while ((n = input.read(buffer)) != -1) output.write(buffer, 0, n);
                output.flush();
            } catch (Exception e) { failure = e.getMessage(); }
            final String result = failure;
            main.post(() -> {
                progress.dismiss();
                if (!isFinishing() && !isDestroyed())
                    message(result == null ? "ROM esportata. Il file originale non è stato modificato." :
                            "Esportazione incompleta: " + result +
                            ". Verifica il file di destinazione prima di usarlo.");
            });
        });
    }

    /** The system picker grants read access only to selected files/folder. */
    private void showImportChoice() {
        new AlertDialog.Builder(this)
            .setTitle("Accesso ai giochi")
            .setMessage("Gaemboy 3DS ha bisogno del tuo consenso per leggere i giochi scelti. " +
                    "Non è richiesto accesso generale alla memoria.\n\n" +
                    "Puoi selezionare singoli file oppure una cartella. I file non vengono copiati né caricati online.")
            .setNegativeButton("Annulla", null)
            .setNeutralButton("Scegli cartella", (dialog, button) -> chooseFolder())
            .setPositiveButton("Scegli giochi", (dialog, button) -> chooseFiles())
            .show();
    }
    private void chooseFiles() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try { startActivityForResult(i, PICK_FILES); }
        catch (Exception e) { message("Impossibile aprire il selettore: " + e.getMessage()); }
    }
    private void chooseFolder() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION |
                Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        try { startActivityForResult(i, PICK_FOLDER); }
        catch (Exception e) { message("Impossibile aprire il selettore cartella: " + e.getMessage()); }
    }
    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == PICK_COVER) {
            Uri associated=pendingCoverGame;
            pendingCoverGame=null;
            if(resultCode==RESULT_OK && data!=null && data.getData()!=null && associated!=null)
                saveCustomCover(data.getData(),associated);
            return;
        }
        if (requestCode == EXPORT_ROM) {
            Uri source = pendingExport;
            pendingExport = null;
            if (resultCode == RESULT_OK && data != null && data.getData() != null && source != null)
                copyExport(source, data.getData());
            return;
        }
        if (resultCode != RESULT_OK || data == null) return;
        if (requestCode == PICK_FOLDER && data.getData() != null) {
            Uri tree = data.getData();
            if (!grant(tree, data)) { message("Accesso alla cartella non concesso dal sistema."); return; }
            prefs.edit().putString(KEY_FOLDER, tree.toString()).apply();
            scanFolder(tree);
        } else if (requestCode == PICK_FILES) {
            List<Uri> uris = new ArrayList<>();
            if (data.getData() != null) uris.add(data.getData());
            ClipData clip = data.getClipData();
            if (clip != null) for (int i = 0; i < clip.getItemCount(); i++)
                uris.add(clip.getItemAt(i).getUri());
            int accepted = 0;
            for (Uri uri : uris) {
                if (!"content".equals(uri.getScheme())) continue;
                String filename = docName(uri);
                if (!accepted(filename) || !grant(uri, data)) continue;
                hiddenUris.remove(uri.toString()); // Explicit re-import restores a hidden game.
                if (insert(uri, filename)) accepted++;
            }
            sort(); persist(); drawHome();
            if (accepted == 0) message("Nessun nuovo gioco supportato. Usa .3ds, .cci, .cxi, .3dsx o .elf.");
        }
    }
    private boolean grant(Uri uri, Intent response) {
        int flags = response.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION;
        if (flags == 0) return false;
        try {
            getContentResolver().takePersistableUriPermission(uri, flags);
            return true;
        } catch (SecurityException denied) { return false; }
    }
    private boolean insert(Uri uri, String filename) {
        if (hiddenUris.contains(uri.toString())) return false;
        for (Game g : games) if (g.uri.equals(uri)) return false;
        games.add(new Game(uri, filename, System.currentTimeMillis(), 0));
        return true;
    }
    /** Folder scan uses bounded SAF metadata queries, not whole-ROM reads. */
    private void scanFolder(Uri tree) {
        if (scanning) return;
        scanning = true;
        scanner.execute(() -> {
            List<Game> collected = new ArrayList<>();
            try {
                String id = DocumentsContract.getTreeDocumentId(tree);
                Set<String> visited = new HashSet<>();
                crawl(tree, id, 0, collected, visited);
            } catch (Exception ignored) { }
            main.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                int added = 0;
                for (Game g : collected) if (insert(g.uri, g.name)) added++;
                scanning = false;
                sort(); persist(); drawHome();
                message("Libreria aggiornata: " + added + " nuovi giochi. " +
                        "La cartella autorizzata resterà accessibile finché non revochi il permesso.");
            });
        });
    }
    private void crawl(Uri tree, String parent, int depth, List<Game> found, Set<String> visited) {
        if (depth > 4 || visited.size() > 350 || found.size() >= 250 || !visited.add(parent)) return;
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent);
        String[] columns = {
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        };
        try (Cursor c = getContentResolver().query(children, columns, null, null, null)) {
            if (c == null) return;
            while (c.moveToNext() && found.size() < 250 && visited.size() <= 350) {
                String id = c.getString(0);
                String name = c.getString(1);
                String mime = c.getString(2);
                if (id == null) continue;
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                    crawl(tree, id, depth + 1, found, visited);
                } else if (accepted(name)) {
                    Uri file = DocumentsContract.buildDocumentUriUsingTree(tree, id);
                    found.add(new Game(file, name, System.currentTimeMillis(), 0));
                }
            }
        } catch (Exception ignored) { }
    }
    private void refreshFolder() {
        String saved = prefs.getString(KEY_FOLDER, "");
        if (saved.isEmpty()) { showImportChoice(); return; }
        scanFolder(Uri.parse(saved));
    }

    private void play(Game game) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setClassName(getPackageName(), "org.citra.citra_emu.activities.EmulationActivity");
            i.setDataAndType(game.uri, "application/octet-stream");
            i.setClipData(ClipData.newUri(getContentResolver(), "3DS game", game.uri));
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            GaemboyBackdrop.remember(this, game.uri, game.originalName);
            startActivity(i);
            game.played = System.currentTimeMillis();
            sort(); persist();
            refreshOnReturn = true;
        } catch (Exception e) {
            message("Non riesco ad aprire il gioco. Verifica che il file sia ancora disponibile: " + e.getMessage());
        }
    }
    private void removeDialog(Game game) {
        new AlertDialog.Builder(this)
            .setTitle("Rimuovi dalla libreria?")
            .setMessage(title(game.name) + "\n\nNon verranno eliminati né il file né i salvataggi del gioco.")
            .setNegativeButton("Annulla", null)
            .setPositiveButton("Rimuovi", (dialog, which) -> {
                hiddenUris.add(game.uri.toString());
                games.remove(game); persist(); drawHome();
            }).show();
    }

    /** GAEMBOY-owned bottom sheet; deliberately never opens Azahar MainActivity. */
    private void showSettings() {
        final Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        ScrollView scroll = new ScrollView(this);
        LinearLayout panel = GaemboyUi.col(this);
        pad(panel, 19, 20, 19, 24);
        panel.setBackground(GaemboyUi.gradient(this, 0xFF381735, GaemboyUi.BG, 23));
        TextView heading = GaemboyUi.label(this, "Impostazioni", 22, GaemboyUi.WHITE, true);
        panel.addView(heading);
        GaemboyUi.gap(panel, this, 6);
        panel.addView(GaemboyUi.label(this, "Solo ciò che serve davvero", 12, GaemboyUi.MUTED, false));
        GaemboyUi.gap(panel, this, 18);
        addSetting(panel, "＋  Aggiungi giochi", "Scegli file o cartella", () -> {
            dialog.dismiss(); showImportChoice();
        });
        addSetting(panel, "⟳  Aggiorna libreria", "Cerca giochi nella cartella autorizzata", () -> {
            dialog.dismiss(); refreshFolder();
        });
        addSetting(panel, "▣  Controlli", "Riposiziona i comandi dal menu durante il gioco", () -> {
            new AlertDialog.Builder(this).setTitle("Riposiziona")
                .setMessage("Apri un gioco e tocca MENU → Riposiziona. " +
                    "Azahar mantiene i propri controlli e layout nativi.")
                .setPositiveButton("OK", null).show();
        });
        addSetting(panel, "⚡  Prestazioni", "Usa una build Release per ottenere FPS migliori", () -> {
            new AlertDialog.Builder(this).setTitle("Prestazioni")
                .setMessage("La build Debug dell'emulatore può risultare molto più lenta. " +
                    "Il motore non viene modificato da questa interfaccia. " +
                    "Ulteriori opzioni tecniche sono accessibili solo dalle impostazioni avanzate.")
                .setPositiveButton("OK", null).show();
        });
        addSetting(panel, "ⓘ  Informazioni", "Gaemboy 3DS · Azahar · GPLv3", () -> {
            new AlertDialog.Builder(this).setMessage(
                "GAEMBOY 3DS\nInterfaccia nativa basata su Azahar.\n" +
                "I giochi rimangono nella posizione scelta e non vengono caricati online.\n\n" +
                "Il codice del fork 3DS è distribuito con licenza GPLv3.")
                .setPositiveButton("OK", null).show();
        });
        GaemboyUi.gap(panel, this, 9);
        TextView advanced = GaemboyUi.label(this, "Impostazioni avanzate di Azahar", 12, 0xFFBFA6B4, false);
        advanced.setGravity(Gravity.CENTER);
        pad(advanced, 12, 14, 12, 12);
        advanced.setOnClickListener(v -> new AlertDialog.Builder(this)
            .setTitle("Impostazioni avanzate")
            .setMessage("Stai per aprire i pannelli tecnici originali di Azahar, " +
                        "non necessari per giocare normalmente.")
            .setNegativeButton("Annulla", null)
            .setPositiveButton("Apri", (confirm, which) -> {
                dialog.dismiss(); openAdvancedAzahar();
            }).show());
        panel.addView(advanced);
        scroll.addView(panel);
        dialog.setContentView(scroll);
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setDimAmount(.65f);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.setGravity(Gravity.BOTTOM);
            w.setLayout(-1, -2);
        }
        dialog.show();
        if (w != null) w.setLayout(-1, -2);
    }
    private void addSetting(LinearLayout panel, String label, String subtitle, Runnable action) {
        LinearLayout item = GaemboyUi.col(this);
        item.setBackground(GaemboyUi.outline(this, GaemboyUi.SURFACE, 14, GaemboyUi.BORDER));
        pad(item, 14, 13, 14, 13);
        item.addView(GaemboyUi.label(this, label, 15, GaemboyUi.WHITE, true));
        GaemboyUi.gap(item, this, 4);
        item.addView(GaemboyUi.label(this, subtitle, 11, GaemboyUi.MUTED, false));
        item.setOnClickListener(v -> action.run());
        panel.addView(item, lp(-1, -2));
        GaemboyUi.gap(panel, this, 8);
    }
    private void openAdvancedAzahar() {
        for (String name : new String[]{
                "org.citra.citra_emu.activities.MainActivity",
                "org.citra.citra_emu.ui.main.MainActivity",
                "org.citra.citra_emu.ui.settings.SettingsActivity"}) {
            try {
                Class<?> klass = Class.forName(name);
                startActivity(new Intent(this, klass));
                return;
            } catch (Exception ignored) { }
        }
        message("Impostazioni tecniche non disponibili in questa build.");
    }
    private void message(String text) {
        if (isFinishing() || isDestroyed()) return;
        new AlertDialog.Builder(this).setMessage(text).setPositiveButton("OK", null).show();
    }

    /**
     * Games handed over by the GAEMBOY app open EmulationActivity directly: add them to
     * this library too (when the ROM grant is persistable) or bump their last-played time.
     */
    static void registerLaunch(Activity activity) {
        Intent intent = activity.getIntent();
        Uri uri = intent == null ? null : intent.getData();
        if (uri == null || !"content".equals(uri.getScheme())) return;
        SharedPreferences prefs = activity.getSharedPreferences(STORAGE, MODE_PRIVATE);
        long now = System.currentTimeMillis();
        try {
            JSONArray entries = new JSONArray(prefs.getString(KEY_GAMES, "[]"));
            for (int i = 0; i < entries.length(); i++) {
                JSONObject row = entries.getJSONObject(i);
                if (uri.toString().equals(row.optString("uri"))) {
                    row.put("played", now);
                    prefs.edit().putString(KEY_GAMES, entries.toString()).apply();
                    return;
                }
            }
            if ((intent.getFlags() & Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION) == 0) return;
            try {
                activity.getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (SecurityException notPersistable) { return; }
            String name = docName(activity, uri);
            if (!accepted(name)) return;
            entries.put(new JSONObject().put("uri", uri.toString()).put("name", name)
                    .put("fileName", name).put("added", now).put("played", now));
            JSONArray hidden = new JSONArray(prefs.getString(KEY_HIDDEN, "[]"));
            JSONArray keep = new JSONArray();
            for (int h = 0; h < hidden.length(); h++)
                if (!uri.toString().equals(hidden.optString(h))) keep.put(hidden.optString(h));
            prefs.edit().putString(KEY_GAMES, entries.toString()).putString(KEY_HIDDEN, keep.toString()).apply();
        } catch (Exception ignored) { }
    }
}
