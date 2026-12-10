/* Native GAEMBOY 3DS pause UI. Uses original GAEMBOY menu icons. GPL-3.0-or-later */
package org.citra.citra_emu.gaemboy;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.ColorDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** A genuine pause: the emulator is stopped until this dialog is dismissed. */
final class GaemboyPauseDialog {
    private final Activity activity;
    private final Dialog dialog;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private boolean paused;
    private boolean open;
    private static final String PREFERENCES = "gaemboy3ds_game_menu_v1";
    private GaemboyPauseDialog(Activity activity) {
        this.activity = activity;
        this.dialog = new Dialog(activity, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen);
    }
    static void open(Activity activity) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        if (!GaemboyAzaharBridge.running()) {
            Toast.makeText(activity, "Il gioco è ancora in avvio", Toast.LENGTH_SHORT).show();
            return;
        }
        GaemboyPauseDialog menu = new GaemboyPauseDialog(activity);
        menu.show();
    }
    private int d(int n) { return GaemboyUi.dp(activity, n); }
    private int screenWidthDp() {
        int width = activity.getResources().getConfiguration().screenWidthDp;
        if (width > 0) return width;
        return Math.round(activity.getResources().getDisplayMetrics().widthPixels /
                activity.getResources().getDisplayMetrics().density);
    }
    private LinearLayout.LayoutParams lp(int w, int h) {
        return new LinearLayout.LayoutParams(w < 0 ? w : d(w), h < 0 ? h : d(h));
    }
    private void show() {
        paused = GaemboyAzaharBridge.pause();
        if (!paused) {
            Toast.makeText(activity, "Pausa nativa non disponibile: apro il menu Azahar", Toast.LENGTH_SHORT).show();
            GaemboyAzaharBridge.nativeDrawer(activity);
            return;
        }
        open = true;
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        FrameLayout root = new FrameLayout(activity);
        root.setBackgroundColor(0xFF110A16);
        // UX29: no oversized fullscreen cover. Use a dark background and a
        // small, uncropped, original game cover only in the pause header.
        final boolean landscape = activity.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        final int panelDp = Math.min(Math.max(220, screenWidthDp() - 24), landscape ? 720 : 440);

        ScrollView scroll = new ScrollView(activity);
        scroll.setFillViewport(true);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout body = GaemboyUi.col(activity);
        // Center the compact pause content vertically on tall phones and tablets.
        body.setGravity(Gravity.CENTER);
        body.setPadding(d(12), d(13), d(12), d(13));
        scroll.addView(body, new ScrollView.LayoutParams(-1, -2));
        root.addView(scroll, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout titlePanel = GaemboyUi.row(activity);
        titlePanel.setGravity(Gravity.CENTER_VERTICAL);
        titlePanel.setBackground(GaemboyUi.outline(activity, 0xF41E101F, 16, 0x985A3353));
        titlePanel.setPadding(d(12), d(9), d(11), d(9));
        LinearLayout textPanel = GaemboyUi.col(activity);
        textPanel.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView pauseIcon = GaemboyUi.label(activity, "\u2161", 27, GaemboyUi.WHITE, true);
        pauseIcon.setGravity(Gravity.CENTER);
        textPanel.addView(pauseIcon);
        GaemboyUi.gap(textPanel, activity, 3);
        TextView heading = GaemboyUi.label(activity, "IN PAUSA", 16, GaemboyUi.WHITE, true);
        heading.setGravity(Gravity.CENTER);
        textPanel.addView(heading);
        GaemboyUi.gap(textPanel, activity, 5);
        TextView sub = GaemboyUi.label(activity, GaemboyBackdrop.currentName(activity),
                11, 0xFFEAB2D0, true);
        sub.setGravity(Gravity.CENTER);
        sub.setMaxLines(2);
        textPanel.addView(sub);
        titlePanel.addView(textPanel, new LinearLayout.LayoutParams(0, -2, 1f));

        ImageView coverThumb = new ImageView(activity);
        coverThumb.setScaleType(ImageView.ScaleType.FIT_CENTER);
        coverThumb.setVisibility(View.GONE);
        coverThumb.setBackground(GaemboyUi.bg(activity, 0xFF261329, 10));
        coverThumb.setClipToOutline(true);
        LinearLayout.LayoutParams coverP = lp(62, 82);
        coverP.leftMargin = d(10);
        titlePanel.addView(coverThumb, coverP);
        GaemboyBackdrop.showCached(activity, GaemboyBackdrop.currentUri(activity), coverThumb);

        body.addView(titlePanel, lp(panelDp, -2));
        GaemboyUi.gap(body, activity, 11);
        GridLayout grid = new GridLayout(activity);
        final int columns = landscape && panelDp >= 580 ? 8 : 4;
        grid.setColumnCount(columns);
        grid.setAlignmentMode(GridLayout.ALIGN_BOUNDS);
        grid.setUseDefaultMargins(false);
        grid.setBackground(GaemboyUi.outline(activity, 0xF02A162B, 16, 0x985D3857));
        grid.setPadding(d(6), d(7), d(6), d(7));
        String[] titles = {"Riprendi", "Salva", "Carica", "Cheat", "Velocità", "Riposiziona", "Screenshot", "Cambia gioco"};
        String[] files = {"resume", "save", "load", "cheatcodes", "setspeed", "resize", "screenshot", "close"};
        Runnable[] actions = {
            () -> dialog.dismiss(),
            () -> states(true),
            () -> states(false),
            () -> cheats(),
            () -> speeds(),
            () -> reposition(),
            () -> GaemboyStatePreview.screenshot(activity),
            () -> exitGame()
        };
        // The grid is capped in dp, not based on display pixels: no huge tiles on tablets.
        int tileWidth = (d(panelDp) - d(12) - columns * d(6)) / columns;
        for (int i = 0; i < titles.length; i++) {
            LinearLayout tile = GaemboyUi.col(activity);
            tile.setGravity(Gravity.CENTER);
            tile.setBackground(i == 0 ? GaemboyUi.gradient(activity, GaemboyUi.PINK, 0xFFBD276A, 11) :
                    GaemboyUi.outline(activity, 0xED452440, 11, 0xAA835A77));
            tile.setPadding(d(2), d(5), d(2), d(4));
            ImageView image = new ImageView(activity);
            int resource = activity.getResources().getIdentifier("gb26_" + files[i], "drawable", activity.getPackageName());
            if (resource != 0) image.setImageResource(resource);
            // Source SVG-derived GAEMBOY icons are BLACK; the Web menu uses white.
            // Tint at view level even if a cached older drawable is packaged.
            image.setColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN);
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            tile.addView(image, lp(columns == 8 ? 22 : 25, columns == 8 ? 22 : 25));
            GaemboyUi.gap(tile, activity, 4);
            TextView label = GaemboyUi.label(activity, titles[i], columns == 8 ? 9 : 10, GaemboyUi.WHITE, true);
            label.setGravity(Gravity.CENTER);
            label.setMaxLines(1);
            label.setSingleLine(true);
            tile.addView(label);
            tile.setContentDescription(titles[i]);
            final int actionIndex = i;
            tile.setOnClickListener(v -> actions[actionIndex].run());
            GridLayout.LayoutParams gp = new GridLayout.LayoutParams(GridLayout.spec(i / columns), GridLayout.spec(i % columns));
            gp.width = tileWidth;
            gp.height = d(columns == 8 ? 59 : 67);
            gp.setMargins(d(3), d(3), d(3), d(3));
            grid.addView(tile, gp);
        }
        body.addView(grid, lp(panelDp, -2));
        GaemboyUi.gap(body, activity, 8);
        TextView hint = GaemboyUi.label(activity,
                "Gioco in pausa. Seleziona un'azione oppure premi Riprendi.", 11, GaemboyUi.MUTED, false);
        hint.setGravity(Gravity.CENTER);
        body.addView(hint, lp(panelDp, -2));

        dialog.setContentView(root);
        dialog.setOnDismissListener(ignored -> {
            open = false;
            if (paused) GaemboyAzaharBridge.unpause();
            paused = false;
        });
        dialog.show();
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setDimAmount(.85f);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.setLayout(-1, -1);
        }
    }
    private void states(boolean saving) {
        List<GaemboyAzaharBridge.StateInfo> existing = GaemboyAzaharBridge.states();
        AlertDialog.Builder builder = new AlertDialog.Builder(activity)
                .setTitle(saving ? "Salva stato" : "Carica stato")
                .setMessage(saving ? "Seleziona uno slot. I salvataggi sono gestiti da Azahar." :
                        "Scegli un salvataggio disponibile.")
                .setNegativeButton("Chiudi", null);
        ScrollView scroll = new ScrollView(activity);
        GridLayout slots = new GridLayout(activity);
        slots.setColumnCount(2);
        slots.setPadding(d(9), d(8), d(9), d(8));
        scroll.addView(slots);
        final AlertDialog window = builder.setView(scroll).create();
        for (int slot = 0; slot <= 10; slot++) {
            final int item = slot;
            GaemboyAzaharBridge.StateInfo info = null;
            for (GaemboyAzaharBridge.StateInfo entry : existing) if (entry.slot == slot) { info = entry; break; }
            boolean occupied = info != null;
            LinearLayout card = GaemboyUi.col(activity);
            card.setGravity(Gravity.CENTER);
            card.setPadding(d(5), d(8), d(5), d(8));
            card.setBackground(GaemboyUi.outline(activity, GaemboyUi.SURFACE, 15, GaemboyUi.BORDER));
            card.setClipToOutline(true);
            Bitmap thumb = occupied ? GaemboyStatePreview.cached(activity, slot) : null;
            if (thumb != null) {
                ImageView preview = new ImageView(activity);
                preview.setImageBitmap(thumb);
                preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
                card.addView(preview, lp(-1, 88));
            } else {
                TextView placeholder = GaemboyUi.label(activity, "▣", 30, 0xFFA06C96, false);
                placeholder.setGravity(Gravity.CENTER);
                card.addView(placeholder, lp(-1, 88));
            }
            TextView title = GaemboyUi.label(activity, slot == 0 ? "Rapido" : "Slot " + slot,
                    12, GaemboyUi.WHITE, true);
            title.setGravity(Gravity.CENTER);
            card.addView(title);
            GaemboyUi.gap(card, activity, 4);
            String subtitle = occupied ? (info.time == null ? "Salvato" :
                    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(info.time)) : "Vuoto";
            TextView date = GaemboyUi.label(activity, subtitle, 10, GaemboyUi.MUTED, false);
            date.setGravity(Gravity.CENTER);
            date.setMaxLines(1);
            card.addView(date);
            if (saving || occupied) {
                card.setOnClickListener(v -> {
                    if (saving && occupied) {
                        new AlertDialog.Builder(activity)
                            .setTitle("Sovrascrivi " + (item == 0 ? "Rapido" : "Slot " + item) + "?")
                            .setMessage("Il salvataggio precedente verrà sostituito.")
                            .setNegativeButton("Annulla", null)
                            .setPositiveButton("Sovrascrivi", (d, x) -> executeState(true, item, window))
                            .show();
                    } else executeState(saving, item, window);
                });
            } else card.setAlpha(.45f);
            GridLayout.LayoutParams gp = new GridLayout.LayoutParams(
                    GridLayout.spec(slot / 2), GridLayout.spec(slot % 2));
            int display = activity.getResources().getDisplayMetrics().widthPixels;
            gp.width = Math.min(d(146), (display - d(64)) / 2);
            gp.height = d(149);
            gp.setMargins(d(3), d(3), d(3), d(3));
            slots.addView(card, gp);
        }
        window.show();
    }
    private void executeState(boolean saving, int slot, AlertDialog popup) {
        boolean ok = saving ? GaemboyAzaharBridge.save(slot) : GaemboyAzaharBridge.load(slot);
        if (ok) {
            if (saving) GaemboyStatePreview.captureState(activity, slot);
            Toast.makeText(activity, saving ? "Richiesta di salvataggio inviata" :
                    "Caricamento richiesto", Toast.LENGTH_SHORT).show();
            popup.dismiss();
            // Native Azahar services pending save/load requests from its frame loop.
            // Resume it immediately; otherwise a paused core may never service the request.
            dialog.dismiss();
        } else Toast.makeText(activity, "Comando non disponibile in questa build", Toast.LENGTH_LONG).show();
    }
    private void speeds() {
        final SharedPreferences prefs = activity.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE);
        LinearLayout panel = GaemboyUi.col(activity);
        panel.setPadding(d(16), d(12), d(16), d(10));
        double previous = Double.longBitsToDouble(prefs.getLong("speed_bits", Double.doubleToRawLongBits(1d)));
        final int initial = Math.max(0, Math.min(15, (int) Math.round(previous * 2 - 1)));
        TextView value = GaemboyUi.label(activity, String.format(Locale.ITALY, "%.1f×", .5d * (initial + 1)),
                22, GaemboyUi.PINK, true);
        value.setGravity(Gravity.CENTER);
        panel.addView(value);
        SeekBar slider = new SeekBar(activity);
        slider.setMax(15);
        slider.setProgress(initial);
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int progress, boolean fromUser) {
                value.setText(String.format(Locale.ITALY, "%.1f×", .5d * (progress + 1)));
            }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });
        panel.addView(slider);
        TextView note = GaemboyUi.label(activity,
                "1× = velocità normale. Velocità maggiori possono ridurre la fluidità audio.",
                12, GaemboyUi.MUTED, false);
        panel.addView(note);
        new AlertDialog.Builder(activity)
            .setTitle("Velocità")
            .setView(panel)
            .setNeutralButton("1×", (dialog, which) -> applySpeed(1d, prefs))
            .setNegativeButton("Annulla", null)
            .setPositiveButton("Applica", (dialog, which) -> applySpeed(.5d * (slider.getProgress() + 1), prefs))
            .show();
    }
    private void applySpeed(double speed, SharedPreferences prefs) {
        if (GaemboyAzaharBridge.speed(speed)) {
            prefs.edit().putLong("speed_bits", Double.doubleToRawLongBits(speed)).apply();
            Toast.makeText(activity, String.format(Locale.ITALY, "Velocità impostata: %.1f×", speed), Toast.LENGTH_SHORT).show();
        } else Toast.makeText(activity, "Regolazione velocità non disponibile", Toast.LENGTH_LONG).show();
    }
    private void cheats() {
        dialog.dismiss();
        ui.postDelayed(() -> {
            if (!GaemboyAzaharBridge.openCheats(activity)) {
                Toast.makeText(activity, "Cheat: apertura del menu nativo Azahar", Toast.LENGTH_SHORT).show();
                GaemboyAzaharBridge.nativeDrawer(activity);
            }
        }, 100);
    }
    private void reposition() {
        dialog.dismiss();
        ui.postDelayed(() -> {
            if (!GaemboyAzaharBridge.editControls(activity)) {
                Toast.makeText(activity, "Riposiziona: apri Controlli dal menu nativo", Toast.LENGTH_LONG).show();
                GaemboyAzaharBridge.nativeDrawer(activity);
            }
        }, 100);
    }
    private void exitGame() {
        new AlertDialog.Builder(activity)
            .setTitle("Cambia gioco?")
            .setMessage("Prima di uscire, salva la partita dal gioco o in uno slot.")
            .setNegativeButton("Annulla", null)
            .setPositiveButton("Esci", (d, which) -> {
                dialog.dismiss();
                activity.finish();
            }).show();
    }
}
