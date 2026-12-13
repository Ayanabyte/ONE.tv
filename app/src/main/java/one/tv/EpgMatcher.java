package one.tv;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.parsers.SAXParserFactory;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;
import org.xml.sax.helpers.DefaultHandler;

final class EpgMatcher {
    private static final Pattern SEPARATORS = Pattern.compile("[^\\p{L}\\p{N}]");

    interface OpenGuide { InputStream open() throws IOException; }
    record Guide(String name, OpenGuide open) {}
    record Match(String channel, String guide) {}
    record Result(List<Match> matches, int unavailable) {}

    static Result assign(List<String> channels, List<Guide> guides) {
        List<String> keys = new ArrayList<>();
        Set<String> missing = new HashSet<>();
        for (String channel : channels) {
            String key = key(channel);
            keys.add(key);
            if (!key.isEmpty()) missing.add(key);
        }
        Map<String, String> assigned = new HashMap<>();
        int unavailable = 0;
        for (Guide guide : guides) {
            if (missing.isEmpty() || Thread.currentThread().isInterrupted()) break;
            Set<String> matches;
            try (InputStream input = guide.open().open()) {
                matches = readMatches(input, missing);
            } catch (IOException | SecurityException failure) {
                unavailable++;
                continue;
            }
            for (String match : matches) assigned.put(match, guide.name());
            missing.removeAll(matches);
        }
        List<Match> matches = new ArrayList<>();
        for (int i = 0; i < channels.size(); i++) {
            matches.add(new Match(channels.get(i), assigned.get(keys.get(i))));
        }
        return new Result(matches, unavailable);
    }

    private static Set<String> readMatches(InputStream input, Set<String> requested) throws IOException {
        BufferedInputStream buffered = new BufferedInputStream(input);
        buffered.mark(2);
        boolean gzip = buffered.read() == 0x1f && buffered.read() == 0x8b;
        buffered.reset();
        try (InputStream xml = gzip ? new GZIPInputStream(buffered) : buffered) {
            XmlTv handler = new XmlTv(requested);
            var reader = SAXParserFactory.newInstance().newSAXParser().getXMLReader();
            reader.setContentHandler(handler);
            reader.setErrorHandler(handler);
            // XMLTV files may declare a DTD. Channel matching needs no external resources.
            reader.setEntityResolver((publicId, systemId) -> new InputSource(new StringReader("")));
            reader.parse(new InputSource(xml));
            return handler.matches();
        } catch (ParserConfigurationException | SAXException failure) {
            throw new IOException("Invalid XMLTV", failure);
        }
    }

    private static String key(String name) {
        if (name == null) return "";
        String normalized = Normalizer.normalize(name, Normalizer.Form.NFKD).toLowerCase(Locale.ROOT);
        return SEPARATORS.matcher(normalized).replaceAll("");
    }

    private static final class XmlTv extends DefaultHandler {
        private final Set<String> requested;
        private final Map<String, Set<String>> aliases = new HashMap<>();
        private final Set<String> withListings = new HashSet<>();
        private String id;
        private StringBuilder displayName;
        private boolean root;

        XmlTv(Set<String> requested) { this.requested = requested; }

        @Override public void startElement(String uri, String localName, String name, Attributes attributes)
                throws SAXException {
            if (Thread.currentThread().isInterrupted()) throw new SAXException("Interrupted");
            if (!root) {
                if (!"tv".equals(name)) throw new SAXException("Expected XMLTV root");
                root = true;
            }
            if ("channel".equals(name)) {
                id = attributes.getValue("id");
            } else if ("display-name".equals(name) && id != null) {
                displayName = new StringBuilder();
            } else if ("programme".equals(name)) {
                String channel = attributes.getValue("channel");
                if (channel != null) withListings.add(channel);
            }
        }

        @Override public void error(SAXParseException error) throws SAXException { throw error; }

        @Override public void fatalError(SAXParseException error) throws SAXException { throw error; }

        @Override public void characters(char[] text, int start, int length) {
            if (displayName != null) {
                int remaining = 512 - displayName.length();
                if (remaining > 0) displayName.append(text, start, Math.min(remaining, length));
            }
        }

        @Override public void endElement(String uri, String localName, String name) {
            if ("display-name".equals(name) && displayName != null) {
                String key = key(displayName.toString());
                if (requested.contains(key)) aliases.computeIfAbsent(id, unused -> new HashSet<>()).add(key);
                displayName = null;
            } else if ("channel".equals(name)) {
                id = null;
            }
        }

        Set<String> matches() {
            Map<String, String> candidates = new HashMap<>();
            Set<String> ambiguous = new HashSet<>();
            for (String channel : withListings) {
                String key = key(channel);
                if (requested.contains(key)) addCandidate(candidates, ambiguous, key, channel);
                for (String alias : aliases.getOrDefault(channel, Set.of())) {
                    addCandidate(candidates, ambiguous, alias, channel);
                }
            }
            candidates.keySet().removeAll(ambiguous);
            return candidates.keySet();
        }

        private void addCandidate(Map<String, String> candidates, Set<String> ambiguous, String key, String channel) {
            String previous = candidates.putIfAbsent(key, channel);
            if (previous != null && !previous.equals(channel)) ambiguous.add(key);
        }
    }
}
