package one.tv;

import java.io.*;
import java.net.*;
import java.util.*;
import java.nio.charset.StandardCharsets;
import android.graphics.Bitmap;
import com.google.zxing.*;
import com.google.zxing.common.BitMatrix;

final class Transfer implements Closeable {
 final ServerSocket server;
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
 void serve(Catalog db,int k,Runnable done){
  while(!closed){
   try(Socket socket=server.accept()){
    active=socket;socket.setSoTimeout(15000);
    BufferedInputStream in=new BufferedInputStream(socket.getInputStream());
    String[] req=line(in).split(" ");
    if(!req[1].equals(path))continue;
    int size=0;boolean valid=false;
    for(int j=0;j<64;j++){
     String header=line(in).toLowerCase(Locale.ROOT);
     if(header.isEmpty())break;
     if(header.startsWith("content-length:"))size=Integer.parseInt(header.substring(15).trim());
     if(header.equals("x-one: upload"))valid=true;
    }
    boolean success=false;
    String body="<meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'><style>body{background:black;color:white;font:18px sans-serif;margin:8%}input,textarea,button{width:100%;margin:12px 0;padding:10px;box-sizing:border-box;font-size:16px}</style><h2>One.tv · "+SourceLabels.names[k]+"</h2>Solo en una red privada de confianza. HTTP sin cifrar.<input id=n placeholder=Nombre maxlength=80><input type=password id=u placeholder=URL autocomplete=off><textarea id=t placeholder='Pegar contenido'></textarea><input type=file id=f><button id=b>Importar</button><p id=m></p><script>b.onclick=async()=>{b.disabled=true;try{let r=await fetch(location.pathname,{method:'POST',headers:{'X-One':'upload'},body:new Blob([encodeURIComponent(n.value)+'\\n'+(u.value?'url':'data')+'\\n',u.value||f.files[0]||t.value])});m.textContent=await r.text();if(m.textContent.startsWith('Importada')){u.value=t.value='';return}}catch(e){m.textContent='Sesión cerrada o archivo demasiado grande'}b.disabled=false}</script>";
    if(req[0].equals("POST")&&valid){
     body="Comprueba el formato, la URL y el tamaño (máximo 64 MB).";
     if(size>0&&size<=(64<<20)){
      File tmp=File.createTempFile("qr-","tmp",db.ctx.getCacheDir());
      try{
       try(OutputStream out=new FileOutputStream(tmp)){
        byte[] buf=new byte[32768];
        while(size>0){int read=in.read(buf,0,Math.min(size,buf.length));if(read<0)throw new EOFException();out.write(buf,0,read);size-=read;}
       }
       try(InputStream input=new BufferedInputStream(new FileInputStream(tmp))){
        String name=URLDecoder.decode(line(input),"UTF-8");
        boolean url=line(input).equals("url");
        String address=url?new String(readUrl(input),StandardCharsets.UTF_8).trim():"";
        if(url&&!address.matches("https?://\\S+"))throw new IOException();
        if(closed)return;
        Catalog.worker.submit(()->db.update(k,"",name.isEmpty()||name.contains("://")?SourceLabels.names[k]:name,address,url?null:input)).get();
        success=true;body="Importada correctamente";
       }
      }catch(Exception ignored){}finally{tmp.delete();}
     }
    }else if(!req[0].equals("GET"))continue;
    try{
     socket.getOutputStream().write(("HTTP/1.1 200 OK\r\nCache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nConnection: close\r\nContent-Type: text/html; charset=utf-8\r\n\r\n"+body).getBytes(StandardCharsets.UTF_8));
    }finally{if(success){close();done.run();}}
   }catch(Exception ignored){}
  }
 }
 public void close(){
  closed=true;
  try{server.close();if(active!=null)active.close();}catch(IOException ignored){}
 }
}
