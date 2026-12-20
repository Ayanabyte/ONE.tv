package one.tv;

import android.content.SharedPreferences;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class TdtSelectionTest {
    @org.junit.Test public void runChecks() throws Exception { main(new String[0]); }
    public static void main(String[] args) {
        Channels.Channel first = new Channels.Channel(10, "test", "1", "La 1", 1, Channels.Service.TV);
        Channels.Channel mislabeled = new Channels.Channel(11, "test", "2", "Emisora", 2, Channels.Service.TV);
        Channels.Channel newService = new Channels.Channel(12, "test", "3", "La 2", 3, Channels.Service.TV);
        SharedPreferences store = preferences(new HashMap<>());
        TdtSelection selection = new TdtSelection(store);
        var draft = selection.review(List.of(first, mislabeled), Channels.Service.TV);
        check(!draft.get(0).selected && !selection.includes(first), "New services need approval");
        draft.get(0).selected = true;
        draft.get(1).selected = true;
        draft.get(1).service = Channels.Service.RADIO;
        check(!selection.includes(first) && selection.type(mislabeled) == Channels.Service.TV,
                "Changes to the draft should not affect the active list");
        selection.save(Channels.Service.TV, draft);

        TdtSelection reopened = new TdtSelection(store);
        check(reopened.includes(first) && reopened.includes(mislabeled) && !reopened.includes(newService),
                "Only approved services should be included");
        check(reopened.type(mislabeled) == Channels.Service.RADIO, "The manual service type should persist");
        var radio = reopened.review(List.of(first, mislabeled), Channels.Service.RADIO);
        check(radio.size() == 1 && radio.get(0).selected, "A reviewed channel moved to radio should stay selected");

        TdtSelection legacy = new TdtSelection(preferences(new HashMap<>(Map.of("hidden_services", Set.of("test:TV:11")))));
        check(legacy.includes(first) && !legacy.includes(mislabeled), "Existing selections should migrate");
        var candidates = reopened.transferCandidates(List.of(first, mislabeled, newService), Channels.Service.RADIO);
        check(candidates.size() == 2 && candidates.stream().noneMatch(c -> c.selected),
                "Radio transfer must show TV services without automatically selecting them");
        candidates.get(0).selected = true;
        check(reopened.type(first) == Channels.Service.TV, "Transfer draft must not change active category");
        reopened.transfer(Channels.Service.RADIO, candidates);
        check(reopened.type(first) == Channels.Service.RADIO && reopened.includes(first), "Selected TV must transfer into radio");
        check(reopened.type(newService) == Channels.Service.TV && !reopened.includes(newService), "Unmarked services must not change");
        check(reopened.type(mislabeled) == Channels.Service.RADIO && reopened.includes(mislabeled), "Existing radios must remain selected");
        var restore = reopened.transferCandidates(List.of(first, mislabeled), Channels.Service.TV);
        restore.get(0).selected = true;
        reopened.transfer(Channels.Service.TV, restore);
        check(reopened.type(first) == Channels.Service.TV && reopened.includes(first), "Reverse transfer must restore TV");
        check(reopened.type(mislabeled) == Channels.Service.RADIO && reopened.includes(mislabeled), "Reverse transfer must preserve other radios");
        var legacyCandidates = legacy.transferCandidates(List.of(first, mislabeled), Channels.Service.RADIO);
        legacyCandidates.get(1).selected = true;
        legacy.transfer(Channels.Service.RADIO, legacyCandidates);
        check(legacy.includes(first) && legacy.includes(mislabeled), "Selective transfer must preserve migrated approvals");
        System.out.println("TDT selection: OK");
    }

    private static SharedPreferences preferences(Map<String, Object> values) {
        return (SharedPreferences) Proxy.newProxyInstance(SharedPreferences.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getStringSet", "getBoolean" -> values.getOrDefault(args[0], args[1]);
                    case "contains" -> values.containsKey(args[0]);
                    case "edit" -> editor(values);
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    private static SharedPreferences.Editor editor(Map<String, Object> values) {
        return (SharedPreferences.Editor) Proxy.newProxyInstance(SharedPreferences.Editor.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.Editor.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "putStringSet", "putBoolean" -> {
                        values.put((String) args[0], args[1]);
                        yield proxy;
                    }
                    case "apply" -> null;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    private static void check(boolean condition, String reason) {
        if (!condition) throw new AssertionError(reason);
    }
}
