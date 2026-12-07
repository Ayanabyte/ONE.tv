package one.tv;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;
import one.tv.hbbtv.nativebridge.NativeSection;
import one.tv.hbbtv.nativebridge.NativeUA;

/** Optional TCL vendor adapter. Uses only this app's own identity and platform authorization.
 * One instance per visible TV session. Never reinitializes for a channel/list transition. */
final class NativeHbb {
    private static final String TAG="OneHbb";
    enum Phase { IDLE, STARTING, RUNNING, FAILED, CLOSED }
    private final Activity activity;
    private final FrameLayout host;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final Map<Integer,Integer> keys=new HashMap<>();
    private Phase phase=Phase.IDLE;
    private Object engine,browser,listener,eventNotify,eventListener;
    private boolean video,menu,interactive,browserReady;
    private boolean dumped,atresplayer,la1,ccmaChannel,atresChannel;
    private View fittedPage;
    private int originalWidth,originalHeight;
    private float originalScaleX,originalScaleY,originalPivotX,originalPivotY;
    private long channel=-1;
    private int serviceId,sessionId=-1,bindAttempts,waitAttempts;
    private String lastState="",lastUrl="",previousTuneUrl="";
    private long tuneStarted;
    private boolean waitingForPage;
    private final Runnable timeout=()->{if(phase==Phase.STARTING)fail("Tbrowser callback timeout",null);};
    private final Runnable poll=new Runnable(){public void run(){
        if(phase!=Phase.RUNNING){main.postDelayed(this,800);return;}
        String url=null;
        try {
            String state=String.valueOf(call(engine,"getState"));
            if(!state.equals(lastState)){Log.i(TAG,"state="+state+" channel="+channel);lastState=state;}
            url=pageUrl();
            if(waitingForPage){
                if(url==null||url.isEmpty()||url.equals(previousTuneUrl)){
                    if(android.os.SystemClock.elapsedRealtime()-tuneStarted<5000||url==null||url.isEmpty()){
                        main.postDelayed(this,800);return;
                    }
                }
                waitingForPage=false;
                Log.i(TAG,"new tune page ready channel="+channel+" url="+url);
            }
            if(url!=null&&!url.equals(lastUrl)){
                Log.i(TAG,"url="+url+" interactive="+interactive);
                boolean wasPortal=isPortal(lastUrl);
                String previous=lastUrl;lastUrl=url;
                if(atresplayer&&(isPortal(url)||url.contains("atresmedia-hook"))&&
                        !documentUrl(previous).equals(documentUrl(url))){
                    atresplayer=false;interactive=false;visual();
                }
                if(!menu&&isAtresplayerUrl(url)){
                    atresplayer=true;interactive=true;visual();
                }
                if(!menu&&isPortal(url)){interactive=true;rebind();visual();}
                else if(wasPortal&&!isPortal(url)&&!atresplayer){interactive=false;visual();Log.i(TAG,"portal exited; runtime retained");}
            }
        }catch(Exception|LinkageError e){Log.d(TAG,"state query unavailable",e);}
        // Native-scale test: retain TCL browser geometry.
        // Native-scale test: retain broadcaster hook CSS.
        if(url==null)Log.d(TAG,"url null; capa="+describe(host));
        if(!dumped){dumped=true;View wv=findWebView(host);try{Object sc=wv.getClass().getMethod("getScale").invoke(wv);Object cw=wv.getClass().getMethod("getContentWidth").invoke(wv);Log.i(TAG,"layout host="+host.getWidth()+"x"+host.getHeight()+" web="+wv.getWidth()+"x"+wv.getHeight()+" scale="+sc+" content="+cw);}catch(Exception ex){Log.w(TAG,"metrics failed",ex);}}
        main.postDelayed(this,800);
    }};
    NativeHbb(Activity activity,FrameLayout host){this.activity=activity;this.host=host;
        visual();}
    void channel(long id,int service,String name){
        atresChannel=name.trim().matches("(?i)(?:antena\\s*3|la\\s*sexta|neox|nova|mega|atreseries)(?:\\s*(?:U?HD|TV))?");
        la1=name.trim().matches("(?i)la\\s*1(?:\\b.*)?");
        ccmaChannel=name.trim().matches("(?i).*(?<![a-z0-9])(?:tv\\s*3|s\\s*x\\s*3|s[uú]per\\s*3)(?:\\s*U?HD)?(?![a-z0-9]).*");
        previousTuneUrl=lastUrl;waitingForPage=phase==Phase.RUNNING;tuneStarted=android.os.SystemClock.elapsedRealtime();
        restorePageLayout();atresplayer=false;channel=id;serviceId=service;video=false;interactive=false;lastState="";lastUrl="";visual();Log.i(TAG,"channel="+id+" service="+service+" phase="+phase+" same runtime");}
    void video(boolean ready,int session){video=ready;sessionId=ready?session:-1;visual();if(ready&&phase==Phase.IDLE)initialize();else if(ready&&phase==Phase.STARTING&&browserReady)bindDvb();}
    void menu(boolean shown){menu=shown;if(shown){interactive=false;atresplayer=false;}visual();}
    boolean interactive(){return interactive&&!menu;}
    boolean running(){return phase==Phase.RUNNING;}
    private void initialize(){
        if(phase!=Phase.IDLE)return;
        phase=Phase.STARTING;visual();
        ExperimentalAuthorization.begin(activity, ok->main.post(()->{
            if(phase!=Phase.STARTING)return;
            if(!ok){fail("Registro TVSDK rechazado",null);return;}
            startEngine();
        }));
    }
    private void startEngine(){
        try {
            if(android.os.Process.is64Bit())throw new IllegalStateException("32-bit TCL runtime required");
            prepareVendorBrowser();
            Class<?> hbbType=Class.forName("com.tcl.hbbtv.HbbtvServer",true,activity.getClassLoader());
            NativeSection.prepareCertificates(activity);
            NativeUA.prepare(activity);
            engine=hbbType.getMethod("getInstance",android.content.Context.class).invoke(null,activity);
            Object initialized=call(engine,"init");
            if(Boolean.FALSE.equals(initialized)||(initialized instanceof Number&&((Number)initialized).intValue()<0))throw new IllegalStateException("init rejected: "+initialized);
            Log.i(TAG,"HbbtvServer.init="+initialized);prepareKeys();registerEvents();
            browser=singleton("com.tcl.tbrowser.Tbrowser");
            Class<?> type=Class.forName("com.tcl.tbrowser.TbrowserInitEventListener");
            listener=Proxy.newProxyInstance(type.getClassLoader(),new Class<?>[]{type},(proxy,method,args)->{
                if(method.getDeclaringClass()==Object.class)return objectResult(proxy,method,args);
                if("onSuccess".equals(method.getName()))main.post(()->{Log.i(TAG,"Tbrowser.onSuccess");if(phase==Phase.STARTING){if(args!=null&&args.length>0&&Boolean.FALSE.equals(args[0]))fail("Tbrowser rejected initialization",null);else{browserReady=true;bindDvb();}}});
                else if("onError".equals(method.getName())||"onFailure".equals(method.getName()))main.post(()->{if(phase==Phase.STARTING)fail("Tbrowser init failed",null);});
                return defaultValue(method.getReturnType());
            });
            browser.getClass().getMethod("setTbrowserInitEventListener",type).invoke(browser,listener);
            main.postDelayed(timeout,40000);
            // Let TCL initialize its context and create its own browser view.
            Log.i(TAG,"TCL_NATIVE_TEST vendor-managed initialization");
            browser.getClass().getMethod("initTbrowser",android.content.Context.class,ViewGroup.class,boolean.class).invoke(browser,activity,host,false);
            main.postDelayed(this::awaitBrowser,150);
        }catch(Exception|LinkageError e){fail("TCL native engine unavailable or unauthorized",e);}
    }
    /** The vendor browser adopts an existing child instead of creating one on this firmware. */
    private void createVendorView(){
        if(findWebView(host)!=null)return;
        try{
            Class<?> w=Class.forName("tcl.webkit.WebView");
            View v=(View)w.getDeclaredConstructor(android.content.Context.class).newInstance(activity);
            v.setLayoutParams(new FrameLayout.LayoutParams(-1,-1));
            v.setBackgroundColor(0x00000000);
            host.addView(v);v.setFocusable(true);
            Log.i(TAG,"vendor WebView created by app; children="+host.getChildCount());
        }catch(Exception|LinkageError e){Log.w(TAG,"vendor WebView creation failed",e);}
    }
    /** Do not depend on the vendor callback: the browser instance is the real signal. */
    private void awaitBrowser(){
        if(phase!=Phase.STARTING)return;
        if(findWebView(host)!=null){browserReady=true;Log.i(TAG,"vendor browser attached");bindDvb();return;}
        if(++waitAttempts<70)main.postDelayed(this::awaitBrowser,150);
        else Log.w(TAG,"vendor browser never appeared");
    }
    /** Bind the tuned tuner session and service to the vendor browser before the engine starts. */
    private void bindDvb(){
        if(phase!=Phase.STARTING)return;
        View web=findWebView(host);
        if(web==null||serviceId<=0){
            if(++bindAttempts<20){main.postDelayed(this::bindDvb,150);return;}
            Log.w(TAG,"DVB descriptor unavailable session="+sessionId+" service="+serviceId+" web="+(web!=null));
        } else {
            final int s=(sessionId<0)?serviceId:sessionId;
            try{
                Class<?> w=Class.forName("tcl.webkit.WebView");
                w.getMethod("setDvbEntryDescriptor",int.class,int.class).invoke(web,s,serviceId);
                w.getMethod("registerDvbProtocolAsync",int.class,int.class).invoke(web,s,serviceId);
                Log.i(TAG,"DVB descriptor bound arg0="+s+" service="+serviceId+" realSession="+sessionId);
            }catch(Exception|LinkageError e){Log.w(TAG,"DVB descriptor failed",e);}
        }
        Log.i(TAG,"bindDvb check video="+video+" web="+(web!=null)+" phase="+phase+" browserReady="+browserReady);
        if(video){
            // Native-scale test: retain vendor page zoom settings.
            start();
        }
    }
    private void rebind(){
        View web=findWebView(host);
        if(web==null||serviceId<=0)return;
        final int s=(sessionId<0)?serviceId:sessionId;
        try{
            Class<?> w=Class.forName("tcl.webkit.WebView");
            w.getMethod("setDvbEntryDescriptor",int.class,int.class).invoke(web,s,serviceId);
            w.getMethod("registerDvbProtocolAsync",int.class,int.class).invoke(web,s,serviceId);
        }catch(Exception|LinkageError e){Log.w(TAG,"DVB rebind failed",e);}
    }
    private void fitBroadcastPage(String url)throws Exception{
        if(!la1&&!ccmaChannel&&(url==null||url.isEmpty()))return;
        int layoutWidth=ccmaChannel?1280:RtveScalePolicy.layoutWidth(url,la1);
        if(layoutWidth==0&&!atresplayer&&!isPortal(url)&&!url.contains("atresmedia-hook")&&!url.contains("lovestv")&&!url.contains("prelauncher.hbbtv.mediaset.es/")){
            restorePageLayout();
            return;
        }
        Object common=browser.getClass().getMethod("getCommonWebView",String.class)
                .invoke(browser,"hbbtv_tbrowser");
        Object current=common==null?null:field(common,"mWebView");
        View page=current instanceof View?(View)current:null;
        if(page==null||!page.isAttachedToWindow())page=findWebView(host);
        if(page==null||!page.isAttachedToWindow())return;
        if(page!=fittedPage)restorePageLayout();
        ViewGroup.LayoutParams params=page.getLayoutParams();
        if(params==null||host.getWidth()==0||host.getHeight()==0)return;

        // Give the browser the complete broadcaster layout at device density before Android
        // composites it over the tuner. Shrinking a clipped 1920px view loses its right edge.
        float density=page.getResources().getDisplayMetrics().density;
        if(layoutWidth==0)layoutWidth=1280;
        int width=Math.round(layoutWidth*density),height=Math.round((layoutWidth*9/16)*density);
        float fit=Math.min((float)host.getWidth()/width,(float)host.getHeight()/height);
        if(fittedPage==null){
            fittedPage=page;
            originalWidth=params.width;originalHeight=params.height;
            originalScaleX=page.getScaleX();originalScaleY=page.getScaleY();
            originalPivotX=page.getPivotX();originalPivotY=page.getPivotY();
        }else if(params.width==width&&params.height==height&&page.getScaleX()==fit
                &&page.getScaleY()==fit&&page.getPivotX()==0&&page.getPivotY()==0)return;
        page.setPivotX(0);page.setPivotY(0);
        page.setScaleX(fit);page.setScaleY(fit);
        if(params.width!=width||params.height!=height){
            params.width=width;params.height=height;page.setLayoutParams(params);
        }
        Log.i(TAG,"layout host="+host.getWidth()+"x"+host.getHeight()+" browser canvas="
                +width+"x"+height+" density="+density+" fit="+fit+" url="+url);
    }
    private void restorePageLayout(){
        View page=fittedPage;
        if(page==null)return;
        fittedPage=null;
        ViewGroup.LayoutParams params=page.getLayoutParams();
        if(params!=null){
            params.width=originalWidth;params.height=originalHeight;page.setLayoutParams(params);
        }
        page.setPivotX(originalPivotX);page.setPivotY(originalPivotY);
        page.setScaleX(originalScaleX);page.setScaleY(originalScaleY);
    }
    // Scale only the identified broadcast launchers, never the portal or consent UI.
    private void fitHookBanner(String url){
        if(url==null||browser==null)return;
        if(!url.startsWith("https://hbbtv.lovestv.es/atresmedia-hook-4.0.2/")
                &&!url.startsWith("https://hbbtvloves.mediaset.es/pro1/index.xhtml")
                &&!url.startsWith("http://hbbtv.rtve.es/hbbtv/redbutton/launcher/app/v2.10.2/"))return;
        try{
            Object common=browser.getClass().getMethod("getCommonWebView",String.class)
                    .invoke(browser,"hbbtv_tbrowser");
            Object page=common==null?null:field(common,"mWebView");
            if(page==null)return;
            String script="javascript:(function(){"
                    +"if(!document.head)return;"
                    +"var css='',h=location.hostname,p=location.pathname,k=innerWidth/1280;if(!k||k<.4||k>2)return;"
                    +"if(h==='hbbtv.lovestv.es'&&p==='/atresmedia-hook-4.0.2/index.html')"
                    +"css='._provider_1oc6r_29{top:50vh!important;transform:translateY(-50%) scale('+(.6*k)+')!important;transform-origin:left center!important}';"
                    +"else if(h==='hbbtvloves.mediaset.es'&&p==='/pro1/index.xhtml')"
                    +"css='#hook-item-lovestv,#hook-item-startover{transform:scale('+(.5*k)+')!important;transform-origin:left top!important}#hook-item-startover{transform:translateY('+(-68*(1-.5*k))+'px) scale('+(.5*k)+')!important}';"
                    +"else if(h==='hbbtv.rtve.es'&&p==='/hbbtv/redbutton/launcher/app/v2.10.2/index.html')"
                    +"css='.wrapper.be_off #sidewayBox .footer{transform:scale('+(.5*k)+')!important;transform-origin:left top!important}';"
                    +"if(!css)return;var st=document.getElementById('one-hook-half');if(st){if(st.textContent!==css)st.textContent=css;return;}st=document.createElementNS('http://www.w3.org/1999/xhtml','style');"
                    +"st.id='one-hook-half';st.textContent=css;document.head.appendChild(st);"
                    +"})()";
            page.getClass().getMethod("loadUrl",String.class).invoke(page,script);
        }catch(Exception|LinkageError e){Log.d(TAG,"hook scale unavailable",e);}
    }
    private void configurePortalLayout(){
        // Target the page that reports the portal URL. The host can also contain a spare WebView.
        try{
            Object common=browser.getClass().getMethod("getCommonWebView",String.class)
                    .invoke(browser,"hbbtv_tbrowser");
            Object page=common==null?null:field(common,"mWebView");
            if(page==null)page=findWebView(host);
            if(page==null)return;
            String script="javascript:(function(){"
                    +"if(location.origin!=='https://hbbtv.lovestv.es'||location.pathname.indexOf('/lovestv3-4.0.0/')!==0)return;"
                    +"function apply(){"
                    +"if(document.getElementById('one-preview-layout'))return;"
                    +"var style=document.createElementNS('http://www.w3.org/1999/xhtml','style');"
                    +"style.id='one-preview-layout';"
                    +"style.textContent='[class*=_broadcastPlaceholder_]:focus:after{"
                    +"left:0!important;top:0!important;width:100%!important;height:100%!important;"
                    +"box-sizing:border-box!important;box-shadow:none!important}"
                    +"[class*=_broadcastPlaceholder_]:focus{z-index:21}"
                    +"#broadcast[width=\"430px\"]{border-bottom:0!important}';"
                    +"document.head.appendChild(style);}"
                    +"if(document.readyState==='loading')document.addEventListener('DOMContentLoaded',apply);else apply();"
                    +"})()";
            page.getClass().getMethod("loadUrl",String.class).invoke(page,script);
            Log.i(TAG,"portal focus style requested");
        }catch(Exception|LinkageError e){Log.w(TAG,"portal layout unavailable",e);}
    }
    private void prepareCanvas(){
        try{
            Object common=browser.getClass().getMethod("getCommonWebView",String.class).invoke(browser,"hbbtv_tbrowser");
            if(common==null){Log.w(TAG,"commonWebView null");return;}
            int w=1280,h=720;
            java.lang.reflect.Field fw=common.getClass().getDeclaredField("mDefaultWidth");fw.setAccessible(true);fw.setInt(common,w);
            java.lang.reflect.Field fh=common.getClass().getDeclaredField("mDefaultHeight");fh.setAccessible(true);fh.setInt(common,h);
            java.lang.reflect.Field fg=common.getClass().getDeclaredField("mFrameParamsGravity");fg.setAccessible(true);fg.setInt(common,17);
            Log.i(TAG,"TCL_NATIVE_TEST canvas "+w+"x"+h+" gravity=17; vendor scaling");
            if(field(common,"mWebView")==null){java.lang.reflect.Method init=common.getClass().getDeclaredMethod("initWebView");init.setAccessible(true);init.invoke(common);Log.i(TAG,"initWebView invoked");}
        }catch(Exception|LinkageError e){Log.w(TAG,"canvas prepare failed",e);}
    }
    private void configurePageScale(View web){
        try {
            Class<?> type=Class.forName("tcl.webkit.WebView");
            Object settings=type.getMethod("getSettings").invoke(web);
            Class<?> settingsType=type.getMethod("getSettings").getReturnType();
            settingsType.getMethod("setUseWideViewPort",boolean.class).invoke(settings,true);
            settingsType.getMethod("setSupportZoom",boolean.class).invoke(settings,true);
            settingsType.getMethod("setBuiltInZoomControls",boolean.class).invoke(settings,false);
            settingsType.getMethod("setLoadWithOverviewMode",boolean.class).invoke(settings,false);
            type.getMethod("setInitialScale",int.class).invoke(web,75);
            Log.i(TAG,"page scale 75%");
        } catch(ReflectiveOperationException|LinkageError e){Log.w(TAG,"HbbTV page scale unavailable",e);}
    }
    private static View findWebView(View v){
        for(Class<?> c=v.getClass();c!=null;c=c.getSuperclass()){
            if("tcl.webkit.WebView".equals(c.getName()))return v;
        }
        if(v instanceof ViewGroup){ViewGroup g=(ViewGroup)v;for(int i=0;i<g.getChildCount();i++){View f=findWebView(g.getChildAt(i));if(f!=null)return f;}}
        return null;
    }
    /** Prepare only the TCL-specific browser API, before HbbtvServer.init.
     * This is a local compatibility step, not a manufacturer identity or permission grant.
     */
    private void prepareVendorBrowser() throws Exception {
        if(android.os.Build.VERSION.SDK_INT!=30) {
            Log.i(TAG,"TCL Android 11 compatibility preparation skipped on SDK="+android.os.Build.VERSION.SDK_INT);
            return;
        }
        Log.i(TAG,"Preparing TCL WebView API in One.tv process");
        if(!org.lsposed.hiddenapibypass.HiddenApiBypass.addHiddenApiExemptions("Ltcl/webkit/"))
            throw new IllegalStateException("TCL WebView compatibility preparation rejected");
        ClassLoader loader=activity.getClassLoader();
        Class<?> web=Class.forName("tcl.webkit.WebView",false,loader);
        web.getDeclaredConstructor(android.content.Context.class);
        web.getDeclaredMethod("loadUrl",String.class);
        web.getDeclaredMethod("getSettings");
        web.getDeclaredMethod("registerDvbProtocolAsync",int.class,int.class);
        web.getDeclaredMethod("setDvbEntryDescriptor",int.class,int.class);
        web.getMethod("addJavascriptInterface",Object.class,String.class);
        Class.forName("tcl.webkit.CookieSyncManager",false,loader)
            .getDeclaredMethod("createInstance",android.content.Context.class);
        Log.i(TAG,"TCL WebView constructor and DVB methods available");
        try {
            android.content.pm.PackageInfo info=activity.getPackageManager()
                .getPackageInfo("com.tcl.android.webview",0);
            Log.i(TAG,"TCL WebView package visible: version="+info.versionName);
        } catch(android.content.pm.PackageManager.NameNotFoundException e) {
            Log.w(TAG,"TCL WebView package not visible or absent",e);
        }
    }
    private void start(){
        if(phase!=Phase.STARTING||!video||!browserReady)return;
        try{Object result=call(engine,"start");if(Boolean.FALSE.equals(result)||(result instanceof Number&&((Number)result).intValue()<0))throw new IllegalStateException("start rejected: "+result);
            phase=Phase.RUNNING;main.removeCallbacks(timeout);visual();Log.i(TAG,"HbbtvServer.start="+result+"; broadcast rendering not yet verified");poll.run();
        }catch(Exception|LinkageError e){fail("TCL engine start failed",e);}
    }
    private void registerEvents(){
        try{Class<?> type=Class.forName("com.tcl.hbbtv.HbbtvEventNotify"), callback=Class.forName("com.tcl.hbbtv.HbbtvEventListener");
            eventNotify=type.getMethod("getInstance",android.content.Context.class).invoke(null,activity);
            eventListener=Proxy.newProxyInstance(callback.getClassLoader(),new Class<?>[]{callback},(proxy,method,args)->{
                if(method.getDeclaringClass()==Object.class)return objectResult(proxy,method,args);
                Log.d(TAG,"broadcast event="+method.getName()+" channel="+channel);return defaultValue(method.getReturnType());});
            type.getMethod("registerHbbtvEventListener",callback).invoke(eventNotify,eventListener);
        }catch(Exception|LinkageError e){Log.w(TAG,"optional broadcaster listener unavailable",e);}
    }
    private void prepareKeys()throws Exception{
        int[] codes={19,20,21,22,23,66,4,183,184,185,186};
        String[] names={"UP","DOWN","LEFT","RIGHT","OK","OK","BACK","RED","GREEN","YELLOW","BLUE"};
        Class<?> t=Class.forName("com.tcl.tvmanager.vo.TCLKeyMap$EnTCLKeyMap");
        for(int i=0;i<codes.length;i++)try{Object v=t.getField("EN_TCL_KEY_"+names[i]).get(null);keys.put(codes[i],((Number)t.getMethod("getValue").invoke(v)).intValue());}catch(ReflectiveOperationException e){Log.w(TAG,"Missing key "+names[i]);}
    }
    private static String documentUrl(String url){
        int hash=url.indexOf('#');
        return hash<0?url:url.substring(0,hash);
    }
    private static boolean isAtresplayerUrl(String url){
        String host=android.net.Uri.parse(url).getHost();
        return host!=null&&(host.equals("atresplayer.com")||host.endsWith(".atresplayer.com"))
                &&!url.contains("atresmedia-hook");
    }
    private static int browserNavigationKey(int key){
        switch(key){
            case KeyEvent.KEYCODE_DPAD_LEFT:return 37;
            case KeyEvent.KEYCODE_DPAD_UP:return 38;
            case KeyEvent.KEYCODE_DPAD_RIGHT:return 39;
            case KeyEvent.KEYCODE_DPAD_DOWN:return 40;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:return 13;
            default:return 0;
        }
    }
    private boolean sendAtresplayerKey(int key){
        try{
            Method push=browser.getClass().getMethod("pushKeyEventWithName",String.class,boolean.class,int.class,int.class);
            Object down=push.invoke(browser,"hbbtv_tbrowser",false,key,key);
            push.invoke(browser,"hbbtv_tbrowser",true,key,0);
            Log.i(TAG,"atresplayer browser key="+key+" down="+down);
            return !Boolean.FALSE.equals(down);
        }catch(ReflectiveOperationException|LinkageError e){
            Log.w(TAG,"atresplayer browser key unavailable",e);
            return false;
        }
    }
    boolean atresBroadcast(){
        if(atresplayer)return false;
        // A broadcaster hook may itself be hosted under the LOVEStv domain.
        if(lastUrl.contains("atresmedia-hook"))return true;
        if(isPortal(lastUrl))return false;
        String host=android.net.Uri.parse(lastUrl).getHost();
        return atresChannel||(host!=null&&(host.equals("atresmedia.com")||host.endsWith(".atresmedia.com")));
    }
    // Only the verified 1.45 GREEN ad action, invoked by the physical remote.
    private static final String GREEN_AD_SCRIPT =
            "(function(){try{\n" +
            "if(location.origin!=='https://hbbtv.lovestv.es'||!(/^[/]lovestv3-4[.]0[.][01][/]/.test(location.pathname)))return 'not-ad';\n" +
            "var c=document.getElementById('_vue-hbbtv-player-player'),v=document.getElementById('_vue-hbbtv-player-video');\n" +
            "if(!c||!v||v.tagName!=='VIDEO'||!/(^|\\s)_vue-hbbtv-player-adBreak(\\s|$)/.test(c.className))return 'not-ad';\n" +
            "var diag=window.__oneAdDiagnostics||(window.__oneAdDiagnostics={started:Date.now(),lastAttempt:0,advance:[]});\n" +
            "function tryAdvance(e){\n" +
            "  if(e.keyCode!==404||e.isTrusted!==true)return;\n" +
            "  if(location.origin!=='https://hbbtv.lovestv.es'||!(/^[/]lovestv3-4[.]0[.][01][/]/.test(location.pathname)))return;\n" +
            "  var c=document.getElementById('_vue-hbbtv-player-player'),v=document.getElementById('_vue-hbbtv-player-video');\n" +
            "  if(!c||!v||v.tagName!=='VIDEO'||!/(^|\\s)_vue-hbbtv-player-adBreak(\\s|$)/.test(c.className))return;\n" +
            "  if(Date.now()-diag.lastAttempt<2500)return;\n" +
            "  diag.lastAttempt=Date.now();\n" +
            "  var attempt={age:diag.lastAttempt-diag.started,status:'checking',before:v.currentTime,duration:v.duration};\n" +
            "  diag.advance.push(attempt);while(diag.advance.length>6)diag.advance.shift();\n" +
            "  try{\n" +
            "    var duration=v.duration,target=duration-0.25,ok=false;\n" +
            "    if(!isFinite(duration)||duration<1||duration>180||v.readyState<1){attempt.status='not-ready';hint('Espera a que cargue el anuncio');return;}\n" +
            "    for(var r=0;r<v.seekable.length;r++)if(v.seekable.start(r)<=target&&v.seekable.end(r)>=target)ok=true;\n" +
            "    if(!ok){attempt.status='not-seekable';hint('El vídeo no ofrece avance hasta el final');return;}\n" +
            "    if(v.currentTime>=target){attempt.status='already-at-end';return;}\n" +
            "    v.currentTime=target;attempt.target=target;attempt.status='requested';\n" +
            "    e.preventDefault();e.stopImmediatePropagation();hint('Saltando anuncio…');\n" +
            "    window.setTimeout(function(){attempt.after300=v.currentTime;attempt.ended300=v.ended;attempt.seeking300=v.seeking;},300);\n" +
            "    window.setTimeout(function(){attempt.after1800=v.currentTime;attempt.duration1800=v.duration;attempt.ready1800=v.readyState;attempt.adBreak1800=/(^|\\s)_vue-hbbtv-player-adBreak(\\s|$)/.test(c.className);},1800);\n" +
            "  }catch(error){attempt.status='error';attempt.error=String(error).substring(0,160);hint('No se pudo aplicar el avance');}\n" +
            "}\n" +
            "function hint(message){\n" +
            "  var el=document.getElementById('one-ad-hint');\n" +
            "  if(!el){el=document.createElement('div');el.id='one-ad-hint';el.style.cssText='position:fixed;top:28px;left:28px;z-index:2147483647;padding:12px 18px;background:rgba(0,0,0,.85);color:white;font:20px sans-serif;border-radius:6px;pointer-events:none;';document.body.appendChild(el);}\n" +
            "  el.textContent=message;el.style.display='block';\n" +
            "  if(diag.hintTimer)window.clearTimeout(diag.hintTimer);\n" +
            "  diag.hintTimer=window.setTimeout(function(){el.style.display='none';},3000);\n" +
            "}\n" +
            "\n" +
            "tryAdvance({keyCode:404,isTrusted:true,preventDefault:function(){},stopImmediatePropagation:function(){}});\n" +
            "return 'ad-handled';\n" +
            "}catch(e){return 'ad-error';}})()\n";
    private static boolean isLovePlaybackPage(String url){
        return url!=null&&(url.startsWith("https://hbbtv.lovestv.es/lovestv3-4.0.0/")||url.startsWith("https://hbbtv.lovestv.es/lovestv3-4.0.1/"));
    }
    private boolean tryGreenAd(){
        if(!interactive||atresplayer||browser==null||!isLovePlaybackPage(lastUrl))return false;
        try{
            Object common=browser.getClass().getMethod("getCommonWebView",String.class)
                    .invoke(browser,"hbbtv_tbrowser");
            Object page=common==null?null:field(common,"mWebView");
            if(page==null)return false;
            String url=String.valueOf(page.getClass().getMethod("getUrl").invoke(page));
            if(!isLovePlaybackPage(url))return false;
            Method evaluate=null;
            for(Method m:page.getClass().getMethods()){
                Class<?>[] types=m.getParameterTypes();
                if(m.getName().equals("evaluateJavascript")&&types.length==2&&
                        types[0]==String.class&&types[1].isInterface()){evaluate=m;break;}
            }
            if(evaluate==null)return false;
            Class<?> type=evaluate.getParameterTypes()[1];
            ClassLoader loader=type.getClassLoader();
            if(loader==null)loader=getClass().getClassLoader();
            final long tuned=channel;
            Object callback=Proxy.newProxyInstance(loader,new Class<?>[]{type},(proxy,method,args)->{
                if(method.getDeclaringClass()==Object.class)return objectResult(proxy,method,args);
                String outcome=args!=null&&args.length>0?String.valueOf(args[0]):"unknown";
                main.post(()->{
                    if(phase!=Phase.RUNNING||menu||!interactive||atresplayer||channel!=tuned||
                            !isLovePlaybackPage(lastUrl)||!url.equals(pageUrl()))return;
                    Log.i(TAG,"LOVEStv GREEN result="+outcome);
                    if(!outcome.contains("ad-handled")&&!outcome.contains("ad-error")){
                        if(!nativeKey(KeyEvent.KEYCODE_PROG_GREEN)){
                            try{
                                Method push=browser.getClass().getMethod("pushKeyEventWithName",String.class,boolean.class,int.class,int.class);
                                push.invoke(browser,"hbbtv_tbrowser",false,404,404);
                                push.invoke(browser,"hbbtv_tbrowser",true,404,0);
                            }catch(Exception|LinkageError e){Log.w(TAG,"GREEN browser fallback unavailable",e);}
                        }
                    }
                });
                return null;
            });
            evaluate.invoke(page,GREEN_AD_SCRIPT,callback);
            return true;
        }catch(Exception|LinkageError e){Log.w(TAG,"GREEN ad action unavailable; native key retained",e);return false;}
    }
    boolean key(int code){
        if(phase==Phase.RUNNING&&!menu&&code==KeyEvent.KEYCODE_PROG_GREEN&&tryGreenAd())return true;
        return nativeKey(code);
    }
    private boolean isDmaxPage(){
        String url=pageUrl();
        if(url==null)return false;
        android.net.Uri uri=android.net.Uri.parse(url);
        String scheme=uri.getScheme(),host=uri.getHost(),path=uri.getPath();
        return ("http".equalsIgnoreCase(scheme)||"https".equalsIgnoreCase(scheme))
                &&"es.container.enhanced.live".equalsIgnoreCase(host)
                &&path!=null&&(path.equals("/dmax")||path.startsWith("/dmax/"));
    }
    private boolean nativeKey(int code){
        if(phase!=Phase.RUNNING||menu||(!video&&!interactive))return false;
        if(!waitingForPage&&isDmaxPage()){
            int navigation=browserNavigationKey(code);
            if(navigation!=0){
                boolean handled=sendAtresplayerKey(navigation);
                Log.i(TAG,"DMAX navigation key="+code+" delivered="+handled);
                if(handled)return true;
            }
        }
        // The red application may replace the hook document or open inside it.
        // Mark the session even when TCL lets Android deliver the red event.
        if(code==KeyEvent.KEYCODE_PROG_RED&&(lastUrl.contains("atresmedia-hook")
                ||lastUrl.contains("atresmedia.com")||isAtresplayerUrl(lastUrl))){
            atresplayer=true;interactive=true;visual();
        }
        // The broadcast privacy prompt can appear before RED starts atresplayer.
        // Deliver navigation to the browser on passive Atresmedia pages as well.
        if(atresplayer||(atresBroadcast()&&(interactive||code!=KeyEvent.KEYCODE_DPAD_LEFT))){
            int navigation=browserNavigationKey(code);
            if(navigation!=0&&sendAtresplayerKey(navigation))return true;
        }
        boolean colour=code>=183&&code<=186;
        if(!colour&&!interactive)return false;
        Integer value=keys.get(code);if(value==null&&code==186)value=115;if(value==null)return false;
        try{boolean handled=Boolean.TRUE.equals(engine.getClass().getMethod("handleKey",int.class,int.class).invoke(engine,value,0));
            Log.i(TAG,"key="+code+" handled="+handled+" channel="+channel);
            if(colour&&handled)interactive=true;
            if(code==KeyEvent.KEYCODE_BACK&&atresplayer&&(!handled||lastUrl.contains("atresmedia-hook"))){
                atresplayer=false;interactive=false;
            }
            if(code==KeyEvent.KEYCODE_BACK&&!handled){interactive=false;Log.i(TAG,"BACK rejected; keep runtime and return to app");}
            visual();
            return handled;
        }catch(Exception|LinkageError e){Log.w(TAG,"Native key failed",e);interactive=false;return false;}
    }
    private void visual(){
        // Do not remove or set GONE on the browser while changing screens.
        boolean show=!menu&&(video||interactive)&&(phase==Phase.RUNNING||phase==Phase.STARTING);
        host.setAlpha(show?1f:0f);host.setDescendantFocusability(show&&interactive?ViewGroup.FOCUS_AFTER_DESCENDANTS:ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        if(show&&interactive&&atresplayer){
            View page=fittedPage!=null?fittedPage:findWebView(host);
            if(page!=null&&!page.hasFocus())page.requestFocus();
        }
        if(!show)host.clearFocus();
    }
    private void fail(String why,Throwable e){Log.e(TAG,why,e);phase=Phase.FAILED;interactive=false;main.removeCallbacksAndMessages(null);visual();}
    void close(){
        if(phase==Phase.CLOSED)return;
        phase=Phase.CLOSED;main.removeCallbacksAndMessages(null);interactive=false;visual();
        if(eventNotify!=null&&eventListener!=null)try{Class<?> t=Class.forName("com.tcl.hbbtv.HbbtvEventListener");eventNotify.getClass().getMethod("unregisterHbbtvEventListener",t).invoke(eventNotify,eventListener);}catch(Exception|LinkageError ignored){}
        if(engine!=null)try{call(engine,"stopAsync");}catch(Exception|LinkageError ignored){}
        if(browser!=null)try{call(browser,"destoryPage");}catch(Exception|LinkageError ignored){}
        host.removeAllViews();engine=null;browser=null;listener=null;eventNotify=null;eventListener=null;
    }
    private static String describe(View v){
        StringBuilder sb=new StringBuilder();
        collect(v,sb,0);
        return sb.toString();
    }
    private static void collect(View v,StringBuilder sb,int depth){
        if(sb.length()>300)return;
        sb.append(v.getClass().getName()).append('|');
        if(v instanceof ViewGroup&&depth<4){ViewGroup g=(ViewGroup)v;for(int i=0;i<g.getChildCount();i++)collect(g.getChildAt(i),sb,depth+1);}
    }
    private static boolean isPortal(String url){return url!=null&&url.contains("hbbtv.lovestv.es/");}
    boolean onHook(){return !atresplayer&&lastUrl!=null&&(lastUrl.contains("atresmedia-hook")||lastUrl.contains("lovestv"));}
    boolean blue(){
        if(menu || (!video && !interactive))return false;
        if(browser!=null && browserReady){
            try{
                Method push=browser.getClass().getMethod("pushKeyEventWithName",String.class,boolean.class,int.class,int.class);
                push.invoke(browser,"hbbtv_tbrowser",false,406,406);
                push.invoke(browser,"hbbtv_tbrowser",true,406,0);
                Log.i(TAG,"Blue sent to HbbTV browser");
                return true;
            }catch(ReflectiveOperationException|LinkageError e){Log.w(TAG,"Browser blue unavailable",e);}
        }
        return key(KeyEvent.KEYCODE_PROG_BLUE);
    }
    private static Object field(Object o,String name)throws Exception{for(Class<?> c=o.getClass();c!=null;c=c.getSuperclass())try{java.lang.reflect.Field f=c.getDeclaredField(name);f.setAccessible(true);return f.get(o);}catch(NoSuchFieldException ignored){}return null;}
    private String pageUrl(){
        if(browser!=null)try{
            Object common=browser.getClass().getMethod("getCommonWebView",String.class).invoke(browser,"hbbtv_tbrowser");
            Object wv=common==null?null:field(common,"mWebView");
            if(wv!=null){Object u=wv.getClass().getMethod("getUrl").invoke(wv);if(u instanceof String)return (String)u;}
        }catch(Exception|LinkageError e){Log.d(TAG,"browser url unavailable",e);}
        return treeUrl(host);
    }
    private static String treeUrl(View v){
        // Read a vendor browser's exposed URL, if supported. Never inject JavaScript or modify pages.
        if(v instanceof android.webkit.WebView)return ((android.webkit.WebView)v).getUrl();
        if(v.getClass().getName().startsWith("tcl.webkit."))try{Object u=v.getClass().getMethod("getUrl").invoke(v);if(u instanceof String)return (String)u;}catch(Exception|LinkageError ignored){}
        if(v instanceof ViewGroup){ViewGroup g=(ViewGroup)v;for(int i=0;i<g.getChildCount();i++){String u=treeUrl(g.getChildAt(i));if(u!=null)return u;}}
        return null;
    }
    private Object singleton(String name)throws Exception{return Class.forName(name).getMethod("getInstance",android.content.Context.class).invoke(null,activity);}
    private static Object call(Object object,String method)throws Exception{return object.getClass().getMethod(method).invoke(object);}
    private static Object objectResult(Object p,Method m,Object[] args){switch(m.getName()){case "hashCode":return System.identityHashCode(p);case "equals":return args!=null&&args.length==1&&p==args[0];default:return "OneTvListener";}}
    private static Object defaultValue(Class<?> t){if(t==boolean.class)return false;if(t==int.class)return 0;if(t==long.class)return 0L;if(t==float.class)return 0f;if(t==double.class)return 0d;if(t==byte.class)return (byte)0;if(t==short.class)return (short)0;if(t==char.class)return '\0';return null;}
}
