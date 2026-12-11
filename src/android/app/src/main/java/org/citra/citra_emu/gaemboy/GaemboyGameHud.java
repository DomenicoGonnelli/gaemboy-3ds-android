/* Floating Gaemboy 3DS menu; delegates to native Azahar core. GPL-3.0-or-later */
package org.citra.citra_emu.gaemboy;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;
import android.widget.TextView;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.OnBackPressedDispatcherOwner;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

public final class GaemboyGameHud {
    private static final String PREFS = "gaemboy3ds_menu_position";
    private static boolean registered;
    private static final Map<Activity, View> views = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<Activity, OnBackPressedCallback> callbacks = Collections.synchronizedMap(new WeakHashMap<>());
    private GaemboyGameHud() { }

    public static synchronized void register(Application app) {
        if (registered) return;
        registered = true;
        app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityCreated(Activity a, Bundle state) {
                // Games launched from outside (GAEMBOY app hand-off) skip the home,
                // so remember title/URI here for the pause menu and cover.
                if (a.getClass().getName().endsWith("EmulationActivity")) {
                    GaemboyCloudSave.restore(a, state);
                    GaemboyBackdrop.rememberLaunch(a);
                    GaemboyHomeActivity.registerLaunch(a);
                    GaemboyCloudSave.start(a);
                }
            }
            @Override public void onActivityStarted(Activity a) { }
            @Override public void onActivityResumed(Activity a) {
                if (!a.getClass().getName().endsWith("EmulationActivity")) return;
                FrameLayout root = a.findViewById(android.R.id.content);
                if (root != null) root.postDelayed(() -> attach(a), 450);
            }
            @Override public void onActivityPaused(Activity a) { }
            @Override public void onActivityStopped(Activity a) { }
            @Override public void onActivitySaveInstanceState(Activity a, Bundle state) { }
            @Override public void onActivityDestroyed(Activity a) {
                GaemboyCloudSave.stop(a);
                views.remove(a);
                OnBackPressedCallback callback = callbacks.remove(a);
                if (callback != null) callback.remove();
            }
        });
    }
    private static int dp(Context c, float n) { return GaemboyUi.dp(c, n); }
    private static String key(Activity a) {
        return a.getResources().getConfiguration().orientation == 2 ? "landscape" : "portrait";
    }
    private static void attach(Activity a) {
        if (a.isFinishing() || a.isDestroyed() || views.containsKey(a)) return;
        FrameLayout root = a.findViewById(android.R.id.content);
        if (root == null) return;
        TextView menu = GaemboyUi.label(a, "●\nMenu", 11, GaemboyUi.WHITE, true);
        menu.setGravity(Gravity.CENTER);
        menu.setLineSpacing(-dp(a, 2), 1f);
        menu.setBackground(GaemboyUi.outline(a, 0xD43B173B, 13, 0xFFD05B9B));
        menu.setContentDescription("Apri menu Gaemboy e metti in pausa il gioco");
        menu.setElevation(dp(a, 8));
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(dp(a, 57), dp(a, 47));
        p.gravity = Gravity.TOP | Gravity.START;
        p.leftMargin = dp(a, 10);
        p.topMargin = dp(a, 12);
        root.addView(menu, p);
        views.put(a, menu);
        root.post(() -> restore(a, root, menu));
        menu.setOnClickListener(v -> GaemboyPauseDialog.open(a));
        menu.setOnTouchListener(new View.OnTouchListener() {
            float originX, originY, downX, downY;
            boolean drag;
            int threshold = ViewConfiguration.get(a).getScaledTouchSlop();
            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        originX = v.getX(); originY = v.getY();
                        downX = e.getRawX(); downY = e.getRawY(); drag = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = e.getRawX() - downX;
                        float dy = e.getRawY() - downY;
                        if (Math.abs(dx) > threshold || Math.abs(dy) > threshold) drag = true;
                        if (drag) {
                            v.setX(Math.max(0, Math.min(root.getWidth() - v.getWidth(), originX + dx)));
                            v.setY(Math.max(0, Math.min(root.getHeight() - v.getHeight(), originY + dy)));
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (drag) save(a, root, v);
                        else v.performClick();
                        return true;
                    case MotionEvent.ACTION_CANCEL: return true;
                    default: return false;
                }
            }
        });
        if (a instanceof OnBackPressedDispatcherOwner && !callbacks.containsKey(a)) {
            OnBackPressedCallback back = new OnBackPressedCallback(true) {
                @Override public void handleOnBackPressed() { GaemboyPauseDialog.open(a); }
            };
            ((OnBackPressedDispatcherOwner) a).getOnBackPressedDispatcher().addCallback(back);
            callbacks.put(a, back);
        }
    }
    static void openNativeDrawer(Activity a) {
        OnBackPressedCallback callback = callbacks.get(a);
        if (callback != null) callback.setEnabled(false);
        try { a.onBackPressed(); }
        finally { if (callback != null) callback.setEnabled(true); }
    }
    private static void save(Activity a, FrameLayout root, View v) {
        if (root.getWidth() <= 0 || root.getHeight() <= 0) return;
        a.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putFloat(key(a) + "_x", v.getX() / root.getWidth())
            .putFloat(key(a) + "_y", v.getY() / root.getHeight())
            .apply();
    }
    private static void restore(Activity a, FrameLayout root, View v) {
        SharedPreferences p = a.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        float x = p.getFloat(key(a) + "_x", .88f);
        float y = p.getFloat(key(a) + "_y", .02f);
        if (root.getWidth() <= 0 || root.getHeight() <= 0) return;
        v.setX(Math.max(0, Math.min(root.getWidth() - v.getWidth(), x * root.getWidth())));
        v.setY(Math.max(0, Math.min(root.getHeight() - v.getHeight(), y * root.getHeight())));
    }
}
