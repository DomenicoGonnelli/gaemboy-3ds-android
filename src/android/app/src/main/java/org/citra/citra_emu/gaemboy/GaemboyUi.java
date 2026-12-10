/* GAEMBOY Android UI design system; GPL-3.0-or-later */
package org.citra.citra_emu.gaemboy;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

final class GaemboyUi {
    static final int BG = 0xFF100B18;
    static final int SURFACE = 0xFF241325;
    static final int SURFACE2 = 0xFF381B37;
    static final int PINK = 0xFFE92D80;
    static final int PINK_DARK = 0xFF91123B;
    static final int WHITE = 0xFFFFF6FB;
    static final int MUTED = 0xFFD8B8CB;
    static final int BORDER = 0xFF5C3152;

    private GaemboyUi() { }
    static int dp(Context c, float n) {
        return Math.round(c.getResources().getDisplayMetrics().density * n);
    }
    static GradientDrawable bg(Context c, int color, float r) {
        GradientDrawable result = new GradientDrawable();
        result.setColor(color);
        result.setCornerRadius(dp(c, r));
        return result;
    }
    static GradientDrawable outline(Context c, int color, float r, int line) {
        GradientDrawable result = bg(c, color, r);
        result.setStroke(dp(c, 1), line);
        return result;
    }
    static GradientDrawable gradient(Context c, int a, int b, float r) {
        GradientDrawable result = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{a, b});
        result.setCornerRadius(dp(c, r));
        return result;
    }
    static TextView label(Context c, String text, float size, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        if (bold) t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return t;
    }
    static TextView button(Context c, String text, boolean accent) {
        TextView b = label(c, text, 14f, WHITE, true);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(dp(c, 46));
        b.setPadding(dp(c, 14), dp(c, 10), dp(c, 14), dp(c, 10));
        b.setBackground(accent ? gradient(c, PINK, 0xFFB72268, 13) : outline(c, SURFACE2, 13, BORDER));
        b.setClickable(true);
        return b;
    }
    static LinearLayout col(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }
    static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }
    static void gap(LinearLayout l, Context c, int height) {
        l.addView(new View(c), new LinearLayout.LayoutParams(1, dp(c, height)));
    }
}
