package one.tv;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.HashSet;
import java.util.Set;

final class TdtSelection {
    private static final String HIDDEN = "hidden_services";
    private final SharedPreferences preferences;
    private final Set<String> hidden;

    TdtSelection(Context context) {
        preferences = context.getSharedPreferences("tdt_selection", Context.MODE_PRIVATE);
        hidden = new HashSet<>(preferences.getStringSet(HIDDEN, Set.of()));
    }

    boolean includes(Channels.Channel channel) {
        return !hidden.contains(key(channel));
    }

    void toggle(Channels.Channel channel) {
        String key = key(channel);
        if (!hidden.remove(key)) hidden.add(key);
        preferences.edit().putStringSet(HIDDEN, new HashSet<>(hidden)).apply();
    }

    private String key(Channels.Channel channel) {
        return channel.input + ":" + channel.service.name() + ":" + channel.id;
    }
}
