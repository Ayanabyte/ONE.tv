package one.tv;

/** Pure UI state. BACK never finishes directly from playback. */
final class Navigation {
    enum Screen { HOME, CHANNELS, LIVE, SETTINGS }
    Screen screen=Screen.HOME;
    long lastBack=-1;
    private boolean returningFromPlayback;
    void show(Screen s) {
        returningFromPlayback = screen == Screen.LIVE && s == Screen.CHANNELS;
        screen = s;
        lastBack = -1;
    }
    void selected() { show(Screen.LIVE); }
    enum Back { SHOW_CHANNELS, SHOW_HOME, SHOW_LIVE, WARN_EXIT, EXIT }
    Back back(long now) {
        switch(screen) {
            case LIVE: show(Screen.CHANNELS); return Back.SHOW_CHANNELS;
            case CHANNELS:
                boolean exit = returningFromPlayback;
                show(Screen.HOME);
                return exit ? Back.EXIT : Back.SHOW_HOME;
            case SETTINGS: show(Screen.HOME); return Back.SHOW_HOME;
            default:
                if(lastBack>=0 && now-lastBack<=2000) { lastBack=-1; return Back.EXIT; }
                lastBack=now; return Back.WARN_EXIT;
        }
    }
}
