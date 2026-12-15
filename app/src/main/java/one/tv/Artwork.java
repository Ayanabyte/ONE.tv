package one.tv;

import android.content.Context;
import android.graphics.*;
import java.util.*;
import java.util.concurrent.*;
import java.io.*;

final class Artwork {
 static final ExecutorService pool=Executors.newSingleThreadExecutor();
 static File dir(Context c){return new File(c.getCacheDir(),"art");}
 static synchronized void clean(Context c,long limit){
  File[] files=dir(c).listFiles();if(files==null)return;
  Arrays.sort(files,Comparator.comparingLong(File::lastModified).reversed());
  long total=0;for(File f:files)if((total+=f.length())>limit)f.delete();
 }
 static Future<Bitmap> get(Catalog db,String[] data,String screen){
  return pool.submit(()->{
   if(!db.flag("images")||!db.flag(screen))return null;
   for(String url:new String[]{data[4],db.flag("fallback")?data[6]:""}){
    if(!url.matches("https?://\\S+"))continue;
    File root=dir(db.ctx);root.mkdirs();
    File file=new File(root,UUID.nameUUIDFromBytes(url.getBytes()).toString());
    boolean cache=db.flag("cache");
    try{
     if(!cache)file=File.createTempFile("img","tmp",root);
     if(file.length()==0||System.currentTimeMillis()-file.lastModified()>86400000L){
      try(InputStream in=Catalog.remote(url);OutputStream out=new FileOutputStream(file)){
       Catalog.copy(Catalog.limited(in,5<<20),out);
      }
     }
     BitmapFactory.Options opts=new BitmapFactory.Options();opts.inJustDecodeBounds=true;
     BitmapFactory.decodeFile(file.getPath(),opts);opts.inJustDecodeBounds=false;opts.inSampleSize=1;
     while(Math.max(opts.outWidth,opts.outHeight)/opts.inSampleSize>1024)opts.inSampleSize*=2;
     Bitmap result=BitmapFactory.decodeFile(file.getPath(),opts);
     if(result!=null)return result;
    }catch(Exception e){file.delete();}finally{if(!cache)file.delete();clean(db.ctx,64L<<20);}
   }
   return null;
  });
 }
}
