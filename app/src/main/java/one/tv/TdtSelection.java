package one.tv;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class TdtSelection {
    static final class Choice {
        final Channels.Channel channel;
        Channels.Service service;
        boolean selected;

        Choice(Channels.Channel channel, Channels.Service service, boolean selected) {
            this.channel = channel;
            this.service = service;
            this.selected = selected;
        }
    }

    private static final String HIDDEN = "hidden_services";
    private static final String APPROVED = "approved_services";
    private static final String REVIEWED = "reviewed_types";
    private static final String LEGACY = "legacy_selection";
    private static final String AS_TV = "overrides_tv";
    private static final String AS_RADIO = "overrides_radio";
    private final SharedPreferences preferences;

    TdtSelection(Context context) {
        this(context.getSharedPreferences("tdt_selection", Context.MODE_PRIVATE));
    }

    TdtSelection(SharedPreferences preferences) {
        this.preferences = preferences;
    }

    Channels.Service type(Channels.Channel channel) {
        String key = key(channel);
        if (values(AS_RADIO).contains(key)) return Channels.Service.RADIO;
        if (values(AS_TV).contains(key)) return Channels.Service.TV;
        return channel.service;
    }

    boolean includes(Channels.Channel channel) {
        if (values(APPROVED).contains(key(channel))) return true;
        return !values(REVIEWED).contains(type(channel).name()) && hasLegacySelection()
                && !values(HIDDEN).contains(legacyKey(channel));
    }

    List<Choice> review(List<Channels.Channel> channels, Channels.Service service) {
        List<Choice> result = new ArrayList<>();
        Set<String> approved = values(APPROVED);
        for (Channels.Channel channel : channels) {
            if (type(channel) == service) result.add(new Choice(channel, service, approved.contains(key(channel))));
        }
        return result;
    }

    void save(Channels.Service reviewedType, List<Choice> choices) {
        Set<String> reviewed = new HashSet<>(values(REVIEWED));
        Set<String> approved = new HashSet<>(values(APPROVED));
        Set<String> hidden = new HashSet<>(values(HIDDEN));
        Set<String> tv = new HashSet<>(values(AS_TV));
        Set<String> radio = new HashSet<>(values(AS_RADIO));
        reviewed.add(reviewedType.name());
        for (Choice choice : choices) {
            String key = key(choice.channel);
            tv.remove(key);
            radio.remove(key);
            (choice.service == Channels.Service.TV ? tv : radio).add(key);
            if (choice.selected) {
                approved.add(key);
                hidden.remove(legacyKey(choice.channel));
            } else {
                approved.remove(key);
                hidden.add(legacyKey(choice.channel));
            }
        }
        preferences.edit().putBoolean(LEGACY, hasLegacySelection())
                .putStringSet(REVIEWED, reviewed).putStringSet(APPROVED, approved)
                .putStringSet(HIDDEN, hidden).putStringSet(AS_TV, tv).putStringSet(AS_RADIO, radio).apply();
    }

    private boolean hasLegacySelection() {
        return preferences.getBoolean(LEGACY, preferences.contains(HIDDEN) && !preferences.contains(REVIEWED));
    }

    private Set<String> values(String name) { return preferences.getStringSet(name, Set.of()); }

    private static String key(Channels.Channel channel) { return channel.input + ":" + channel.id; }

    private static String legacyKey(Channels.Channel channel) {
        return channel.input + ":" + channel.service.name() + ":" + channel.id;
    }
}
