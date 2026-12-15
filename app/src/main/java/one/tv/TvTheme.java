package one.tv;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

final class TvTheme {
    static final int BACKGROUND = 0xff000000;
    static final int SURFACE = 0xff171719;
    static final int OUTLINE = 0xff262d3a;
    static final int TEXT = 0xfff5f7fb;
    static final int MUTED = 0xffb3bece;
    static final int CYAN = 0xff8edaff;
    static final int FOCUS = 0xff303033;

    private final Context context;
    private final float textScale;
    final int accent;

    TvTheme(Context context, int accent, float textScale) {
        this.context = context;
        this.accent = accent;
        this.textScale = textScale;
    }

    int px(float size) {
        DisplayMetrics metrics = context.getResources().getDisplayMetrics();
        // Keep the 16:9 design proportional on TVs and phones across density settings.
        float scale = Math.min(Math.max(metrics.widthPixels, metrics.heightPixels) / 1600f,
                Math.min(metrics.widthPixels, metrics.heightPixels) / 900f);
        return Math.round(size * scale);
    }

    LinearLayout column() {
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    TextView text(String value, int size, int color, boolean bold) {
        TextView text = new TextView(context);
        text.setText(value);
        text.setTextColor(color);
        text.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(size * textScale));
        text.setIncludeFontPadding(false);
        if (bold) text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return text;
    }

    TextView oneLine(String value, int size, int color, boolean bold) {
        TextView text = text(value, size, color, bold);
        text.setSingleLine();
        text.setEllipsize(TextUtils.TruncateAt.END);
        return text;
    }

    GradientDrawable shape(int color, int radius, int stroke, int strokeWidth) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(px(radius));
        if (strokeWidth > 0) shape.setStroke(Math.max(1, px(strokeWidth)), stroke);
        return shape;
    }

    StateListDrawable focus(int fill, int border, int radius, int focusedFill) {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, shape(focusedFill, radius, accent, 3));
        states.addState(new int[]{android.R.attr.state_pressed}, shape(focusedFill, radius, accent, 2));
        states.addState(new int[]{}, shape(fill, radius, border, border == Color.TRANSPARENT ? 0 : 1));
        return states;
    }

    void control(View view, Runnable action) {
        view.setId(View.generateViewId());
        view.setFocusable(true);
        view.setOnClickListener(v -> action.run());
    }

    TextView button(String title, Runnable action) {
        TextView button = oneLine(title, 28, TEXT, true);
        button.setGravity(Gravity.CENTER);
        button.setPadding(px(24), 0, px(24), 0);
        button.setBackground(focus(SURFACE, OUTLINE, 15, FOCUS));
        control(button, action);
        return button;
    }

    ColorStateList selectedText(int normal) {
        return new ColorStateList(new int[][]{
                {android.R.attr.state_focused}, {}
        }, new int[]{TEXT, normal});
    }

    void gap(LinearLayout column, int height) {
        column.addView(new View(context), new LinearLayout.LayoutParams(1, px(height)));
    }
}
