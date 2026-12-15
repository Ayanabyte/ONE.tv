package one.tv;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;

final class SourceCatalog {
    enum Kind {
        CHANNELS("Canales", 71),
        RADIO("Radio", 72),
        EPG("EPG de TV", 73),
        LIBRARY("Biblioteca local", 74),
        EPG_RADIO("EPG de radio", 75);

        final String title;
        final int requestCode;

        Kind(String title, int requestCode) {
            this.title = title;
            this.requestCode = requestCode;
        }

        static Kind forRequest(int requestCode) {
            for (Kind kind : values()) if (kind.requestCode == requestCode) return kind;
            return null;
        }

        boolean isGuide() { return this == EPG || this == EPG_RADIO; }

        Intent picker() {
            if (this == LIBRARY) return new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            return new Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("*/*");
        }
    }

    record Entry(String name, String address, String login) {
        Entry(String name, String address) { this(name, address, ""); }
        boolean isDocument() { return address.startsWith("content:"); }
        boolean isXtream() { return !login.isEmpty(); }
    }

    private static final String XTREAM_KEY = "one.tv.xtream.credentials";

    private final ContentResolver resolver;
    private final SharedPreferences preferences;

    SourceCatalog(Context context) {
        resolver = context.getContentResolver();
        preferences = context.getSharedPreferences("source_catalog", Context.MODE_PRIVATE);
    }

