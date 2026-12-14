package one.tv;

import android.content.Context;
import android.database.Cursor;
import android.media.tv.TvContract;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import android.net.Uri;
import java.util.ArrayList;
import java.util.Comparator;

final class Channels {
    private static final String TCL = "com.tcl.tvinput/.TDTVInputService";
    enum Standard {
        DVB_T("DVB-T (T1)", TvContract.Channels.TYPE_DVB_T),
        DVB_T2("DVB-T2", TvContract.Channels.TYPE_DVB_T2);

        final String label;
        final String type;

        Standard(String label, String type) {
            this.label = label;
            this.type = type;
        }

        static Standard forType(String type) {
            for (Standard standard : values()) if (standard.type.equals(type)) return standard;
            return null;
        }
    }

    enum Service {
        TV("TV", TvContract.Channels.SERVICE_TYPE_AUDIO_VIDEO),
        RADIO("Radio", TvContract.Channels.SERVICE_TYPE_AUDIO);

        final String label;
        final String type;

        Service(String label, String type) {
            this.label = label;
            this.type = type;
        }

        static Service forType(String type) {
            for (Service service : values()) if (service.type.equals(type)) return service;
            return null;
        }
    }

    static final class Channel {
        final long id;
        final String input, number, name;
        final int serviceId;
        final Standard standard;
        final Service service;

        Channel(long id, String input, String number, String name, int serviceId,
                Standard standard, Service service) {
            this.id = id;
            this.input = input;
            this.number = number == null ? "" : number;
            this.name = name == null ? "Canal" : name;
            this.serviceId = serviceId;
            this.standard = standard;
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
                if (!isTclInput(input.getId())) continue;
                try {
                    read(context, TvContract.buildChannelsUriForInput(input.getId()), channels);
                } catch (RuntimeException failure) {
                    inputError = failure;
                }
            }
        }
        // The channel database may still be readable when firmware hides the tuner from the input list.
        if (channels.isEmpty()) {
            read(context, TvContract.Channels.CONTENT_URI, channels);
            if (channels.isEmpty() && inputError != null) throw inputError;
        }
        channels.sort(Comparator.comparingInt((Channel channel) -> number(channel.number))
                .thenComparing(channel -> channel.number).thenComparingLong(channel -> channel.id));
        return channels;
    }

    private static boolean isTclInput(String id) {
        return id != null && (id.equals(TCL) || id.startsWith(TCL + "/"));
    }

    private static void read(Context context, Uri uri, ArrayList<Channel> channels) {
        String[] fields = {TvContract.Channels._ID, TvContract.Channels.COLUMN_DISPLAY_NUMBER,
                TvContract.Channels.COLUMN_DISPLAY_NAME, TvContract.Channels.COLUMN_SERVICE_TYPE,
                TvContract.Channels.COLUMN_TYPE, TvContract.Channels.COLUMN_SERVICE_ID,
                TvContract.Channels.COLUMN_INPUT_ID};
        try (Cursor cursor = context.getContentResolver().query(uri, fields, null, null, null)) {
            if (cursor == null) return;
            while (cursor.moveToNext()) {
                String input = cursor.getString(6);
                if (!isTclInput(input)) continue;
                Service service = Service.forType(cursor.getString(3));
                Standard standard = Standard.forType(cursor.getString(4));
                if (service == null || standard == null) continue;
                int serviceId = cursor.isNull(5) ? 0 : cursor.getInt(5);
                channels.add(new Channel(cursor.getLong(0), input, cursor.getString(1),
                        cursor.getString(2), serviceId, standard, service));
            }
        }
    }

    private static int number(String value){try{return Integer.parseInt(value);}catch(NumberFormatException e){return Integer.MAX_VALUE;}}
}
