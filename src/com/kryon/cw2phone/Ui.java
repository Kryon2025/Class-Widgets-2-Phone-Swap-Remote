package com.kryon.cw2phone;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/** 手机端通用 UI 工具：色板、dp 换算、圆角 Drawable、文本与胶囊按钮。 */
final class Ui {
    static final int BG_TOP = 0xFF070B12;
    static final int BG_BOTTOM = 0xFF0C1524;
    static final int CARD = 0xCC131C2B;
    static final int CARD_SOLID = 0xFF131C2B;
    static final int CARD_SOFT = 0xFF1B2738;
    static final int TEXT = 0xFFF4F7FB;
    static final int MUTED = 0xFF97A4B7;
    static final int DIM = 0xFF5E6B7D;
    static final int ACCENT = 0xFF3DD9C8;
    static final int ON_ACCENT = 0xFF03211E;
    static final int WARN = 0xFFF5B24F;
    static final int DANGER = 0xFFFF8A8A;
    static final int HAIRLINE = 0x1FFFFFFF;

    private Ui() { }

    static int dp(Context c, float v) {
        return Math.max(1, Math.round(v * c.getResources().getDisplayMetrics().density));
    }

    static float px(Context c, float dp) {
        return dp * c.getResources().getDisplayMetrics().density;
    }

    static float sp(Context c, float sp) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, c.getResources().getDisplayMetrics());
    }

    static GradientDrawable shape(Context c, int fill, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(px(c, radiusDp));
        return g;
    }

    static GradientDrawable shapeStroke(Context c, int fill, float radiusDp, int strokeColor, float strokeDp) {
        GradientDrawable g = shape(c, fill, radiusDp);
        g.setStroke(Math.max(1, dp(c, strokeDp)), strokeColor);
        return g;
    }

    static GradientDrawable gradient(Context c, int[] colors, GradientDrawable.Orientation orientation, float radiusDp) {
        GradientDrawable g = new GradientDrawable(orientation, colors);
        g.setCornerRadius(px(c, radiusDp));
        return g;
    }

    static TextView label(Context c, CharSequence text, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(text == null ? "" : text);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setTypeface(Typeface.create("sans-serif", bold ? Typeface.BOLD : Typeface.NORMAL));
        t.setIncludeFontPadding(false);
        t.setLineSpacing(0, 1.08f);
        return t;
    }

    static TextView pill(Context c, String text, float spSize, int fill, int textColor, boolean outline, int strokeColor) {
        TextView b = label(c, text, spSize, textColor, true);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(c, 18), dp(c, 11), dp(c, 18), dp(c, 11));
        b.setBackground(outline ? shapeStroke(c, Color.TRANSPARENT, 26, strokeColor, 1.2f) : shape(c, fill, 26));
        b.setClickable(true);
        b.setFocusable(true);
        return b;
    }

    static LinearLayout.LayoutParams lp(int width, int height, int topMarginPx) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(width, height);
        if (topMarginPx > 0) lp.topMargin = topMarginPx;
        return lp;
    }

    static LinearLayout.LayoutParams lpWeight(float weight, int height, int topMarginPx) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, height, weight);
        if (topMarginPx > 0) lp.topMargin = topMarginPx;
        return lp;
    }

    static LinearLayout horizontal(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    static LinearLayout vertical(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    static int blend(int base, int accent, float t) {
        t = Math.max(0f, Math.min(1f, t));
        int r = Math.round(Color.red(base) * (1 - t) + Color.red(accent) * t);
        int g = Math.round(Color.green(base) * (1 - t) + Color.green(accent) * t);
        int b = Math.round(Color.blue(base) * (1 - t) + Color.blue(accent) * t);
        return Color.rgb(r, g, b);
    }

    static int alpha(int color, float a) {
        int al = Math.max(0, Math.min(255, Math.round(255 * a)));
        return Color.argb(al, Color.red(color), Color.green(color), Color.blue(color));
    }

    static int safeColor(String color, int fallback) {
        if (color == null || color.isEmpty()) return fallback;
        try { return Color.parseColor(color.startsWith("#") ? color : "#" + color); }
        catch (Exception e) { return fallback; }
    }

    static String prettyDate(String iso) {
        try {
            java.util.Date d = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.CHINA).parse(iso);
            return new java.text.SimpleDateFormat("M月d日", java.util.Locale.CHINA).format(d);
        } catch (Exception e) {
            return iso == null ? "" : iso;
        }
    }

    static String shortDate(String iso) {
        try {
            java.util.Date d = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.CHINA).parse(iso);
            return new java.text.SimpleDateFormat("MM-dd", java.util.Locale.CHINA).format(d);
        } catch (Exception e) {
            return iso == null ? "" : iso;
        }
    }
}