    List<Entry> list(Kind kind) {
        List<Entry> entries = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(preferences.getString(kind.name(), "[]"));
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.getJSONObject(i);
                entries.add(new Entry(item.getString("name"), item.getString("address"), item.optString("login", "")));
            }
        } catch (JSONException failure) {
            throw new IllegalStateException("Could not read the saved sources", failure);
        }
        return entries;
    }

    void moveGuide(Kind kind, Entry entry, int direction) {
        List<Entry> entries = list(kind);
        int index = entries.indexOf(entry);
        int target = index + direction;
        if (!kind.isGuide() || index < 0 || target < 0 || target >= entries.size()) return;
        Collections.swap(entries, index, target);
        save(kind, entries);
    }

    InputStream openGuide(Entry entry) throws IOException {
        if (entry.isDocument()) {
            InputStream input = resolver.openInputStream(Uri.parse(entry.address()));
            if (input == null) throw new IOException("Guide unavailable");
            return input;
        }
        HttpURLConnection connection = (HttpURLConnection) new URL(entry.address()).openConnection();
        connection.setConnectTimeout(8_000);
        connection.setReadTimeout(12_000);
        try {
            return new FilterInputStream(connection.getInputStream()) {
                @Override public void close() throws IOException {
                    try { super.close(); } finally { connection.disconnect(); }
                }
            };
        } catch (IOException | RuntimeException error) {
            connection.disconnect();
            throw error;
        }
    }

    boolean addLink(Kind kind, String title, String address) {
        try {
            URI uri = new URI(address.trim());
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            boolean valid = kind == Kind.LIBRARY
                    ? scheme.equals("smb") && uri.getPath() != null && uri.getPath().length() > 1
                    : scheme.equals("http") || scheme.equals("https");
            if (!valid || uri.getHost() == null) throw new IllegalArgumentException();
            String name = title.trim();
            return add(kind, new Entry(name.isEmpty() ? uri.getHost() : name, uri.toString()));
        } catch (URISyntaxException failure) {
            throw new IllegalArgumentException(failure);
        }
    }

    void addXtream(String name, String server, String username, String password) {
        URI endpoint;
        try {
            endpoint = new URI(server.trim());
        } catch (URISyntaxException failure) {
            throw new IllegalArgumentException(failure);
        }
        if (endpoint.getHost() == null || endpoint.getRawUserInfo() != null
                || endpoint.getRawQuery() != null || endpoint.getRawFragment() != null
                || !("http".equalsIgnoreCase(endpoint.getScheme()) || "https".equalsIgnoreCase(endpoint.getScheme()))
                || username.isBlank() || password.isBlank()) throw new IllegalArgumentException();

        String encrypted;
        try {
            JSONObject credentials = new JSONObject().put("username", username.trim()).put("password", password);
            encrypted = encryptLogin(credentials.toString());
        } catch (IOException | GeneralSecurityException | JSONException failure) {
            throw new IllegalStateException("Could not protect the Xtream credentials", failure);
        }
        List<Entry> entries = list(Kind.CHANNELS);
        entries.add(new Entry(name.isBlank() ? endpoint.getHost() : name.trim(), endpoint.toString(), encrypted));
        save(Kind.CHANNELS, entries);
    }

    private static String encryptLogin(String credentials) throws GeneralSecurityException, IOException {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        SecretKey key = (SecretKey) store.getKey(XTREAM_KEY, null);
        if (key == null) {
            KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            generator.init(new KeyGenParameterSpec.Builder(
                    XTREAM_KEY, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build());
            key = generator.generateKey();
        }
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key);
        byte[] ciphertext = cipher.doFinal(credentials.getBytes(StandardCharsets.UTF_8));
        return Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP)
                + ":" + Base64.encodeToString(ciphertext, Base64.NO_WRAP);
    }

    boolean addDocument(Kind kind, Uri uri) {
        if (!"content".equals(uri.getScheme())) throw new IllegalArgumentException();
        String address = uri.toString();
        List<Entry> entries = list(kind);
        if (entries.stream().anyMatch(entry -> address.equals(entry.address()))) return false;
        String name = documentName(kind, uri);
        resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        entries.add(new Entry(name, address));
        save(kind, entries);
        return true;
    }

    private String documentName(Kind kind, Uri uri) {
        Uri document = uri;
        String fallback = uri.getLastPathSegment();
        if (kind == Kind.LIBRARY) {
            String treeId = DocumentsContract.getTreeDocumentId(uri);
            document = DocumentsContract.buildDocumentUriUsingTree(uri, treeId);
            fallback = treeId.substring(Math.max(treeId.lastIndexOf(':'), treeId.lastIndexOf('/')) + 1);
        }
        try (Cursor cursor = resolver.query(document, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) {
                String name = cursor.getString(0);
                if (!name.isBlank()) return name;
            }
        } catch (IllegalArgumentException | SecurityException | UnsupportedOperationException ignored) {
            // Some providers omit display names.
        }
        return fallback == null || fallback.isBlank() ? kind.title : fallback;
    }

    void remove(Kind kind, Entry entry) {
        List<Entry> entries = list(kind);
        if (!entries.remove(entry)) return;
        save(kind, entries);
        if (!entry.isDocument()) return;
        for (Kind sourceKind : Kind.values()) {
            if (list(sourceKind).stream().anyMatch(item -> entry.address().equals(item.address()))) return;
        }
        try {
            resolver.releasePersistableUriPermission(Uri.parse(entry.address()), Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (SecurityException ignored) {
            // A document provider may already have revoked access.
        }
    }

    private boolean add(Kind kind, Entry entry) {
        List<Entry> entries = list(kind);
        if (entries.stream().anyMatch(item -> !item.isXtream() && entry.address().equals(item.address()))) return false;
        entries.add(entry);
        save(kind, entries);
        return true;
    }

    private void save(Kind kind, List<Entry> entries) {
        JSONArray array = new JSONArray();
        try {
            for (Entry entry : entries) {
                JSONObject item = new JSONObject().put("name", entry.name()).put("address", entry.address());
                if (entry.isXtream()) item.put("login", entry.login());
                array.put(item);
            }
        } catch (JSONException failure) {
            throw new IllegalStateException("Could not save the selected sources", failure);
        }
        preferences.edit().putString(kind.name(), array.toString()).apply();
    }
}
