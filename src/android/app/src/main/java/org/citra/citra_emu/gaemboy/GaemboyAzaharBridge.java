/* Native Azahar functions used by GAEMBOY Android's UI. GPL-3.0-or-later. */
package org.citra.citra_emu.gaemboy;

import android.app.Activity;
import android.view.Menu;
import android.view.View;
import android.view.ViewGroup;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * Uses existing Azahar JNI entry points; it never implements emulation itself.
 * Names were checked against Azahar's NativeLibrary.kt. The build script checks
 * the local fork's declarations before enabling the custom menu.
 */
final class GaemboyAzaharBridge {
    private static final String NATIVE = "org.citra.citra_emu.NativeLibrary";
    private GaemboyAzaharBridge() { }

    private static Object invoke(String method, Class<?>[] params, Object... args) throws Exception {
        Class<?> klass = Class.forName(NATIVE);
        Method m = klass.getMethod(method, params);
        Object obj = Modifier.isStatic(m.getModifiers()) ? null : klass.getField("INSTANCE").get(null);
        return m.invoke(obj, args);
    }
    private static boolean run(String name, Class<?>[] types, Object... args) {
        try { invoke(name, types, args); return true; }
        catch (Exception | LinkageError ignored) { return false; }
    }
    static boolean running() {
        try { return Boolean.TRUE.equals(invoke("isRunning", new Class<?>[0])); }
        catch (Exception | LinkageError ignored) { return false; }
    }
    static boolean pause() { return run("pauseEmulation", new Class<?>[0]); }
    static boolean unpause() { return run("unPauseEmulation", new Class<?>[0]); }
    static boolean save(int slot) { return run("saveState", new Class<?>[]{int.class}, slot); }
    static boolean load(int slot) { return run("loadState", new Class<?>[]{int.class}, slot); }
    static boolean speed(double factor) {
        // Azahar's setTemporaryFrameLimit accepts a percentage, not a 0..8 ratio.
        if (factor == 1d) return run("disableTemporaryFrameLimit", new Class<?>[0]);
        return run("setTemporaryFrameLimit", new Class<?>[]{double.class}, 100d * factor);
    }
    static long currentTitleId() {
        try { return ((Number) invoke("getRunningTitleId", new Class<?>[0])).longValue(); }
        catch (Exception | LinkageError ignored) { return 0L; }
    }
    static final class StateInfo {
        final int slot;
        final Date time;
        StateInfo(int slot, Date time) { this.slot = slot; this.time = time; }
    }
    static List<StateInfo> states() {
        List<StateInfo> result = new ArrayList<>();
        try {
            Object list = invoke("getSavestateInfo", new Class<?>[0]);
            if (!(list instanceof Object[])) return result;
            for (Object info : (Object[]) list) {
                int slot = ((Number) info.getClass().getMethod("getSlot").invoke(info)).intValue();
                Object value = info.getClass().getMethod("getTime").invoke(info);
                result.add(new StateInfo(slot, value instanceof Date ? (Date) value : null));
            }
        } catch (Exception | LinkageError ignored) { }
        return result;
    }
    static boolean hasState(int slot) {
        for (StateInfo s : states()) if (s.slot == slot) return true;
        return false;
    }
    /** Routes into Azahar's real Cheats navigation action, not a fake screen. */
    static boolean openCheats(Activity a) {
        int id = a.getResources().getIdentifier("menu_cheats", "id", a.getPackageName());
        return id != 0 && select(a.findViewById(android.R.id.content), id);
    }
    private static boolean select(View view, int id) {
        if (view == null) return false;
        try {
            if (view.getClass().getName().endsWith("NavigationView")) {
                Method getMenu = view.getClass().getMethod("getMenu");
                Object menu = getMenu.invoke(view);
                if (menu instanceof Menu) {
                    return ((Menu) menu).performIdentifierAction(id, 0);
                }
            }
        } catch (Exception ignored) { }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++)
                if (select(group.getChildAt(i), id)) return true;
        }
        return false;
    }
    /** Best effort: invoke Azahar's built-in controls editor, otherwise native drawer. */
    static boolean editControls(Activity a) {
        try {
            Method manager = a.getClass().getMethod("getSupportFragmentManager");
            Object fragments = manager.invoke(a);
            return searchFragments(fragments);
        } catch (Exception ignored) { return false; }
    }
    private static boolean searchFragments(Object manager) {
        if (manager == null) return false;
        try {
            Object list = manager.getClass().getMethod("getFragments").invoke(manager);
            if (!(list instanceof List)) return false;
            for (Object fragment : (List<?>) list) {
                if (fragment == null) continue;
                if (fragment.getClass().getName().endsWith("EmulationFragment")) {
                    Method edit = fragment.getClass().getDeclaredMethod("editControlsPlacement");
                    edit.setAccessible(true);
                    edit.invoke(fragment);
                    return true;
                }
                try {
                    Object nested = fragment.getClass().getMethod("getChildFragmentManager").invoke(fragment);
                    if (searchFragments(nested)) return true;
                } catch (Exception ignored) { }
            }
        } catch (Exception ignored) { }
        return false;
    }
    static void nativeDrawer(Activity a) { GaemboyGameHud.openNativeDrawer(a); }
}
