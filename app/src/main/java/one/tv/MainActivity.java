package one.tv;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.text.SpannableString;
import android.text.style.ForegroundColorSpan;
import android.media.AudioManager;
import android.media.tv.TvContract;
import android.media.tv.TvView;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ScrollView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ArrayAdapter;
import android.widget.TextView;
import android.widget.TextClock;
import android.widget.Toast;
import android.widget.VideoView;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

public final class MainActivity extends Activity {
    private static final String READ="android.permission.READ_TV_LISTINGS", TAG="OneTdt";
    private final Navigation nav=new Navigation();
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private final ExecutorService epgIo = Executors.newSingleThreadExecutor();
    private final HashSet<Integer> consumed=new HashSet<>();
    private List<Channels.Channel> terrestrial = List.of();
    private List<Channels.Channel> channels = List.of();
    private FrameLayout root,browserHost,overlay;
    private TvView tv;
    private NativeHbb hbb;
    private TextView hud;
    private int index=-1;
    private long generation;
    private boolean destroyed, loading, tuning;
    private String loadError="";
    private TvSettingsView settingsView;
    private SourceCatalog sourceCatalog;
    private TdtSelection tdtSelection;
    private ImageButton settingsButton;
    private boolean returningFromSettings;
    private Navigation.Screen settingsOrigin;
    private boolean preview;
    private boolean resumed, applicationOpened;
    private VideoView intro;
    private final Runnable introTimeout = this::finishIntro;
    private void demoChannels() {
        String[] names = {"La 1", "La 2", "Antena 3", "Cuatro", "Telecinco", "laSexta", "Clan", "24h",
                "Teledeporte", "TV3", "SX3", "Esport3", "DMAX", "Neox", "Nova", "Mega"};
        ArrayList<Channels.Channel> sample = new ArrayList<>();
        for (int i = 0; i < names.length; i++) {
            sample.add(new Channels.Channel(i + 1, "preview", String.valueOf(i + 1), names[i], 0, Channels.Service.TV));
        }
        sample.add(new Channels.Channel(100, "preview", "101", "Radio Nacional", 0, Channels.Service.RADIO));
        sample.add(new Channels.Channel(101, "preview", "102", "Radio Clásica", 0, Channels.Service.RADIO));
        updateChannels(sample);
    }
    private String libraryTab="";
    private android.content.SharedPreferences hp(){return getSharedPreferences("home_ui",MODE_PRIVATE);}
    private boolean flag(String k,boolean d){return hp().getBoolean(k,d);}
    private String pref(String k,String d){return hp().getString(k,d);}
    private String[] tabs(){return pref("tabs","TV,Música,Películas,Series").split(",");}
    private void library(String tab) {
        libraryTab = tab;
        nav.show(Navigation.Screen.HOME);
        render();
    }
    private final Runnable hideHud=()->{if(hud!=null)hud.setVisibility(View.GONE);};

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        Catalog.worker.execute(() -> Catalog.open(this).refresh());
        sourceCatalog = new SourceCatalog(this);
        tdtSelection = new TdtSelection(this);
        preview = getPackageName().endsWith(".preview");
        if (!preview) TvUpdates.startup(this);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        immersive();
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        root.setFocusableInTouchMode(true);
        setContentView(root);
    }

    private void startIntro() {
        intro = new VideoView(this);
        intro.setAudioFocusRequest(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT);
        intro.setFocusable(false);
        intro.setOnCompletionListener(player -> finishIntro());
        intro.setOnErrorListener((player, what, extra) -> {
            Log.w(TAG, "Intro playback failed: " + what + "/" + extra);
            finishIntro();
            return true;
        });
        root.addView(intro, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        intro.setVideoURI(Uri.parse("android.resource://" + getPackageName() + "/" + R.raw.one_intro));
        if (intro != null) resumeIntro();
    }

    private void resumeIntro() {
        main.postDelayed(introTimeout, 15_000);
        intro.start();
    }

    private void releaseIntro() {
        main.removeCallbacks(introTimeout);
        if (intro == null) return;
        VideoView video = intro;
        intro = null;
        video.setOnCompletionListener(null);
        video.setOnErrorListener(null);
        video.stopPlayback();
        root.removeView(video);
    }

    private void finishIntro() {
        if (intro == null) return;
        releaseIntro();
        if (resumed) openApplication();
    }

    private void openApplication() {
        if (applicationOpened) return;
        applicationOpened = true;
        if (preview) {
            demoChannels();
        } else {
            tv = new TvView(this);
            tv.setFocusable(false);
            tv.setFocusableInTouchMode(false);
            root.addView(tv, new FrameLayout.LayoutParams(-1, -1));
        }
        browserHost = new FrameLayout(this);
        browserHost.setBackgroundColor(Color.TRANSPARENT);
        root.addView(browserHost, new FrameLayout.LayoutParams(-1, -1));
        if (!preview) hbb = new NativeHbb(this, browserHost);
        hud = label("", 20);
        hud.setPadding(dp(24), dp(12), dp(24), dp(12));
        hud.setBackgroundColor(0xDD141A20);
        root.addView(hud, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        hud.setVisibility(View.GONE);
        overlay = new FrameLayout(this);
        root.addView(overlay, new FrameLayout.LayoutParams(-1, -1));

        String start = pref("startup", "Inicio");
        if ("TV".equals(start) && flag("tab.TV", true)) {
            nav.show(Navigation.Screen.CHANNELS);
        } else if (!"Inicio".equals(start) && flag("tab." + start, true)) {
            libraryTab = start;
        }
        render();
        if (!preview) {
            if (checkSelfPermission(READ) == PackageManager.PERMISSION_GRANTED) load();
            else requestPermissions(new String[]{READ}, 31);
        }
        Log.i(TAG, "UI ready; pid=" + android.os.Process.myPid());
    }
    @Override public void onWindowFocusChanged(boolean focused){super.onWindowFocusChanged(focused);if(focused)immersive();}
    private void immersive(){getWindow().getDecorView().setSystemUiVisibility(5894);}
    @Override public void onRequestPermissionsResult(int r,String[] p,int[] grants){super.onRequestPermissionsResult(r,p,grants);if(r==31){if(checkSelfPermission(READ)==PackageManager.PERMISSION_GRANTED)load();else{loadError="Permiso de acceso a canales no concedido.";refreshTerrestrialSettings();render();}}}
    private void load() {
        if (preview) {
            demoChannels();
            refreshTerrestrialSettings();
            render();
            return;
        }
        if (loading || destroyed) return;
        if (checkSelfPermission(READ) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{READ}, 31);
            return;
        }
        loading = true;
        loadError = "";
        refreshTerrestrialSettings();
        render();
        io.execute(() -> {
            List<Channels.Channel> data;
            String error;
            try {
                data = Channels.load(this);
                error = "";
            } catch (RuntimeException failure) {
                data = null;
                error = "No se pudo leer TDT";
                Log.e(TAG, "TDT query failed", failure);
            }
            List<Channels.Channel> result = data;
            String message = error;
            main.post(() -> {
                if (destroyed) return;
                if (result != null) updateChannels(result);
                loading = false;
                loadError = message;
                refreshTerrestrialSettings();
                Log.i(TAG, "TV channels=" + channels.size());
                if (nav.screen != Navigation.Screen.LIVE) render();
            });
        });
    }

    private void updateChannels(List<Channels.Channel> result) {
        long previous = index >= 0 && index < channels.size() ? channels.get(index).id : -1;
        terrestrial = result;
        channels = new ArrayList<>();
        index = -1;
        for (Channels.Channel channel : result) {
            if (tdtSelection.type(channel) != Channels.Service.TV || !tdtSelection.includes(channel)) continue;
            if (channel.id == previous) index = channels.size();
            channels.add(channel);
        }
    }

    private void refreshTerrestrialSettings() {
        if (settingsView != null) settingsView.updateTerrestrial(terrestrial, loading, loadError);
    }

    private int sessionId(){try{Object v=tv.getClass().getMethod("getSessionId").invoke(tv);return v instanceof Number?((Number)v).intValue():-1;}catch(Exception e){return -1;}}
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private TextView label(String t,float size){
        TextView v=new TextView(this);
        v.setText(t);v.setTextColor(Color.WHITE);
        float width=getResources().getDisplayMetrics().widthPixels;
        float height=getResources().getDisplayMetrics().heightPixels;
        float scale=Math.max(preview?0.25f:0.75f,Math.min(1.25f,Math.min(width/1920f,height/1080f)));
        v.setTextSize(TypedValue.COMPLEX_UNIT_PX,
                Math.round(size*scale*Float.parseFloat(pref("scale","100 %").split(" ")[0])/100f));
        v.setIncludeFontPadding(false);
        return v;
    }

    private TvTheme design() {
        float textScale = switch (pref("scale", "100 %")) {
            case "80 %" -> .8f;
            case "90 %" -> .9f;
            case "110 %" -> 1.1f;
            case "120 %" -> 1.2f;
            default -> 1f;
        };
        return new TvTheme(this, "Blanco".equals(pref("accent", "Celeste")) ? Color.WHITE : TvTheme.CYAN, textScale);
    }

    private View navItem(TvTheme theme, String title, boolean active, Runnable action) {
        FrameLayout item = new FrameLayout(this);
        String indicator = pref("indicator", "Línea");
        int normal = active && "Fondo".equals(indicator) ? TvTheme.FOCUS : Color.TRANSPARENT;
        int color = active ? ("Texto".equals(indicator) ? theme.accent : TvTheme.TEXT) : TvTheme.MUTED;
        TextView text = theme.oneLine(title, "Normal".equals(pref("menuSize", "Compacto")) ? 32 : 29, color, true);
        text.setDuplicateParentStateEnabled(true);
        text.setTextColor(theme.selectedText(color));
        text.setGravity(Gravity.CENTER);
        text.setPadding(theme.px(18), 0, theme.px(18), 0);
        item.addView(text, new FrameLayout.LayoutParams(-2, -1));
        if (active && "Línea".equals(indicator)) {
            View underline = new View(this);
            underline.setBackground(theme.shape(theme.accent, 3, Color.TRANSPARENT, 0));
            FrameLayout.LayoutParams line = new FrameLayout.LayoutParams(
                    theme.px(29), theme.px(4), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            line.bottomMargin = theme.px(4);
            item.addView(underline, line);
        }
        item.setBackground(theme.focus(normal, Color.TRANSPARENT, 12, TvTheme.FOCUS));
        item.setContentDescription(title);
        item.setSelected(active);
        theme.control(item, action);
        if (active && !libraryTab.isEmpty()) item.requestFocus();
        return item;
    }

    private ImageButton iconButton(TvTheme theme, TvArtwork.Icon icon, String name, Runnable action) {
        ImageButton button = new ImageButton(this);
        button.setImageDrawable(TvArtwork.icon(icon, TvTheme.TEXT, theme.px(32)));
        button.setContentDescription(name);
        button.setBackground(theme.focus(Color.TRANSPARENT, Color.TRANSPARENT, 15, TvTheme.FOCUS));
        theme.control(button, action);
        return button;
    }

    private View header(TvTheme theme) {
        FrameLayout bar = new FrameLayout(this);
        boolean centered = "Centrado".equals(pref("alignment", "Centrado"));
        boolean showLogo = flag("logo", true);
        if (showLogo) {
            SpannableString brand = new SpannableString("One.tv");
            brand.setSpan(new ForegroundColorSpan(theme.accent), 3, 4, 0);
            TextView logo = theme.text("", 37, TvTheme.TEXT, true);
            logo.setText(brand);
            bar.addView(logo, new FrameLayout.LayoutParams(-2, -2, Gravity.LEFT | Gravity.CENTER_VERTICAL));
        }

        LinearLayout items = new LinearLayout(this);
        items.addView(navItem(theme, "Inicio", nav.screen == Navigation.Screen.HOME && libraryTab.isEmpty(),
                () -> screen(Navigation.Screen.HOME)), new LinearLayout.LayoutParams(-2, -1));
        for (String tab : tabs()) {
            if (!flag("tab." + tab, true)) continue;
            boolean television = "TV".equals(tab);
            boolean active = television ? nav.screen == Navigation.Screen.CHANNELS : tab.equals(libraryTab);
            items.addView(navItem(theme, tab, active,
                    () -> { if (television) screen(Navigation.Screen.CHANNELS); else library(tab); }),
                    new LinearLayout.LayoutParams(-2, -1));
        }
        FrameLayout.LayoutParams navLayout = new FrameLayout.LayoutParams(-2, theme.px(67),
                (centered ? Gravity.CENTER_HORIZONTAL : Gravity.LEFT) | Gravity.CENTER_VERTICAL);
        if (!centered && showLogo) navLayout.leftMargin = theme.px(165);
        bar.addView(items, navLayout);

        LinearLayout controls = new LinearLayout(this);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        if (flag("clock", false)) {
            TextClock clock = new TextClock(this);
            clock.setFormat12Hour("HH:mm");
            clock.setFormat24Hour("HH:mm");
            clock.setTextSize(TypedValue.COMPLEX_UNIT_PX, theme.px(36));
            clock.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
            clock.setTextColor(TvTheme.TEXT);
            clock.setIncludeFontPadding(false);
            LinearLayout.LayoutParams clockLayout = new LinearLayout.LayoutParams(-2, -2);
            clockLayout.rightMargin = theme.px(12);
            controls.addView(clock, clockLayout);
        }
        ImageButton search = iconButton(theme, TvArtwork.Icon.SEARCH, "Buscar", () -> {});
        controls.addView(search, new LinearLayout.LayoutParams(theme.px(61), theme.px(61)));
        ImageButton settings = iconButton(theme, TvArtwork.Icon.GEAR, "Ajustes", this::openSettings);
        controls.addView(settings, new LinearLayout.LayoutParams(theme.px(61), theme.px(61)));
        bar.addView(controls, new FrameLayout.LayoutParams(-2, -2, Gravity.RIGHT | Gravity.CENTER_VERTICAL));
        settingsButton = settings;
        return bar;
    }

    private View channelRow(TvTheme theme, LinearLayout body) {
        if (!flag("channels", true) || channels.isEmpty()) return null;
        body.addView(theme.text("Canales", 37, TvTheme.TEXT, true));
        theme.gap(body, 19);
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setFocusable(false);
        LinearLayout cards = new LinearLayout(this);
        scroll.addView(cards);
        int width = switch (pref("cards", "Mediano")) {
            case "Pequeño" -> 220;
            case "Grande" -> 340;
            default -> 275;
        };
        View first = null;
        for (int i = 0; i < Math.min(channels.size(), 24); i++) {
            Channels.Channel channel = channels.get(i);
            int position = i;
            LinearLayout card = theme.column();
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setPadding(theme.px(22), 0, theme.px(22), 0);
            card.setBackground(theme.focus(TvTheme.SURFACE, TvTheme.OUTLINE, 18, TvTheme.FOCUS));
            theme.control(card, () -> select(position));
            card.setContentDescription(channel.label());
            if (!channel.number.isEmpty()) {
                card.addView(theme.oneLine(channel.number, 22, theme.accent, false));
                theme.gap(card, 7);
            }
            card.addView(theme.oneLine(channel.name, 31, TvTheme.TEXT, true));
            LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(theme.px(width), theme.px(132));
            if (i > 0) layout.leftMargin = theme.px(18);
            cards.addView(card, layout);
            if (first == null) first = card;
        }
        body.addView(scroll, new LinearLayout.LayoutParams(-1, -2));
        return first;
    }

    private View featured(TvTheme theme, LinearLayout body) {
        boolean resume = index >= 0 && index < channels.size() && flag("continue", true);
        String action = resume ? "Continuar viendo" : "Ver TV";
        TextView button = theme.button(action, () -> {
            if (resume) select(index); else screen(Navigation.Screen.CHANNELS);
        });
        String banner = pref("banner", "Compacto");
        if (!flag("featured", true) || "Sin banner".equals(banner)) {
            body.addView(button, new LinearLayout.LayoutParams(-2, theme.px(70)));
            return button;
        }

        FrameLayout hero = new FrameLayout(this);
        hero.setBackground(TvArtwork.hero(theme.accent));
        LinearLayout content = theme.column();
        content.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = theme.oneLine(resume ? channels.get(index).name : "TV en directo", 77, TvTheme.TEXT, true);
        content.addView(title);
        theme.gap(content, 32);
        button.setTextColor(TvTheme.BACKGROUND);
        button.setBackground(theme.focus(theme.accent, Color.TRANSPARENT, 15, 0xffc7ebff));
        button.setCompoundDrawablePadding(theme.px(13));
        button.setCompoundDrawablesWithIntrinsicBounds(
                TvArtwork.icon(TvArtwork.Icon.PLAY, TvTheme.BACKGROUND, theme.px(24)), null, null, null);
        content.addView(button, new LinearLayout.LayoutParams(-2, theme.px(70)));
        FrameLayout.LayoutParams contentLayout = new FrameLayout.LayoutParams(theme.px(820), -1);
        contentLayout.leftMargin = theme.px(56);
        hero.addView(content, contentLayout);
        body.addView(hero, new LinearLayout.LayoutParams(-1, theme.px("Grande".equals(banner) ? 472 : 406)));
        return button;
    }

    private void home(TvTheme theme, LinearLayout page) {
        if (!libraryTab.isEmpty()) {
            theme.gap(page, 19);
            page.addView(theme.text(libraryTab, 61, TvTheme.TEXT, true));
            theme.gap(page, 21);
            TextView open = theme.button("Música".equals(libraryTab) ? "Radio IPTV" : "Abrir vídeo local",
                    () -> StreamActivity.open(this, libraryTab));
            page.addView(open, new LinearLayout.LayoutParams(-2, theme.px(68)));
            open.requestFocus();
            return;
        }
        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setFocusable(false);
        LinearLayout body = theme.column();
        body.setPadding(0, 0, 0, theme.px(24));
        scroll.addView(body);
        page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        boolean channelsFirst = "Canales primero".equals(pref("rowOrder", "Destacado primero"));
        View firstChannel = channelsFirst ? channelRow(theme, body) : null;
        if (firstChannel != null) theme.gap(body, 34);
        View action = featured(theme, body);
        if (!channelsFirst && flag("channels", true) && !channels.isEmpty()) {
            theme.gap(body, 34);
            channelRow(theme, body);
        }
        if (!returningFromSettings) (firstChannel == null ? action : firstChannel).requestFocus();
    }

    private void channelList(TvTheme theme, LinearLayout page) {
        LinearLayout heading = new LinearLayout(this);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        heading.addView(theme.text("TV en directo", 56, TvTheme.TEXT, true), new LinearLayout.LayoutParams(0,-2,1));
        heading.addView(theme.button("IPTV", () -> StreamActivity.open(this,"TV")), new LinearLayout.LayoutParams(-2,theme.px(68)));
        page.addView(heading, new LinearLayout.LayoutParams(-1,-2));
        theme.gap(page, 21);
        if (channels.isEmpty()) {
            boolean hasTerrestrialTv = terrestrial.stream().anyMatch(channel -> tdtSelection.type(channel) == Channels.Service.TV);
            String status;
            if (loading) status = "Cargando canales…";
            else if (!loadError.isEmpty()) status = loadError;
            else if (hasTerrestrialTv) status = "Activa los canales en Ajustes → Fuentes → Canales → TDT.";
            else status = "Todavía no hay canales TDT sintonizados en el televisor.";
            page.addView(theme.text(status, 30, TvTheme.MUTED, false));
            if (!loading) {
                theme.gap(page, 24);
                TextView retry = theme.button("Actualizar canales", this::load);
                page.addView(retry, new LinearLayout.LayoutParams(-2, theme.px(68)));
                retry.requestFocus();
            }
            return;
        }

        ListView list = new ListView(this);
        list.setChoiceMode(ListView.CHOICE_MODE_SINGLE);
        list.setDivider(new ColorDrawable(TvTheme.OUTLINE));
        list.setDividerHeight(Math.max(1, theme.px(1)));
        list.setSelector(theme.shape(TvTheme.FOCUS, 14, theme.accent, 3));
        ArrayList<String> names = new ArrayList<>();
        for (Channels.Channel channel : channels) names.add(channel.label());
        list.setAdapter(new ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, names) {
            @Override public View getView(int position, View recycled, ViewGroup parent) {
                TextView row = recycled instanceof TextView ? (TextView) recycled
                        : theme.oneLine("", 30, TvTheme.TEXT, false);
                row.setText(getItem(position));
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(theme.px(24), 0, theme.px(24), 0);
                row.setMinHeight(theme.px(72));
                return row;
            }
        });
        page.addView(list, new LinearLayout.LayoutParams(theme.px(960), 0, 1));
        list.setOnItemClickListener((parent, view, position, id) -> select(position));
        list.requestFocus();
        list.setSelection(Math.max(0, index));
    }

    private void screen(Navigation.Screen target) {
        libraryTab = "";
        nav.show(target);
        render();
    }

    private void openSettings() {
        settingsOrigin = nav.screen;
        nav.show(Navigation.Screen.SETTINGS);
        render();
    }

    private void closeSettings() {
        returningFromSettings = true;
        nav.show(settingsOrigin);
        render();
        returningFromSettings = false;
    }

    private void assignGuide(SourceCatalog.Kind kind, Consumer<EpgMatcher.Result> finish) {
        Channels.Service service = kind == SourceCatalog.Kind.EPG_RADIO
                ? Channels.Service.RADIO : Channels.Service.TV;
        List<String> names = new ArrayList<>();
        for (Channels.Channel channel : terrestrial) {
            if (tdtSelection.type(channel) == service && tdtSelection.includes(channel)) names.add(channel.name);
        }
        List<EpgMatcher.Guide> guides = new ArrayList<>();
        for (SourceCatalog.Entry entry : sourceCatalog.list(kind)) {
            guides.add(new EpgMatcher.Guide(entry.name(), () -> sourceCatalog.openGuide(entry)));
        }
        epgIo.execute(() -> {
            EpgMatcher.Result result = EpgMatcher.assign(names, guides);
            main.post(() -> {
                if (!destroyed) finish.accept(result);
            });
        });
    }

    private void pickSourceDocument(SourceCatalog.Kind kind) {
        try {
            startActivityForResult(kind.picker(), kind.requestCode);
        } catch (ActivityNotFoundException failure) {
            Toast.makeText(this, "El selector de archivos no está disponible en este dispositivo",
                    Toast.LENGTH_LONG).show();
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        SourceCatalog.Kind kind = SourceCatalog.Kind.forRequest(requestCode);
        if (kind == null || resultCode != RESULT_OK || data == null || data.getData() == null) return;
        try {
            if (!sourceCatalog.addDocument(kind, data.getData())) {
                Toast.makeText(this, "Esta fuente ya está guardada", Toast.LENGTH_SHORT).show();
                return;
            }
            if (settingsView != null) settingsView.refreshSources(kind);
        } catch (IllegalArgumentException | SecurityException failure) {
            Toast.makeText(this, "No se pudo guardar el acceso a la fuente", Toast.LENGTH_LONG).show();
        }
    }

    private void render() {
        if (nav.screen == Navigation.Screen.SETTINGS && settingsView != null) return;
        overlay.removeAllViews();
        settingsView = null;
        boolean live = nav.screen == Navigation.Screen.LIVE;
        if (hbb != null) hbb.menu(!live);
        if (!live) stopPlayback();
        overlay.setVisibility(live ? View.GONE : View.VISIBLE);
        if (live) {
            root.requestFocus();
            return;
        }
        hud.setVisibility(View.GONE);
        overlay.setBackgroundColor(TvTheme.BACKGROUND);
        if (nav.screen == Navigation.Screen.SETTINGS) {
            settingsView = new TvSettingsView(this, hp(), this::closeSettings, this::load,
                    sourceCatalog, this::pickSourceDocument, tdtSelection,
                    () -> updateChannels(terrestrial), this::assignGuide);
            overlay.addView(settingsView, new FrameLayout.LayoutParams(-1, -1));
            refreshTerrestrialSettings();
            return;
        }

        TvTheme theme = design();
        LinearLayout page = theme.column();
        page.setPadding(theme.px(74), 0, theme.px(74), theme.px(20));
        overlay.addView(page, new FrameLayout.LayoutParams(-1, -1));
        page.addView(header(theme), new LinearLayout.LayoutParams(-1, theme.px(132)));
        if (nav.screen == Navigation.Screen.HOME) home(theme, page); else channelList(theme, page);
        if (returningFromSettings) settingsButton.requestFocus();
    }
    private void select(int next){if(channels.isEmpty())return;if(preview){index=Math.floorMod(next,channels.size());Toast.makeText(this,channels.get(index).label()+" · Canal de ejemplo",Toast.LENGTH_SHORT).show();screen(Navigation.Screen.HOME);return;}int i=Math.floorMod(next,channels.size());boolean same=index==i&&tuning;nav.selected();render();if(same){show(channels.get(index).label(),true);return;}index=i;Channels.Channel c=channels.get(i);long token=++generation;tuning=true;hbb.channel(c.id,c.serviceId,c.name);show("Sintonizando "+c.label(),false);
        tv.setCallback(new TvView.TvInputCallback(){private boolean current(String input){return !destroyed&&generation==token&&c.input.equals(input);}
            @Override public void onVideoAvailable(String input){if(!current(input))return;hbb.video(true,sessionId());show(c.label(),true);Log.i(TAG,"video ready channel="+c.id);}
            @Override public void onVideoUnavailable(String input,int reason){if(!current(input))return;hbb.video(false,-1);Log.d(TAG,"video unavailable reason="+reason);}
            @Override public void onConnectionFailed(String input){if(current(input)){hbb.video(false,-1);show("No se pudo conectar al sintonizador",false);}}
            @Override public void onDisconnected(String input){if(current(input)){hbb.video(false,-1);show("Sintonizador desconectado",false);}}
        });
        try{tv.tune(c.input,TvContract.buildChannelUri(c.id));tv.setStreamVolume(1f);getPreferences(MODE_PRIVATE).edit().putLong("lastChannel",c.id).apply();Log.i(TAG,"tune channel="+c.id+" generation="+token);}catch(RuntimeException e){Log.e(TAG,"Tune failed",e);stopPlayback();show("Error de sintonización",false);}
    }

    private void stopPlayback() {
        if (!tuning) return;
        tuning = false;
        generation++;
        main.removeCallbacks(hideHud);
        tv.setCallback(null);
        hbb.video(false, -1);
        try {
            tv.setStreamVolume(0f);
        } catch (RuntimeException failure) {
            Log.w(TAG, "Could not mute TV session", failure);
        }
        try {
            tv.reset();
            Log.i(TAG, "TV session released");
        } catch (RuntimeException failure) {
            Log.w(TAG, "Could not reset TV session", failure);
        }
    }

    private void show(String t,boolean temp){if(nav.screen!=Navigation.Screen.LIVE)return;main.removeCallbacks(hideHud);hud.setText(t);hud.setVisibility(View.VISIBLE);if(temp)main.postDelayed(hideHud,3000);}
    private void back() {
        if (intro != null) {
            finishIntro();
            return;
        }
        if (settingsView != null) {
            if (!settingsView.backPanel()) closeSettings();
            return;
        }
        if (nav.screen == Navigation.Screen.HOME && !libraryTab.isEmpty()) {
            libraryTab = "";
            render();
            return;
        }
        if (nav.screen == Navigation.Screen.LIVE && hbb.interactive() && !hbb.atresBroadcast()
                && hbb.key(KeyEvent.KEYCODE_BACK)) return;
        switch (nav.back(SystemClock.elapsedRealtime())) {
            case WARN_EXIT:
                Toast.makeText(this, "Pulsa atrás de nuevo para salir", Toast.LENGTH_SHORT).show();
                break;
            case EXIT:
                finish();
                break;
            default:
                render();
        }
    }
    @Override public void onBackPressed(){back();}
    @Override public boolean dispatchKeyEvent(KeyEvent e){int code=e.getKeyCode();if(e.getAction()==KeyEvent.ACTION_DOWN)Log.i(TAG,"keycode="+code);if(e.getAction()==KeyEvent.ACTION_UP&&consumed.remove(code))return true;if(nav.screen==Navigation.Screen.LIVE&&code==KeyEvent.KEYCODE_PROG_BLUE){
            if(e.getAction()==KeyEvent.ACTION_DOWN){
                if(consumed.contains(code))return true;
                if(e.getRepeatCount()==0&&hbb.blue()){consumed.add(code);return true;}
            }
            return tv.dispatchKeyEvent(e);
        }
        if(e.getAction()!=KeyEvent.ACTION_DOWN)return super.dispatchKeyEvent(e);
        if(code==KeyEvent.KEYCODE_BACK){if(e.getRepeatCount()==0)back();
            else if(nav.screen==Navigation.Screen.LIVE&&e.getEventTime()-e.getDownTime()>=1000)
                screen(Navigation.Screen.CHANNELS);
            consumed.add(code);return true;}
        if (settingsView != null && e.getRepeatCount() == 0) {
            boolean handled = code == KeyEvent.KEYCODE_DPAD_LEFT && settingsView.backPanel()
                    || code == KeyEvent.KEYCODE_DPAD_RIGHT && settingsView.openFocusedPanel();
            if (handled) {
                consumed.add(code);
                return true;
            }
        }
        if(nav.screen!=Navigation.Screen.LIVE)return super.dispatchKeyEvent(e);
        if(code==KeyEvent.KEYCODE_CHANNEL_UP||code==KeyEvent.KEYCODE_CHANNEL_DOWN){select(index+(code==KeyEvent.KEYCODE_CHANNEL_UP?1:-1));consumed.add(code);return true;}
        if(hbb.key(code)){consumed.add(code);return true;}
        if(code>=183&&code<=185)return super.dispatchKeyEvent(e);
        if(code==KeyEvent.KEYCODE_DPAD_LEFT&&!hbb.interactive()){screen(Navigation.Screen.CHANNELS);consumed.add(code);return true;}
        if(code==KeyEvent.KEYCODE_DPAD_CENTER&&hbb.onHook()){hbb.blue();consumed.add(code);return true;}
        if(code==KeyEvent.KEYCODE_DPAD_CENTER||code==KeyEvent.KEYCODE_ENTER){if(index>=0)show(channels.get(index).label(),true);consumed.add(code);return true;}
        return super.dispatchKeyEvent(e);
    }
    @Override protected void onPause() {
        super.onPause();
        resumed = false;
        if (intro != null) {
            main.removeCallbacks(introTimeout);
            intro.pause();
        }
        if (hbb != null) hbb.menu(true);
        stopPlayback();
    }

    @Override protected void onStop() {
        super.onStop();
        releaseIntro();
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        if (intro != null) {
            resumeIntro();
        } else if (!applicationOpened) {
            var launchPreferences = getSharedPreferences("app_launch", MODE_PRIVATE);
            if (launchPreferences.getBoolean("intro_started", false)) {
                openApplication();
            } else {
                // Remember the first launch even if the viewer skips the clip or leaves the app.
                launchPreferences.edit().putBoolean("intro_started", true).apply();
                startIntro();
            }
        }
        if (nav.screen == Navigation.Screen.LIVE && index >= 0 && !tuning) select(index);
    }

    @Override protected void onDestroy() {
        destroyed = true;
        generation++;
        releaseIntro();
        main.removeCallbacksAndMessages(null);
        io.shutdownNow();
        epgIo.shutdownNow();
        stopPlayback();
        if (hbb != null) hbb.close();
        super.onDestroy();
    }
}
