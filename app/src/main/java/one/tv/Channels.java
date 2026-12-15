package one.tv;

import android.content.Context;
import android.database.Cursor;
import android.media.tv.TvContract;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import android.net.Uri;
import android.util.Log;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Locale;
import java.util.regex.Pattern;

final class Channels {
    private static final String TCL = "com.tcl.tvinput/.TDTVInputService";
    private static final String[] TUNER_COLUMNS = {
            TvContract.Channels._ID, TvContract.Channels.COLUMN_DISPLAY_NUMBER,
            TvContract.Channels.COLUMN_DISPLAY_NAME, TvContract.Channels.COLUMN_SERVICE_TYPE,
            TvContract.Channels.COLUMN_TYPE, TvContract.Channels.COLUMN_SERVICE_ID
    };

    private static final Pattern FREQUENCY_LABEL = Pattern.compile(
            "(?iu)^(?:(?:atv|anal[oó]gic[oa]|frecuencia)\\s*[:–-]?\\s*)?"
                    + "[0-9]+(?:[.,][0-9]+)?\\s*(?:mhz|khz|hz)$");
    private static final Pattern FREQUENCY_NUMBER = Pattern.compile(
            "^(?:[0-9]{6,9}|[4-9][0-9][.,][0-9]+|[1-8][0-9]{2}[.,][0-9]+)$");
    private static final Pattern FREQUENCY_PREFIX = Pattern.compile(
            "(?iu)^frecuencia\\s*[:–-]?\\s*[0-9]+(?:[.,][0-9]+)?$");
    private static final Pattern ANALOG_LABEL = Pattern.compile(
            "(?iu)^(?:atv|anal[oó]gic[oa])(?:\\s*[:–-]?\\s*[0-9]+(?:[.,][0-9]+)?)?$");

    static boolean isFrequencyOnly(String name, String number) {
        String label = name == null ? "" : name.trim();
        if (FREQUENCY_LABEL.matcher(label).matches() || FREQUENCY_PREFIX.matcher(label).matches()
                || ANALOG_LABEL.matcher(label).matches()) return true;
        if (FREQUENCY_NUMBER.matcher(label).matches()) return true;
        boolean unnamed = label.isEmpty() || label.equalsIgnoreCase("Canal") || label.equalsIgnoreCase("Channel");
        String channelNumber = number == null ? "" : number.trim();
        return unnamed && (FREQUENCY_LABEL.matcher(channelNumber).matches()
                || FREQUENCY_NUMBER.matcher(channelNumber).matches());
    }

    static boolean isTerrestrial(String type) {
        return TvContract.Channels.TYPE_DVB_T.equals(type) || TvContract.Channels.TYPE_DVB_T2.equals(type);
    }

    enum Service {
        TV,
        RADIO;

        private static final Pattern MARKS = Pattern.compile("\\p{M}+");
        private static final Pattern RADIO_NAMES = Pattern.compile(
                "^(?:radio(?:\\b|\\d)|rne\\b|r\\s?ne\\b|ser\\b|cadena (?:ser|100)\\b|"
                        + "cope\\b|onda cero\\b|los\\s?40\\b|rac\\s?[15]\\b|kiss fm\\b|europa fm\\b|"
                        + "rock fm\\b|melodia fm\\b|dial\\b|esradio\\b)");
        private static final Pattern TV_MARKER = Pattern.compile("\\btv\\b");

        static Service forChannel(String name, String type) {
            if (TvContract.Channels.SERVICE_TYPE_AUDIO.equals(type)) return RADIO;
            if (name == null) return TV;
            // Keep the StayOn fallback for tuners that label radio as audio/video.
            String normalized = MARKS.matcher(Normalizer.normalize(name, Normalizer.Form.NFD))
                    .replaceAll("").trim().toLowerCase(Locale.ROOT);
            boolean radio = !TV_MARKER.matcher(normalized).find() && RADIO_NAMES.matcher(normalized).find();
            return radio ? RADIO : TV;
        }
    }

    static final class Channel {
        final long id;
        final String input, number, name;
        final int serviceId;
        final Service service;

        Channel(long id, String input, String number, String name, int serviceId, Service service) {
            this.id = id;
            this.input = input;
            this.number = number == null ? "" : number;
            this.name = name == null ? "Canal" : name;
            this.serviceId = serviceId;
            this.service = service;
        }

        String label() { return number.isEmpty() ? name : number + "   " + name; }
    }

    static ArrayList<Channel> load(Context context) {
        ArrayList<Channel> channels = new ArrayList<>();
        RuntimeException inputError = null;
        TvInputManager manager = context.getSystemService(TvInputManager.class);
        if (manager != null) {
            for (TvInputInfo input : manager.getTvInputList()) {
                String inputId = input.getId();
                if (!isTclInput(inputId)) continue;
                try {
                    read(context, TvContract.buildChannelsUriForInput(inputId), inputId, channels);
                } catch (RuntimeException failure) {
                    inputError = failure;
                }
            }
        }
        // The channel database may still be readable when firmware hides the tuner from the input list.
        if (channels.isEmpty()) {
            read(context, TvContract.Channels.CONTENT_URI, null, channels);
            if (channels.isEmpty() && inputError != null) throw inputError;
        }
        channels.sort(Comparator.comparingInt((Channel channel) -> number(channel.number))
                .thenComparing(channel -> channel.number).thenComparingLong(channel -> channel.id));
        return channels;
    }

    private static boolean isTclInput(String id) {
        return id != null && (id.equals(TCL) || id.startsWith(TCL + "/"));
    }

    private static void read(Context context, Uri uri, String scopedInput, ArrayList<Channel> channels) {
        String[] fields = TUNER_COLUMNS;
        if (scopedInput == null) {
            fields = Arrays.copyOf(fields, fields.length + 1);
            fields[TUNER_COLUMNS.length] = TvContract.Channels.COLUMN_INPUT_ID;
        }
        int received = 0;
        int previousSize = channels.size();
        try (Cursor cursor = context.getContentResolver().query(uri, fields, null, null, null)) {
            if (cursor != null) {
                while (cursor.moveToNext()) {
                    received++;
                    String input = scopedInput != null ? scopedInput : cursor.getString(TUNER_COLUMNS.length);
                    if (!isTclInput(input) || !isTerrestrial(cursor.getString(4))) continue;
                    int serviceId = cursor.isNull(5) ? 0 : cursor.getInt(5);
                    String name = cursor.getString(2);
                    String number = cursor.getString(1);
                    if (isFrequencyOnly(name, number)) continue;
                    Service service = Service.forChannel(name, cursor.getString(3));
                    channels.add(new Channel(cursor.getLong(0), input, number, name, serviceId, service));
                }
            }
        }
        Log.i("OneTdt", "Provider " + (scopedInput == null ? "global" : scopedInput)
                + " rows=" + received + " TDT=" + (channels.size() - previousSize));
    }

    private static int number(String value){try{return Integer.parseInt(value);}catch(NumberFormatException e){return Integer.MAX_VALUE;}}
}
