package one.tv;

import android.content.Context;
import android.database.Cursor;
import android.media.tv.TvContract;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import java.util.ArrayList;
import java.util.Comparator;

final class Channels {
    static final String TCL="com.tcl.tvinput/.TDTVInputService/";
    static final class Channel {
        final long id; final String input, number, name; final int serviceId;
        Channel(long id,String input,String number,String name,int serviceId) {
            this.id=id; this.input=input; this.number=number==null?"":number; this.name=name==null?"Canal":name;
            this.serviceId=serviceId;
        }
        String label(){return number+"   "+name;}
    }
    static ArrayList<Channel> load(Context context) { return load(context,false); }
    static ArrayList<Channel> load(Context context,boolean radio) {
        ArrayList<Channel> channels=new ArrayList<>();
        TvInputManager manager=context.getSystemService(TvInputManager.class);
        if(manager==null)return channels;
        String[] fields={TvContract.Channels._ID,TvContract.Channels.COLUMN_DISPLAY_NUMBER,
            TvContract.Channels.COLUMN_DISPLAY_NAME,TvContract.Channels.COLUMN_SERVICE_TYPE,
            TvContract.Channels.COLUMN_TYPE,TvContract.Channels.COLUMN_SERVICE_ID};
        for(TvInputInfo input:manager.getTvInputList()) {
            if(!input.getId().startsWith(TCL))continue;
            try(Cursor c=context.getContentResolver().query(TvContract.buildChannelsUriForInput(input.getId()),fields,null,null,null)) {
                if(c==null)continue;
                while(c.moveToNext()) {
                    if(radio!=TvContract.Channels.SERVICE_TYPE_AUDIO.equals(c.getString(3)))continue;
                    String type=c.getString(4);
                    if(!"TYPE_DVB_T".equals(type)&&!"TYPE_DVB_T2".equals(type))continue;
                    int service=c.isNull(5)?0:c.getInt(5);
                    channels.add(new Channel(c.getLong(0),input.getId(),c.getString(1),c.getString(2),service));
                }
            }
        }
        channels.sort(Comparator.comparingInt((Channel c)->number(c.number)).thenComparing(c->c.number).thenComparingLong(c->c.id));
        return channels;
    }
    private static int number(String value){try{return Integer.parseInt(value);}catch(NumberFormatException e){return Integer.MAX_VALUE;}}
}
