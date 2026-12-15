package one.tv;

import android.animation.ValueAnimator;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.text.InputType;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import static one.tv.TvArtwork.Icon.*;
import static one.tv.TvTheme.*;

final class TvSettingsView extends LinearLayout {
    private enum Section {
        MENU("Menú superior", TvArtwork.Icon.MENU),
        CONTENT("Contenido de Inicio", TILES),
        APPEARANCE("Apariencia", TYPE),
        STARTUP("Al encender", POWER),
        SOURCES("Fuentes", TvArtwork.Icon.SOURCES),
        SYSTEM("Sistema", POWER);

        final String title;
        final TvArtwork.Icon icon;

        Section(String title, TvArtwork.Icon icon) {
            this.title = title;
            this.icon = icon;
        }
    }

    private enum RowControl { SUBMENU, TEXT, ON, OFF, READ_ONLY }
    private record ParentPanel(Runnable render, Object focusKey, int focusIndex) {}

    private final TvTheme theme;
    private final SharedPreferences preferences;
    private final Runnable exit;
    private final Runnable reloadChannels;
    private final SourceCatalog sources;
    private final Consumer<SourceCatalog.Kind> pickSource;
    private final TdtSelection tdtSelection;
    private final Runnable applyTdt;
    private final BiConsumer<SourceCatalog.Kind, Consumer<EpgMatcher.Result>> assignGuide;
    private SourceCatalog.Kind sourcePage;
    private List<Channels.Channel> terrestrial = List.of();
    private boolean loadingTerrestrial;
    private String terrestrialError = "";
    private Runnable refreshTerrestrial;
    private final LinearLayout sidebar;
    private final FrameLayout detailHost;
    private ScrollView detail;
    private final ImageButton back;
    private final int sidebarWidth;
    private final List<TextView> categories = new ArrayList<>();
    private final List<View> rows = new ArrayList<>();
    private final Set<View> submenuRows = new HashSet<>();
    private final Map<View, Runnable> alternateSubmenus = new HashMap<>();
    private final ArrayDeque<ParentPanel> parents = new ArrayDeque<>();
    private Runnable renderPanel;
    private Section section = Section.MENU;
    private boolean expanded;
    private ValueAnimator slide;
    private LinearLayout options;

