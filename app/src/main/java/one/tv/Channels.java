package one.tv;

import android.content.Context;
import android.database.Cursor;
import android.media.tv.TvContract;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import android.net.Uri;
import android.util.Log;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;

final class Channels {
    private static final String TCL = "com.tcl.tvinput/.TDTVInputService";
    private static final String[] TUNER_COLUMNS = {
            TvContract.Channels._ID, TvContract.Channels.COLUMN_DISPLAY_NUMBER,
            TvContract.Channels.COLUMN_DISPLAY_NAME, TvContract.Channels.COLUMN_SERVICE_TYPE,
            TvContract.Channels.COLUMN_TYPE, TvContract.Channels.COLUMN_SERVICE_ID
    };

    static boolean isTerrestrial(String type) {
        return TvContract.Channels.TYPE_DVB_T.equals(type) || TvContract.Channels.TYPE_DVB_T2.equals(type);
    }

    enum Service {
        TV,
        RADIO;

        static Service forType(String type) {
            // Match the older TCL reader for DVB channels without a standard service type.
            return TvContract.Channels.SERVICE_TYPE_AUDIO.equals(type) ? RADIO : TV;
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
                    channels.add(new Channel(cursor.getLong(0), input, cursor.getString(1),
                            cursor.getString(2), serviceId, Service.forType(cursor.getString(3))));
                }
            }
        }
        Log.i("OneTdt", "Provider " + (scopedInput == null ? "global" : scopedInput)
                + " rows=" + received + " TDT=" + (channels.size() - previousSize));
    }

    private static int number(String value){try{return Integer.parseInt(value);}catch(NumberFormatException e){return Integer.MAX_VALUE;}}
}
