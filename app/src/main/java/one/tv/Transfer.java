package one.tv;

import java.io.*;
import java.net.*;
import java.util.*;
import java.nio.charset.StandardCharsets;
import android.graphics.Bitmap;
import com.google.zxing.*;
import com.google.zxing.common.BitMatrix;

final class Transfer implements Closeable {
 private static final long SESSION_NANOS=java.util.concurrent.TimeUnit.MINUTES.toNanos(5);
 final ServerSocket server;
 private final long expiresAt=System.nanoTime()+SESSION_NANOS;
 final String path="/"+UUID.randomUUID();
 volatile Socket active;
 volatile boolean closed;
 Transfer(InetAddress bind)throws IOException{server=new ServerSocket(0,2,bind);}
 Transfer()throws Exception{
  InetAddress local=null;
  for(NetworkInterface net:Collections.list(NetworkInterface.getNetworkInterfaces()))
   for(InetAddress ip:Collections.list(net.getInetAddresses()))
    if(ip instanceof Inet4Address&&ip.isSiteLocalAddress())local=ip;
  if(local==null)throw new IOException();
  server=new ServerSocket(0,2,local);
 }
 Bitmap code()throws Exception{
  String url="http://"+server.getInetAddress().getHostAddress()+":"+server.getLocalPort()+path;
  return qr(url);
 }
 static Bitmap qr(String url)throws Exception{
  BitMatrix bits=new MultiFormatWriter().encode(url,BarcodeFormat.QR_CODE,420,420);
  Bitmap b=Bitmap.createBitmap(420,420,Bitmap.Config.ARGB_8888);
  for(int y=0;y<420;y++)for(int x=0;x<420;x++)b.setPixel(x,y,bits.get(x,y)?0xff000000:0xffffffff);
  return b;
 }
 static String line(InputStream in)throws Exception{
  StringBuilder b=new StringBuilder();
  while(b.length()<4096){
   int v=in.read();if(v<0)throw new EOFException();
   if(v==10)return b.toString().trim();b.append((char)v);
  }
  throw new IOException();
 }
 static byte[] readUrl(InputStream in)throws IOException{ByteArrayOutputStream o=new ByteArrayOutputStream();Catalog.copy(Catalog.limited(in,4096),o);return o.toByteArray();}
 interface ImportRatings { void install(InputStream data)throws Exception; }
 void serve(Catalog db,int k,Runnable done){serve(db,k,done,null);}
 void serve(Catalog db,int k,Runnable done,ImportRatings ratings){
  while(!closed){
   long remaining=expiresAt-System.nanoTime();
   if(remaining<=0)break;
   try {
    server.setSoTimeout((int)Math.max(1,java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(remaining)));
   }catch(SocketException ignored){break;}
   try(Socket socket=server.accept()){
    active=socket;socket.setSoTimeout(15000);
    BufferedInputStream in=new BufferedInputStream(socket.getInputStream());
    String[] req=line(in).split(" ");
    if(req.length<2||!req[1].equals(path))continue;
    int size=0;boolean valid=false;
    for(int j=0;j<64;j++){
     String header=line(in).toLowerCase(Locale.ROOT);
     if(header.isEmpty())break;
     if(header.startsWith("content-length:"))size=Integer.parseInt(header.substring(15).trim());
     if(header.equals("x-one: upload"))valid=true;
    }
    boolean success=false;
    String body=ratings!=null?"<meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'><style>body{background:black;color:white;font:18px sans-serif;margin:8%}button,input{font-size:16px;margin:12px 0}</style><h2>ONE.tv · Clasificaciones</h2>Selecciona OneTV-Ratings (ZIP original v1 o v2) sin descomprimir.<br><input type=file id=f accept='.zip'><button id=b>Importar</button><p id=m></p><script>b.onclick=async()=>{if(!f.files.length)return;b.disabled=true;m.textContent='Importando…';try{let r=await fetch(location.pathname,{method:'POST',headers:{'X-One':'upload'},body:f.files[0]});m.textContent=await r.text()}catch(e){m.textContent='Comprueba la conexión y el televisor'}b.disabled=false}</script>":"<meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'><style>body{background:black;color:white;font:18px sans-serif;margin:8%}input,textarea,button{width:100%;margin:12px 0;padding:10px;box-sizing:border-box;font-size:16px}</style><h2>One.tv · "+SourceLabels.names[k]+"</h2>Solo en una red privada de confianza. HTTP sin cifrar.<input id=n placeholder=Nombre maxlength=80><input type=password id=u placeholder=URL autocomplete=off><textarea id=t placeholder='Pegar contenido'></textarea><input type=file id=f><button id=b>Importar</button><p id=m></p><script>b.onclick=async()=>{b.disabled=true;m.textContent='Importando. Puedes esperar mientras el televisor descarga y comprueba la guía.';try{let r=await fetch(location.pathname,{method:'POST',headers:{'X-One':'upload'},body:new Blob([encodeURIComponent(n.value)+'\\n'+(u.value?'url':'data')+'\\n',u.value||f.files[0]||t.value])});m.textContent=await r.text();if(m.textContent.startsWith('Importada')){u.value=t.value='';return}}catch(e){m.textContent='No hay respuesta del televisor. Si cerraste el QR, abre uno nuevo. Comprueba en la TV si la fuente se guardó antes de repetir.'}b.disabled=false}</script>";
    if(req[0].equals("POST")&&valid){
     body=size>(64<<20)?"El archivo supera el límite de 64 MB.":"No se pudo importar. Comprueba la URL y que devuelva un XMLTV válido si estás importando un EPG.";
     if(ratings!=null)body="Usa OneTV-Ratings (ZIP original v1 o v2) y comprueba el espacio disponible.";
     if(size>0&&size<=(64<<20)){
      File tmp=File.createTempFile("qr-","tmp",db.ctx.getCacheDir());
      try{
       try(OutputStream out=new FileOutputStream(tmp)){
        byte[] buf=new byte[32768];
        while(size>0){int read=in.read(buf,0,Math.min(size,buf.length));if(read<0)throw new EOFException();out.write(buf,0,read);size-=read;}
       }
       try(InputStream input=new BufferedInputStream(new FileInputStream(tmp))){
        if(ratings!=null){
         if(closed)return;
         ratings.install(input);
        }else{
        String name=URLDecoder.decode(line(input),"UTF-8");
        boolean url=line(input).equals("url");
        String address=url?new String(readUrl(input),StandardCharsets.UTF_8).trim():"";
        if(url&&!address.matches("https?://\\S+"))throw new IOException();
        if(closed)return;
        Catalog.worker.submit(()->db.update(k,"",name.isEmpty()||name.contains("://")?SourceLabels.names[k]:name,address,url?null:input)).get();
        }
        success=true;body="Importada correctamente";
       }
      }catch(Exception ignored){}finally{tmp.delete();}
     }
    }else if(!req[0].equals("GET"))continue;
    try{
     byte[] payload=body.getBytes(StandardCharsets.UTF_8);
     OutputStream out=socket.getOutputStream();
     out.write(("HTTP/1.1 200 OK\r\nCache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nConnection: close\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: "+payload.length+"\r\n\r\n").getBytes(StandardCharsets.UTF_8));
     out.write(payload);
     out.flush();
    }finally{if(success){close();done.run();}}
   }catch(Exception ignored){}finally{active=null;}
  }
  close();
 }
 // One-shot credential transfer: no temporary file or URL query containing the key.
 String serveCredential(){return serveCredential(false);}
 String serveCredential(boolean trakt){return serveCredential(trakt,false);}
 String serveCredential(boolean trakt,boolean omdb){return serveCredential(trakt,omdb,false);}
 String serveCredential(boolean trakt,boolean omdb,boolean github){return serveCredential(trakt,omdb,github,false,false);}
 String serveCredential(boolean trakt,boolean omdb,boolean github,boolean tvdb,boolean tvdbPin){return serveCredential(trakt,omdb,github,tvdb,tvdbPin,false);}
 String serveCredential(boolean trakt,boolean omdb,boolean github,boolean tvdb,boolean tvdbPin,boolean mdbList){
  while(!closed){
   long remaining=expiresAt-System.nanoTime();
   if(remaining<=0)break;
   try{server.setSoTimeout((int)Math.max(1,java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(remaining)));}
   catch(SocketException e){break;}
   try(Socket socket=server.accept()){
    active=socket;socket.setSoTimeout(10000);
    BufferedInputStream in=new BufferedInputStream(socket.getInputStream());
    String[] req=line(in).split(" ");
    if(req.length<2||!req[1].equals(path))continue;
    int size=0;boolean valid=false,ended=false;
    for(int j=0;j<64;j++){
     String header=line(in).toLowerCase(Locale.ROOT);
     if(header.isEmpty()){ended=true;break;}
     if(header.startsWith("content-length:"))size=Integer.parseInt(header.substring(15).trim());
     if(header.equals("x-one: credential"))valid=true;
    }
    if(!ended)continue;
    String body="<meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'>"+
      "<style>body{background:black;color:white;font:18px sans-serif;margin:8%}input,button{width:100%;margin:12px 0;padding:10px;box-sizing:border-box;font-size:16px}</style>"+
      "<h2>ONE.tv · "+(github?"GitHub · OneTV-Ratings":tvdbPin?"TheTVDB · PIN":tvdb?"TheTVDB":mdbList?"MDBList":omdb?"OMDb":trakt?"Trakt.tv":"TMDB")+"</h2><p>Solo en una red privada de confianza. HTTP local sin cifrar. Confirma en el televisor.</p>"+
      "<input type=password id=k placeholder='"+(github?"github_pat_…":tvdbPin?"PIN de suscriptor":tvdb?"Clave API v4":trakt?"Client ID":"Clave API o token")+"' autocomplete=off maxlength=512><button id=b>Enviar</button><p id=m></p>"+
      "<script>b.onclick=async()=>{b.disabled=true;try{let r=await fetch(location.pathname,{method:'POST',headers:{'X-One':'credential'},body:k.value.trim()});m.textContent=await r.text();k.value=''}catch(e){m.textContent='Sin respuesta. Comprueba el televisor.'}b.disabled=false}</script>";
    String credential=null;
    if(req[0].equals("POST")&&valid&&size>0&&size<=512){
     byte[] bytes=new byte[size];new DataInputStream(in).readFully(bytes);
     String value=new String(bytes,StandardCharsets.UTF_8).trim();
     Arrays.fill(bytes,(byte)0);
     if((mdbList?value.matches("[A-Za-z0-9._~-]{16,128}"):validCredential(value,trakt,omdb,github,tvdb,tvdbPin)) && !closed && System.nanoTime()<expiresAt){
      credential=value;body="Recibida. Confirma en el televisor.";
     }else body="Formato incorrecto.";
    }else if(!req[0].equals("GET"))continue;
    byte[] payload=body.getBytes(StandardCharsets.UTF_8);
    OutputStream out=socket.getOutputStream();
    out.write(("HTTP/1.1 200 OK\r\nCache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nX-Content-Type-Options: nosniff\r\nConnection: close\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: "+payload.length+"\r\n\r\n").getBytes(StandardCharsets.UTF_8));
    out.write(payload);out.flush();
    if(credential!=null){close();return credential;}
   }catch(Exception ignored){}finally{active=null;}
  }
  close();return null;
 }
 static boolean validCredential(String value,boolean trakt,boolean omdb,boolean github,boolean tvdb,boolean tvdbPin){
  return value.matches(github?"github_pat_[A-Za-z0-9_]{20,500}":tvdbPin?"[A-Za-z0-9_-]{1,64}":tvdb?"[A-Za-z0-9._~-]{16,512}":omdb?"[A-Za-z0-9]{6,32}":"[A-Za-z0-9._~-]{32,512}");
 }
 public void close(){
  closed=true;
  try{server.close();if(active!=null)active.close();}catch(IOException ignored){}
 }
}
