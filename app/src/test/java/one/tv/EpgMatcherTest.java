package one.tv;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.GZIPOutputStream;

public final class EpgMatcherTest {
    @org.junit.Test public void runChecks() throws Exception { main(new String[0]); }
    public static void main(String[] args) throws Exception {
        List<String> services = List.of("La 1", "Radio Clásica", "Cuatro", "Sin guía");
        EpgMatcher.Guide first = xml("Primera", "<tv>"
                + channel("one.es", "La 1", true) + channel("two.es", "Radio Clásica", false) + "</tv>");
        EpgMatcher.Guide unavailable = new EpgMatcher.Guide("Caída", () -> {
            throw new IOException("Unavailable");
        });
        EpgMatcher.Guide third = xml("Tercera", "<!DOCTYPE tv SYSTEM 'file:///does-not-exist'><tv>"
                + channel("az", "LA 1", true) + channel("rcl.es", "Radio Clasica", true) + "</tv>");
        EpgMatcher.Guide fourth = gzipped("Cuarta",
                "<tv><programme channel='Cuatro'><title>Test</title></programme></tv>");

        EpgMatcher.Result result = EpgMatcher.assign(services, List.of(first, unavailable, third, fourth));
        check(result.unavailable() == 1, "The failed guide should be counted once");
        check("Primera".equals(result.matches().get(0).guide()), "The first match should win");
        check("Tercera".equals(result.matches().get(1).guide()), "A channel without listings should fall through");
        check("Cuarta".equals(result.matches().get(2).guide()), "A gzip file should match channel IDs");
        check(result.matches().get(3).guide() == null, "Unknown services should stay unmatched");

        EpgMatcher.Result reordered = EpgMatcher.assign(services, List.of(third, first));
        check("Tercera".equals(reordered.matches().get(0).guide()), "Reordering should change the winner");
        check(EpgMatcher.assign(List.of("La 1"), List.of(first, unavailable)).unavailable() == 0,
                "Lower priorities should not be opened once all services have a guide");

        EpgMatcher.Guide malformed = xml("Incorrecta", "<tv>" + channel("one.es", "La 1", true) + "</bad>");
        EpgMatcher.Result recovered = EpgMatcher.assign(List.of("La 1"), List.of(malformed, first));
        check("Primera".equals(recovered.matches().get(0).guide()), "A corrupt guide should not block fallback");
        System.out.println("EPG: OK");
    }

    private static String channel(String id, String label, boolean hasListings) {
        return "<channel id='" + id + "'><display-name>" + label + "</display-name></channel>"
                + (hasListings ? "<programme channel='" + id + "'><title>Test</title></programme>" : "");
    }

    private static EpgMatcher.Guide xml(String name, String content) {
        return new EpgMatcher.Guide(name, () -> new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8)));
    }

    private static EpgMatcher.Guide gzipped(String name, String content) throws IOException {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        try (GZIPOutputStream output = new GZIPOutputStream(data)) {
            output.write(content.getBytes(StandardCharsets.UTF_8));
        }
        byte[] bytes = data.toByteArray();
        return new EpgMatcher.Guide(name, () -> new ByteArrayInputStream(bytes));
    }

    private static void check(boolean condition, String reason) {
        if (!condition) throw new AssertionError(reason);
    }
}
