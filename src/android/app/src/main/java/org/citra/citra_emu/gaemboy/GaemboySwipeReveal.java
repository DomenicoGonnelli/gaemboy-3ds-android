/* GAEMBOY 3DS Android UX33: Web-like swipe-right actions. GPL-3.0-or-later. */
package org.citra.citra_emu.gaemboy;

import android.content.Context;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/** A horizontal gesture component which leaves vertical scrolling to its parent. */
final class GaemboySwipeReveal extends FrameLayout {
    private final View foreground;
    private final View[] buttons;
    private final int reveal;
    private final int slop;
    private float downX, downY;
    private float previousOffset;
    private boolean horizontal, open, startedOnGallery;

    GaemboySwipeReveal(Context context, View face, Runnable onDelete) {
        this(context, face, null, null, onDelete);
    }

    GaemboySwipeReveal(Context context, View face,
                       Runnable onRename, Runnable onShare, Runnable onDelete) {
        super(context);
        setBackground(GaemboyUi.bg(context, 0xFF230020, 17));
        setClipToOutline(true);
        setClipChildren(true);
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
        final boolean all = onRename != null && onShare != null;
        reveal = GaemboyUi.dp(context, all ? 156 : 92);
        LinearLayout actions = GaemboyUi.row(context);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        if (all) {
            addButton(context, actions, "Modifica", 0xFF2D6CDF, onRename, 52);
            addButton(context, actions, "Condividi", 0xFF21A179, onShare, 52);
        }
        addButton(context, actions, "Elimina", 0xFFD32B2B, onDelete, all ? 52 : 92);
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(reveal, -1, Gravity.START);
        addView(actions, p);
        buttons = new View[actions.getChildCount()];
        for (int i = 0; i < buttons.length; i++) buttons[i] = actions.getChildAt(i);
        foreground = face;
        addView(face, new FrameLayout.LayoutParams(-1, -2));
        setActionsAccessible(false);
    }

    private void addButton(Context context, LinearLayout row, String name,
                           int color, Runnable action, int widthDp) {
        TextView b = GaemboyUi.label(context, name, 10, 0xFFFFFFFF, true);
        b.setGravity(Gravity.CENTER);
        b.setBackgroundColor(color);
        b.setContentDescription(name + " gioco");
        b.setOnClickListener(v -> { close(); action.run(); });
        row.addView(b, new LinearLayout.LayoutParams(GaemboyUi.dp(context, widthDp), -1));
    }

    private void setActionsAccessible(boolean yes) {
        for (View b : buttons) b.setImportantForAccessibility(yes ?
                View.IMPORTANT_FOR_ACCESSIBILITY_YES : View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    }
    void close() {
        open = false;
        foreground.animate().translationX(0).setDuration(150).start();
        setActionsAccessible(false);
    }
    private boolean touchesGallery(MotionEvent ev) {
        View gallery = foreground.findViewWithTag("gaemboy_scrollable_gallery");
        if (gallery == null || gallery.getWidth() == 0 || gallery.getHeight() == 0) return false;
        int[] xy = new int[2];
        gallery.getLocationOnScreen(xy);
        return ev.getRawX() >= xy[0] && ev.getRawX() < xy[0] + gallery.getWidth()
                && ev.getRawY() >= xy[1] && ev.getRawY() < xy[1] + gallery.getHeight();
    }
    @Override public boolean onInterceptTouchEvent(MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = ev.getX(); downY = ev.getY();
                previousOffset = open ? reveal : 0f;
                startedOnGallery = touchesGallery(ev);
                horizontal = false;
                return false;
            case MotionEvent.ACTION_MOVE:
                if (startedOnGallery) return false;
                float dx = ev.getX() - downX;
                float dy = ev.getY() - downY;
                if (Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy) * 1.35f) {
                    horizontal = true;
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                    return true;
                }
                return false;
            default:
                return false;
        }
    }
    @Override public boolean onTouchEvent(MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!horizontal) return true;
                float offset = Math.max(0, Math.min(reveal, previousOffset + ev.getX() - downX));
                foreground.setTranslationX(offset);
                return true;
            case MotionEvent.ACTION_UP:
                if (horizontal) {
                    float distance = previousOffset + ev.getX() - downX;
                    open = distance > reveal * .5f;
                    foreground.animate().translationX(open ? reveal : 0).setDuration(150).start();
                    setActionsAccessible(open);
                }
                horizontal = false;
                return true;
            case MotionEvent.ACTION_CANCEL:
                foreground.animate().translationX(open ? reveal : 0).setDuration(150).start();
                horizontal = false;
                return true;
            default:
                return true;
        }
    }
}
