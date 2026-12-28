package one.tv;

/** Pure UI state. BACK never finishes directly from playback. */
final class Navigation {
    enum Screen { HOME, CHANNELS, LIVE, SETTINGS }
    Screen screen=Screen.CHANNELS;
    long lastBack=-1;
    void show(Screen s) {
        screen = s;
        lastBack = -1;
    }
    void selected() { show(Screen.LIVE); }
    enum Back { SHOW_CHANNELS, SHOW_HOME, SHOW_LIVE, WARN_EXIT, EXIT }
    Back back(long now) {
        switch(screen) {
            case LIVE: show(Screen.CHANNELS); return Back.SHOW_CHANNELS;
            case SETTINGS: show(Screen.CHANNELS); return Back.SHOW_CHANNELS;
            default:
                if(lastBack>=0 && now-lastBack<=2000) { lastBack=-1; return Back.EXIT; }
                lastBack=now; return Back.WARN_EXIT;
        }
    }
}