    TvSettingsView(Context context, SharedPreferences preferences, Runnable exit, Runnable reloadChannels,
            SourceCatalog sources, Consumer<SourceCatalog.Kind> pickSource,
            TdtSelection tdtSelection, Runnable applyTdt,
            BiConsumer<SourceCatalog.Kind, Consumer<EpgMatcher.Result>> assignGuide) {
        super(context);
        this.preferences = preferences;
        this.exit = exit;
        this.reloadChannels = reloadChannels;
        this.sources = sources;
        this.pickSource = pickSource;
        this.tdtSelection = tdtSelection;
        this.applyTdt = applyTdt;
        this.assignGuide = assignGuide;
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
            if (!backPanel()) exit.run();
        });
        header.addView(back, new LayoutParams(theme.px(60), theme.px(60)));
        TextView title = theme.text("Ajustes", 60, TEXT, true);
        LayoutParams titleLayout = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        titleLayout.leftMargin = theme.px(25);
        header.addView(title, titleLayout);
        addView(header, new LayoutParams(LayoutParams.MATCH_PARENT, theme.px(174)));

        FrameLayout body = new FrameLayout(context);
        addView(body, new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1));
        detailHost = new FrameLayout(context);
        detail = newDetail();
        detailHost.addView(detail);
        FrameLayout.LayoutParams detailLayout = new FrameLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT);
        detailLayout.leftMargin = sidebarWidth;
        body.addView(detailHost, detailLayout);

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

    boolean openFocusedPanel() {
        if (!expanded && sidebar.hasFocus()) {
            open(section);
            return true;
        }
        View focused = detail.findFocus();
        Runnable alternate = alternateSubmenus.get(focused);
        if (alternate != null) {
            enterPanel(focused, rows.indexOf(focused), alternate);
            return true;
        }
        return submenuRows.contains(focused) && focused.performClick();
    }

    boolean backPanel() {
        if (!expanded) return false;
        ParentPanel parent = parents.pollFirst();
        if (parent != null) {
            replacePanel(false, parent.render());
            // A source can move or disappear while its details are open.
            for (View row : rows) {
                if (parent.focusKey().equals(row.getTag())) {
                    row.requestFocus();
                    return true;
                }
            }
            if (!rows.isEmpty()) rows.get(Math.min(parent.focusIndex(), rows.size() - 1)).requestFocus();
            return true;
        }
        finishPanelTransition();
        expanded = false;
        sidebar.setVisibility(VISIBLE);
        sidebar.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        selectCategory();
        animateSidebar(0);
        return true;
    }

    private ScrollView newDetail() {
        ScrollView panel = new ScrollView(getContext());
        panel.setLayoutParams(new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        panel.setVerticalScrollBarEnabled(false);
        panel.setFocusable(false);
        panel.setBackgroundColor(BACKGROUND);
        return panel;
    }

    private void finishPanelTransition() {
        for (int i = detailHost.getChildCount() - 1; i >= 0; i--) {
            View panel = detailHost.getChildAt(i);
            panel.animate().cancel();
            if (panel != detail) detailHost.removeView(panel);
        }
        detail.setTranslationX(0);
    }

    private void enterPanel(View row, int position, Runnable action) {
        parents.push(new ParentPanel(renderPanel, row.getTag(), position));
        replacePanel(true, action);
    }

    private void replacePanel(boolean forward, Runnable render) {
        finishPanelTransition();
        ScrollView previous = detail;
        previous.setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
        previous.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        detail = newDetail();
        float distance = detailHost.getWidth() * (forward ? 1f : -1f);
        detail.setTranslationX(distance);
        detailHost.addView(detail);
        render.run();
        detail.animate().translationX(0).setDuration(220).start();
        previous.animate().translationX(-distance).setDuration(220)
                .withEndAction(() -> detailHost.removeView(previous)).start();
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
            FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) detailHost.getLayoutParams();
            params.leftMargin = sidebarWidth + offset;
            detailHost.setLayoutParams(params);
            if (offset == -sidebarWidth && expanded) sidebar.setVisibility(INVISIBLE);
        });
        animation.start();
    }

    @Override protected void onDetachedFromWindow() {
        if (slide != null) slide.cancel();
        finishPanelTransition();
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
        beginOptions(title, null);
    }

    private void beginOptions(String title, Runnable rebuild) {
        renderPanel = rebuild;
        refreshTerrestrial = null;
        submenuRows.clear();
        alternateSubmenus.clear();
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
        sourcePage = null;
        beginOptions(section.title, () -> renderSection(0));
        switch (section) {
            case MENU:
                row("Apartados visibles", "", RowControl.SUBMENU, () -> visibleTabs(0));
                row("Orden de apartados", "", RowControl.SUBMENU, () -> reorderTabs(0));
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
                row("Restablecer Inicio", "", RowControl.SUBMENU, this::confirmReset);
                break;
            case STARTUP:
                choice("Abrir aplicación en", "startup", "Inicio", "Inicio", "TV", "Música", "Películas", "Series");
                break;
            case SYSTEM:
                row("Actualizaciones", "Versión y novedades", RowControl.SUBMENU, () ->
                        getContext().startActivity(new android.content.Intent(getContext(), UpdateActivity.class)));
                break;
            case SOURCES:
                row("Canales", "TDT e IPTV", RowControl.SUBMENU, this::channelSources);
                row("Radio", "", RowControl.SUBMENU, () -> sourceOptions(SourceCatalog.Kind.RADIO));
                row("EPG", "TV y radio", RowControl.SUBMENU, this::guideSources);
                row("Biblioteca local", "USB y NAS", RowControl.SUBMENU, () -> sourceOptions(SourceCatalog.Kind.LIBRARY));
                break;
        }
        finishOptions(focusIndex);
    }

    void refreshSources(SourceCatalog.Kind kind) {
        if (sourcePage == kind) sourceOptions(kind);
    }

    void updateTerrestrial(List<Channels.Channel> channels, boolean loading, String error) {
        terrestrial = channels;
        loadingTerrestrial = loading;
        terrestrialError = error;
        if (refreshTerrestrial != null) refreshTerrestrial.run();
    }

    private void networkSources(int section) {
        getContext().startActivity(new android.content.Intent(getContext(), Sources.class)
                .putExtra("section", section));
    }

    private void channelSources() {
        sourcePage = null;
        beginOptions("Canales", this::channelSources);
        row("TDT", "DVB-T2", RowControl.SUBMENU,
                () -> terrestrialOptions(Channels.Service.TV));
        row("IPTV", "M3U y Xtream Codes", RowControl.SUBMENU,
                () -> sourceOptions(SourceCatalog.Kind.CHANNELS));
        finishOptions(0);
    }

    private void terrestrialOptions(Channels.Service service) {
        boolean radio = service == Channels.Service.RADIO;
        beginOptions(radio ? "Radios TDT" : "Canales TDT", () -> terrestrialOptions(service));
        long selected = terrestrial.stream().filter(channel -> tdtSelection.type(channel) == service)
                .filter(tdtSelection::includes).count();
        row(radio ? "Escanear radios TDT" : "Escanear canales TDT", "", RowControl.SUBMENU, () -> scanTerrestrial(service));
        row("Seleccionados", String.valueOf(selected), RowControl.TEXT, null);
        row(radio ? "Volver a Radio" : "Volver a Canales", "", RowControl.TEXT, this::backPanel);
        finishOptions(0);
    }

    private void scanTerrestrial(Channels.Service service) {
        beginOptions(service == Channels.Service.RADIO ? "Escanear radios TDT" : "Escanear canales TDT");
        row("Leyendo la lista del televisor…", "", RowControl.TEXT, null);
        row("Cancelar", "", RowControl.TEXT, this::backPanel);
        finishOptions(0);
        refreshTerrestrial = () -> {
            if (loadingTerrestrial) return;
            if (!terrestrialError.isEmpty()) {
                beginOptions("Escaneo TDT");
                row(terrestrialError, "", RowControl.TEXT, null);
                row("Reintentar", "", RowControl.TEXT, () -> scanTerrestrial(service));
                row("Volver", "", RowControl.TEXT, this::backPanel);
                finishOptions(0);
            } else {
                reviewTerrestrial(service, tdtSelection.review(terrestrial, service), 0);
            }
        };
        reloadChannels.run();
    }

    private void reviewTerrestrial(Channels.Service service, List<TdtSelection.Choice> choices, int focusIndex) {
        boolean radio = service == Channels.Service.RADIO;
        beginOptions(radio ? "Elegir emisoras TDT" : "Elegir canales TDT",
                () -> reviewTerrestrial(service, choices, 0));
        if (choices.isEmpty()) {
            row(radio ? "No se encontraron emisoras" : "No se encontraron canales TV", "", RowControl.TEXT, null);
        } else {
            long selected = choices.stream().filter(choice -> choice.selected).count();
            row("Guardar selección", selected + " de " + choices.size(), RowControl.TEXT, () -> {
                tdtSelection.save(service, choices);
                applyTdt.run();
                backPanel();
            });
            boolean markAll = selected != choices.size();
            row(markAll ? "Marcar todos" : "Desmarcar todos", "", RowControl.TEXT, () -> {
                for (TdtSelection.Choice choice : choices) choice.selected = markAll;
                reviewTerrestrial(service, choices, 1);
            });
            options.addView(theme.text("OK marca · Derecha cambia el tipo", 22, MUTED, false));
            theme.gap(options, 12);
            for (TdtSelection.Choice choice : choices) {
                int position = rows.size();
                String title = choice.channel.label();
                if (choice.service != service) title += choice.service == Channels.Service.RADIO ? " · Radio" : " · TV";
                View item = row(title, "", choice.selected ? RowControl.ON : RowControl.OFF, () -> {
                    choice.selected = !choice.selected;
                    reviewTerrestrial(service, choices, position);
                });
                item.setTag(choice);
                Runnable changeType = () -> editTerrestrialType(choice);
                alternateSubmenus.put(item, changeType);
                item.setOnLongClickListener(view -> {
                    enterPanel(item, position, changeType);
                    return true;
                });
            }
        }
        row("Cancelar", "", RowControl.TEXT, this::backPanel);
        finishOptions(focusIndex);
    }

    private void editTerrestrialType(TdtSelection.Choice choice) {
        beginOptions(choice.channel.label());
        row("TV", choice.service == Channels.Service.TV ? "Seleccionado" : "", RowControl.TEXT,
                () -> setTerrestrialType(choice, Channels.Service.TV));
        row("Radio", choice.service == Channels.Service.RADIO ? "Seleccionado" : "", RowControl.TEXT,
                () -> setTerrestrialType(choice, Channels.Service.RADIO));
        row("Volver", "", RowControl.TEXT, this::backPanel);
        finishOptions(choice.service == Channels.Service.TV ? 0 : 1);
    }

    private void setTerrestrialType(TdtSelection.Choice choice, Channels.Service type) {
        choice.service = type;
        backPanel();
    }

    private void sourceOptions(SourceCatalog.Kind kind) {
        sourcePage = kind;
        beginOptions(kind == SourceCatalog.Kind.CHANNELS ? "IPTV" : kind.title, () -> sourceOptions(kind));
        switch (kind) {
            case CHANNELS:
                row("Listas IPTV", "QR, URL o archivo", RowControl.SUBMENU, () -> networkSources(0));
                row("Añadir Xtream Codes", "", RowControl.TEXT, this::addXtream);
                break;
            case RADIO:
                refreshTerrestrial = () -> sourceOptions(kind);
                long total = terrestrial.stream().filter(channel -> tdtSelection.type(channel) == Channels.Service.RADIO).count();
                row("Radios TDT", String.valueOf(total), RowControl.SUBMENU,
                        () -> terrestrialOptions(Channels.Service.RADIO));
                row("Radio IPTV", "QR, URL o archivo", RowControl.SUBMENU, () -> networkSources(1));
                break;
            case EPG:
            case EPG_RADIO:
                if (kind == SourceCatalog.Kind.EPG) {
                    row("EPG de IPTV", "QR, URL o archivo", RowControl.SUBMENU, () -> networkSources(2));
                }
                sourceActions(kind, "Añadir XMLTV por URL", "Elegir archivo XMLTV");
                if (!sources.list(kind).isEmpty()) {
                    row("Comprobar asignación", "", RowControl.SUBMENU, () -> guideAssignments(kind));
                }
                break;
            case LIBRARY:
                row("Elegir carpeta USB o local", "", RowControl.TEXT, () -> pickSource.accept(kind));
                row("Añadir NAS por SMB", "", RowControl.TEXT, () -> addSourceLink(kind, "Añadir NAS por SMB"));
                break;
        }
        List<SourceCatalog.Entry> entries = sources.list(kind);
        for (int i = 0; i < entries.size(); i++) {
            SourceCatalog.Entry item = entries.get(i);
            String type;
            if (item.isXtream()) type = "Xtream Codes";
            else if (item.isDocument()) type = kind == SourceCatalog.Kind.LIBRARY ? "Carpeta" : "Archivo";
            else type = kind == SourceCatalog.Kind.LIBRARY ? "SMB" : "URL";
            String description = kind.isGuide() ? "Prioridad " + (i + 1) : type;
            row(item.name(), description, RowControl.SUBMENU, () -> sourceDetails(kind, item)).setTag(item);
        }
        if (kind == SourceCatalog.Kind.CHANNELS) {
            row("Volver a Canales", "", RowControl.TEXT, this::backPanel);
        } else if (kind.isGuide()) {
            row("Volver a EPG", "", RowControl.TEXT, this::backPanel);
        }
        finishOptions(0);
    }

    private void guideSources() {
        sourcePage = null;
        beginOptions("EPG", this::guideSources);
        row("EPG de TV", "", RowControl.SUBMENU, () -> sourceOptions(SourceCatalog.Kind.EPG));
        row("EPG de radio", "", RowControl.SUBMENU, () -> sourceOptions(SourceCatalog.Kind.EPG_RADIO));
        finishOptions(0);
    }

    private void moveGuide(SourceCatalog.Kind kind, SourceCatalog.Entry item, int direction) {
        sources.moveGuide(kind, item, direction);
        sourceDetails(kind, item);
    }

    private void guideAssignments(SourceCatalog.Kind kind) {
        beginOptions(kind.title + " · Asignación");
        row("Buscando guías por prioridad…", "", RowControl.TEXT, null);
        row("Volver a las fuentes", "", RowControl.TEXT, this::backPanel);
        finishOptions(0);
        LinearLayout loadingPage = options;
        assignGuide.accept(kind, result -> {
            if (options != loadingPage) return;
            beginOptions(kind.title + " · Asignación");
            if (result.matches().isEmpty()) row("No hay servicios sintonizados", "", RowControl.TEXT, null);
            for (EpgMatcher.Match match : result.matches()) {
                row(match.channel(), match.guide() == null ? "Sin guía" : match.guide(), RowControl.READ_ONLY, null);
            }
            if (result.unavailable() > 0) {
                row("Fuentes que no se pudieron leer", String.valueOf(result.unavailable()), RowControl.TEXT, null);
            }
            row("Volver a las fuentes", "", RowControl.TEXT, this::backPanel);
            finishOptions(0);
        });
    }

    private void sourceActions(SourceCatalog.Kind kind, String link, String file) {
        row(link, "", RowControl.TEXT, () -> addSourceLink(kind, link));
        row(file, "", RowControl.TEXT, () -> pickSource.accept(kind));
    }

    private void sourceDetails(SourceCatalog.Kind kind, SourceCatalog.Entry item) {
        beginOptions(item.name());
        row("Volver a " + (kind == SourceCatalog.Kind.CHANNELS ? "IPTV" : kind.title), "", RowControl.TEXT, this::backPanel);
        if (kind.isGuide()) {
            List<SourceCatalog.Entry> entries = sources.list(kind);
            int position = entries.indexOf(item);
            if (position > 0) row("Subir prioridad", "", RowControl.TEXT, () -> moveGuide(kind, item, -1));
            if (position >= 0 && position < entries.size() - 1) {
                row("Bajar prioridad", "", RowControl.TEXT, () -> moveGuide(kind, item, 1));
            }
        }
        row("Quitar fuente", "", RowControl.TEXT, () -> {
            sources.remove(kind, item);
            backPanel();
        });
        finishOptions(0);
    }

    private void addXtream() {
        LinearLayout form = theme.column();
        form.setPadding(theme.px(28), theme.px(16), theme.px(28), 0);
        EditText name = sourceInput(form, "Nombre (opcional)", InputType.TYPE_CLASS_TEXT);
        EditText server = sourceInput(form, "Servidor (https:// o http://)",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        EditText user = sourceInput(form, "Usuario", InputType.TYPE_CLASS_TEXT);
        EditText password = sourceInput(form, "Contraseña",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        AlertDialog dialog = new AlertDialog.Builder(getContext())
                .setTitle("Añadir Xtream Codes")
                .setView(form)
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Guardar", null)
                .create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (user.getText().toString().isBlank()) {
                user.setError("Introduce el usuario");
                user.requestFocus();
                return;
            }
            if (password.getText().toString().isBlank()) {
                password.setError("Introduce la contraseña");
                password.requestFocus();
                return;
            }
            try {
                sources.addXtream(name.getText().toString(), server.getText().toString(),
                        user.getText().toString(), password.getText().toString());
                dialog.dismiss();
                sourceOptions(SourceCatalog.Kind.CHANNELS);
            } catch (IllegalArgumentException failure) {
                server.setError("Introduce la URL del servidor Xtream");
                server.requestFocus();
            } catch (IllegalStateException failure) {
                Toast.makeText(getContext(), "No se pudieron guardar las credenciales", Toast.LENGTH_LONG).show();
            }
        }));
        dialog.show();
    }

    private EditText sourceInput(LinearLayout form, String hint, int inputType) {
        EditText field = new EditText(getContext());
        field.setHint(hint);
        field.setSingleLine(true);
        field.setInputType(inputType);
        form.addView(field);
        return field;
    }

    private void addSourceLink(SourceCatalog.Kind kind, String title) {
        boolean nas = kind == SourceCatalog.Kind.LIBRARY;
        LinearLayout form = theme.column();
        form.setPadding(theme.px(28), theme.px(16), theme.px(28), 0);
        EditText name = sourceInput(form, "Nombre (opcional)",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        EditText address = sourceInput(form, nas ? "smb://servidor/carpeta" : "https://",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        AlertDialog dialog = new AlertDialog.Builder(getContext())
                .setTitle(title)
                .setView(form)
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Guardar", null)
                .create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            try {
                if (!sources.addLink(kind, name.getText().toString(), address.getText().toString())) {
                    address.setError("Esta fuente ya está guardada");
                    address.requestFocus();
                    return;
                }
                dialog.dismiss();
                sourceOptions(kind);
            } catch (IllegalArgumentException failure) {
                address.setError(nas ? "Introduce una dirección smb:// con una carpeta"
                        : "Introduce una URL http:// o https:// válida");
                address.requestFocus();
            }
        }));
        dialog.show();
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
        row(title, current, RowControl.SUBMENU, () -> {
            beginOptions(title);
            int selected = 0;
            for (int i = 0; i < values.length; i++) {
                String value = values[i];
                boolean active = current.equals(value);
                if (active) selected = i;
                row(value, active ? "Seleccionado" : "", RowControl.TEXT, () -> {
                    preferences.edit().putString(key, value).apply();
                    backPanel();
                });
            }
            finishOptions(selected);
        });
    }

    private void launcherIcon() {
        String title = "Icono del launcher";
        LauncherIcon current = LauncherIcon.current(getContext());
        row(title, current.label, RowControl.SUBMENU, () -> {
            beginOptions(title);
            for (LauncherIcon icon : LauncherIcon.values()) {
                LinearLayout item = row(icon.label, icon == current ? "Seleccionado" : "", RowControl.TEXT, () -> {
                    try {
                        icon.select(getContext());
                        backPanel();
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
        beginOptions("¿Restablecer Inicio?");
        row("Cancelar", "", RowControl.TEXT, this::backPanel);
        row("Restablecer", "", RowControl.TEXT, () -> {
            preferences.edit().clear().apply();
            backPanel();
        });
        finishOptions(0);
    }

    private LinearLayout row(String title, String value, RowControl control, Runnable action) {
        int position = rows.size();
        LinearLayout row = new LinearLayout(getContext());
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setTag(title);
        row.setPadding(theme.px(23), 0, theme.px(23), 0);
        row.setBackground(theme.focus(Color.TRANSPARENT, Color.TRANSPARENT, 15, FOCUS));
        if (action != null) {
            theme.control(row, () -> {
                if (!expanded) {
                    open(section);
                    rows.get(position).requestFocus();
                } else if (control == RowControl.SUBMENU) {
                    enterPanel(row, position, action);
                } else {
                    action.run();
                }
            });
            row.setFocusable(expanded);
            rows.add(row);
            if (control == RowControl.SUBMENU) submenuRows.add(row);
        } else if (control == RowControl.READ_ONLY) {
            row.setId(View.generateViewId());
            row.setFocusable(expanded);
            rows.add(row);
        }
        row.setContentDescription(value.isEmpty() ? title : title + ", " + value);
        TextView label = theme.oneLine(title, 29, action == null && control != RowControl.READ_ONLY ? MUTED : TEXT, false);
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
            if (control == RowControl.SUBMENU) status.setCompoundDrawablesWithIntrinsicBounds(null, null,
                    TvArtwork.icon(CHEVRON, MUTED, theme.px(24)), null);
            row.addView(status);
        }
        options.addView(row, new LayoutParams(LayoutParams.MATCH_PARENT, theme.px(74)));
        View divider = new View(getContext());
        divider.setBackgroundColor(OUTLINE);
        LayoutParams dividerParams = new LayoutParams(LayoutParams.MATCH_PARENT, Math.max(1, theme.px(1)));
        dividerParams.setMargins(theme.px(23), 0, theme.px(23), theme.px(10));
        options.addView(divider, dividerParams);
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
