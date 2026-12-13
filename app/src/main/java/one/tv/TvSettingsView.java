package one.tv;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static one.tv.TvArtwork.Icon.*;
import static one.tv.TvTheme.*;

final class TvSettingsView extends LinearLayout {
    private enum Section {
        MENU("Menú superior", TvArtwork.Icon.MENU),
        CONTENT("Contenido de Inicio", TILES),
        APPEARANCE("Apariencia", TYPE),
        STARTUP("Al encender", POWER),
        CHANNELS("Canales", TV);

        final String title;
        final TvArtwork.Icon icon;

        Section(String title, TvArtwork.Icon icon) {
            this.title = title;
            this.icon = icon;
        }
    }

    private enum RowControl { LINK, TEXT, ON, OFF }

    private final TvTheme theme;
    private final SharedPreferences preferences;
    private final Runnable exit;
    private final Runnable reloadChannels;
    private final LinearLayout sidebar;
    private final ScrollView detail;
    private final ImageButton back;
    private final int sidebarWidth;
    private final List<TextView> categories = new ArrayList<>();
    private final List<View> rows = new ArrayList<>();
    private Section section = Section.MENU;
    private boolean expanded;
    private ValueAnimator slide;
    private LinearLayout options;

    TvSettingsView(Context context, SharedPreferences preferences, Runnable exit, Runnable reloadChannels) {
        super(context);
        this.preferences = preferences;
        this.exit = exit;
        this.reloadChannels = reloadChannels;
        theme = new TvTheme(context, CYAN, 1f);
        sidebarWidth = theme.px(505);

        setOrientation(VERTICAL);
        setBackgroundColor(BACKGROUND);
        LinearLayout header = new LinearLayout(context);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(theme.px(74), 0, theme.px(74), 0);
        back = new ImageButton(context);
        back.setImageDrawable(TvArtwork.icon(BACK, TEXT, theme.px(31)));
        back.setContentDescription("Volver");
        back.setBackground(theme.focus(SURFACE, OUTLINE, 15, FOCUS));
        theme.control(back, () -> {
            if (!showCategories()) exit.run();
        });
        header.addView(back, new LayoutParams(theme.px(60), theme.px(60)));
        TextView title = theme.text("Ajustes", 60, TEXT, true);
        LayoutParams titleLayout = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        titleLayout.leftMargin = theme.px(25);
        header.addView(title, titleLayout);
        addView(header, new LayoutParams(LayoutParams.MATCH_PARENT, theme.px(174)));

        FrameLayout body = new FrameLayout(context);
        addView(body, new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1));
        detail = new ScrollView(context);
        detail.setVerticalScrollBarEnabled(false);
        detail.setFocusable(false);
        FrameLayout.LayoutParams detailLayout = new FrameLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT);
        detailLayout.leftMargin = sidebarWidth;
        body.addView(detail, detailLayout);

        sidebar = theme.column();
        sidebar.setBackgroundColor(BACKGROUND);
        sidebar.setPadding(theme.px(74), theme.px(13), theme.px(16), 0);
        body.addView(sidebar, new FrameLayout.LayoutParams(sidebarWidth, LayoutParams.MATCH_PARENT));
        for (Section item : Section.values()) {
            TextView category = theme.oneLine(item.title, 27, MUTED, true);
            category.setGravity(Gravity.CENTER_VERTICAL);
            category.setPadding(theme.px(18), 0, theme.px(12), 0);
            category.setCompoundDrawablePadding(theme.px(18));
            theme.control(category, () -> open(item));
            category.setOnFocusChangeListener((view, focused) -> {
                if (focused && !expanded && section != item) {
                    section = item;
                    updateCategories();
                    renderSection(-1);
                }
            });
            category.setNextFocusRightId(category.getId());
            LayoutParams params = new LayoutParams(LayoutParams.MATCH_PARENT, theme.px(71));
            params.bottomMargin = theme.px(11);
            sidebar.addView(category, params);
            categories.add(category);
        }
        for (int i = 0; i < categories.size(); i++) {
            TextView category = categories.get(i);
            category.setNextFocusUpId(i == 0 ? back.getId() : categories.get(i - 1).getId());
            category.setNextFocusDownId(categories.get(Math.min(i + 1, categories.size() - 1)).getId());
        }
        selectCategory();
    }

    boolean openFocusedCategory() {
        if (expanded || !sidebar.hasFocus()) return false;
        open(section);
        return true;
    }

    boolean showCategories() {
        if (!expanded) return false;
        expanded = false;
        sidebar.setVisibility(VISIBLE);
        sidebar.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        selectCategory();
        animateSidebar(0);
        return true;
    }

    private void selectCategory() {
        updateCategories();
        renderSection(-1);
        TextView selected = categories.get(section.ordinal());
        back.setNextFocusDownId(selected.getId());
        selected.requestFocus();
    }

    private void open(Section item) {
        section = item;
        if (!expanded) {
            expanded = true;
            sidebar.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            animateSidebar(-sidebarWidth);
        }
        renderSection(0);
    }

    private void animateSidebar(int target) {
        if (slide != null) slide.cancel();
        ValueAnimator animation = ValueAnimator.ofInt(Math.round(sidebar.getTranslationX()), target);
        slide = animation;
        animation.setDuration(220);
        animation.addUpdateListener(value -> {
            int offset = (int) value.getAnimatedValue();
            sidebar.setTranslationX(offset);
            FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) detail.getLayoutParams();
            params.leftMargin = sidebarWidth + offset;
            detail.setLayoutParams(params);
            if (offset == -sidebarWidth && expanded) sidebar.setVisibility(INVISIBLE);
        });
        animation.start();
    }

    @Override protected void onDetachedFromWindow() {
        if (slide != null) slide.cancel();
        super.onDetachedFromWindow();
    }

    private void updateCategories() {
        for (Section item : Section.values()) {
            TextView category = categories.get(item.ordinal());
            boolean selected = item == section;
            int color = selected ? CYAN : MUTED;
            category.setTextColor(theme.selectedText(color));
            Drawable icon = TvArtwork.icon(item.icon, color, theme.px(31));
            category.setCompoundDrawablesWithIntrinsicBounds(icon, null, null, null);
            category.setBackground(theme.focus(selected ? 0xff192837 : Color.TRANSPARENT,
                    Color.TRANSPARENT, 15, FOCUS));
            category.setSelected(selected);
        }
    }

    private void beginOptions(String title) {
        rows.clear();
        detail.removeAllViews();
        detail.scrollTo(0, 0);
        options = theme.column();
        options.setPadding(theme.px(expanded ? 74 : 42), theme.px(20), theme.px(74), theme.px(34));
        detail.addView(options, new ScrollView.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        options.addView(theme.text(title, 38, TEXT, true));
        theme.gap(options, 23);
    }

    private void renderSection(int focusIndex) {
        beginOptions(section.title);
        switch (section) {
            case MENU:
                row("Apartados visibles", "", RowControl.LINK, () -> visibleTabs(0));
                row("Orden de apartados", "", RowControl.LINK, () -> reorderTabs(0));
                choice("Alineación", "alignment", "Centrado", "Centrado", "Izquierda");
                toggle("Mostrar logo", "logo", true);
                toggle("Mostrar reloj", "clock", false);
                break;
            case CONTENT:
                toggle("Contenido destacado", "featured", true);
                toggle("Continuar viendo", "continue", true);
                toggle("Canales", "channels", true);
                choice("Orden de filas", "rowOrder", "Destacado primero", "Destacado primero", "Canales primero");
                choice("Tamaño del destacado", "banner", "Compacto", "Compacto", "Grande", "Sin banner");
                break;
            case APPEARANCE:
                launcherIcon();
                choice("Acento", "accent", "Celeste", "Celeste", "Blanco");
                choice("Escala de texto", "scale", "100 %", "80 %", "90 %", "100 %", "110 %", "120 %");
                choice("Tamaño de tarjetas", "cards", "Mediano", "Pequeño", "Mediano", "Grande");
                choice("Tamaño del menú", "menuSize", "Compacto", "Compacto", "Normal");
                choice("Indicador del menú", "indicator", "Línea", "Línea", "Fondo", "Texto");
                row("Restablecer Inicio", "", RowControl.LINK, this::confirmReset);
                break;
            case STARTUP:
                choice("Abrir aplicación en", "startup", "Inicio", "Inicio", "TV", "Música", "Películas", "Series");
                break;
            case CHANNELS:
                row("Actualizar canales", "", RowControl.LINK, reloadChannels);
                break;
        }
        finishOptions(focusIndex);
    }

    private String[] tabs() {
        return preferences.getString("tabs", "TV,Música,Películas,Series").split(",");
    }

    private void visibleTabs(int focusIndex) {
        beginOptions("Apartados visibles");
        for (String tab : tabs()) {
            String key = "tab." + tab;
            boolean enabled = preferences.getBoolean(key, true);
            int position = rows.size();
            row(tab, "", enabled ? RowControl.ON : RowControl.OFF, () -> {
                preferences.edit().putBoolean(key, !enabled).apply();
                visibleTabs(position);
            });
        }
        finishOptions(focusIndex);
    }

    private void reorderTabs(int focusIndex) {
        beginOptions("Orden de apartados");
        List<String> order = Arrays.asList(tabs());
        for (int i = 0; i < order.size(); i++) {
            int position = i;
            row(order.get(i), i == 0 ? "Primero" : "Mover a la izquierda", RowControl.TEXT, () -> {
                if (position == 0) return;
                Collections.swap(order, position, position - 1);
                preferences.edit().putString("tabs", String.join(",", order)).apply();
                reorderTabs(position - 1);
            });
        }
        finishOptions(focusIndex);
    }

    private void toggle(String title, String key, boolean fallback) {
        boolean enabled = preferences.getBoolean(key, fallback);
        int position = rows.size();
        row(title, "", enabled ? RowControl.ON : RowControl.OFF, () -> {
            preferences.edit().putBoolean(key, !enabled).apply();
            renderSection(position);
        });
    }

    private void choice(String title, String key, String fallback, String... values) {
        String current = preferences.getString(key, fallback);
        int position = rows.size();
        row(title, current, RowControl.LINK, () -> {
            beginOptions(title);
            int selected = 0;
            for (int i = 0; i < values.length; i++) {
                String value = values[i];
                boolean active = current.equals(value);
                if (active) selected = i;
                row(value, active ? "Seleccionado" : "", RowControl.TEXT, () -> {
                    preferences.edit().putString(key, value).apply();
                    renderSection(position);
                });
            }
            finishOptions(selected);
        });
    }

    private void launcherIcon() {
        String title = "Icono del launcher";
        LauncherIcon current = LauncherIcon.current(getContext());
        int position = rows.size();
        row(title, current.label, RowControl.LINK, () -> {
            beginOptions(title);
            for (LauncherIcon icon : LauncherIcon.values()) {
                LinearLayout item = row(icon.label, icon == current ? "Seleccionado" : "", RowControl.TEXT, () -> {
                    try {
                        icon.select(getContext());
                        renderSection(position);
                    } catch (RuntimeException failure) {
                        Log.w("OneLauncher", "No se pudo cambiar el icono", failure);
                        Toast.makeText(getContext(), "No se pudo cambiar el icono", Toast.LENGTH_SHORT).show();
                    }
                });
                ImageView preview = new ImageView(getContext());
                preview.setImageResource(icon.drawable);
                preview.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
                LayoutParams layout = new LayoutParams(theme.px(58), theme.px(58));
                layout.rightMargin = theme.px(17);
                item.addView(preview, 0, layout);
            }
            finishOptions(current.ordinal());
        });
    }

    private void confirmReset() {
        int position = rows.size() - 1;
        beginOptions("¿Restablecer Inicio?");
        row("Cancelar", "", RowControl.TEXT, () -> renderSection(position));
        row("Restablecer", "", RowControl.TEXT, () -> {
            preferences.edit().clear().apply();
            renderSection(0);
        });
        finishOptions(0);
    }

    private LinearLayout row(String title, String value, RowControl control, Runnable action) {
        int position = rows.size();
        LinearLayout row = new LinearLayout(getContext());
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(theme.px(23), 0, theme.px(23), 0);
        row.setBackground(theme.focus(Color.TRANSPARENT, Color.TRANSPARENT, 15, FOCUS));
        theme.control(row, () -> {
            if (expanded) action.run(); else {
                open(section);
                rows.get(position).requestFocus();
            }
        });
        row.setFocusable(expanded);
        row.setContentDescription(value.isEmpty() ? title : title + ", " + value);
        TextView label = theme.oneLine(title, 29, TEXT, false);
        row.addView(label, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1));
        if (control == RowControl.ON || control == RowControl.OFF) {
            boolean checked = control == RowControl.ON;
            FrameLayout track = new FrameLayout(getContext());
            track.setBackground(theme.shape(checked ? CYAN : 0xff3c485a, 18, Color.TRANSPARENT, 0));
            View thumb = new View(getContext());
            thumb.setBackground(theme.shape(checked ? FOCUS : MUTED, 16, Color.TRANSPARENT, 0));
            FrameLayout.LayoutParams thumbLayout = new FrameLayout.LayoutParams(
                    theme.px(23), theme.px(23), Gravity.CENTER_VERTICAL | (checked ? Gravity.RIGHT : Gravity.LEFT));
            thumbLayout.setMargins(theme.px(4), 0, theme.px(4), 0);
            track.addView(thumb, thumbLayout);
            row.addView(track, new LayoutParams(theme.px(56), theme.px(31)));
            row.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                @Override public void onInitializeAccessibilityNodeInfo(View view, AccessibilityNodeInfo info) {
                    super.onInitializeAccessibilityNodeInfo(view, info);
                    info.setClassName("android.widget.Switch");
                    info.setCheckable(true);
                    info.setChecked(checked);
                }
            });
        } else {
            TextView status = theme.oneLine(value, 25, MUTED, false);
            status.setCompoundDrawablePadding(theme.px(14));
            if (control == RowControl.LINK) status.setCompoundDrawablesWithIntrinsicBounds(null, null,
                    TvArtwork.icon(CHEVRON, MUTED, theme.px(24)), null);
            row.addView(status);
        }
        options.addView(row, new LayoutParams(LayoutParams.MATCH_PARENT, theme.px(74)));
        View divider = new View(getContext());
        divider.setBackgroundColor(OUTLINE);
        LayoutParams dividerParams = new LayoutParams(LayoutParams.MATCH_PARENT, Math.max(1, theme.px(1)));
        dividerParams.setMargins(theme.px(23), 0, theme.px(23), theme.px(10));
        options.addView(divider, dividerParams);
        rows.add(row);
        return row;
    }

    private void finishOptions(int focusIndex) {
        if (!expanded || rows.isEmpty()) return;
        back.setNextFocusDownId(rows.get(0).getId());
        for (int i = 0; i < rows.size(); i++) {
            View row = rows.get(i);
            row.setNextFocusRightId(row.getId());
            row.setNextFocusUpId(i == 0 ? back.getId() : rows.get(i - 1).getId());
            row.setNextFocusDownId(rows.get(Math.min(rows.size() - 1, i + 1)).getId());
        }
        if (focusIndex >= 0) rows.get(Math.min(focusIndex, rows.size() - 1)).requestFocus();
    }
}
