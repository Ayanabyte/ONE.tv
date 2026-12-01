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
    private long channel=-1;
    private String lastState="",lastUrl="";
    private final Runnable timeout=()->{if(phase==Phase.STARTING)fail("Tbrowser callback timeout",null);};
    private final Runnable poll=new Runnable(){public void run(){
        if(phase!=Phase.RUNNING)return;
        try {
            String state=String.valueOf(call(engine,"getState"));
            if(!state.equals(lastState)){Log.i(TAG,"state="+state+" channel="+channel);lastState=state;}
            String url=pageUrl(host);
            if(url!=null&&!url.equals(lastUrl)){
                boolean wasPortal=isPortal(lastUrl);lastUrl=url;
                if(!menu&&isPortal(url)){interactive=true;visual();}
                else if(wasPortal&&!isPortal(url)){interactive=false;visual();Log.i(TAG,"portal exited; runtime retained");}
            }
        }catch(Exception|LinkageError e){Log.d(TAG,"state query unavailable",e);}
        main.postDelayed(this,800);
    }};
    NativeHbb(Activity activity,FrameLayout host){this.activity=activity;this.host=host;visual();}
    void channel(long id){channel=id;video=false;interactive=false;lastState="";lastUrl="";visual();Log.i(TAG,"channel="+id+" phase="+phase+" same runtime");}
    void video(boolean ready){video=ready;visual();if(ready&&phase==Phase.IDLE)initialize();else if(ready&&phase==Phase.STARTING&&browserReady)start();}
    void menu(boolean shown){menu=shown;if(shown)interactive=false;visual();}
    boolean interactive(){return interactive&&!menu;}
    boolean running(){return phase==Phase.RUNNING;}
    private void initialize(){
        if(phase!=Phase.IDLE)return;
        phase=Phase.STARTING;visual();
        try {
            if(android.os.Process.is64Bit())throw new IllegalStateException("32-bit TCL runtime required");
            prepareVendorBrowser();
            engine=singleton("com.tcl.hbbtv.HbbtvServer");
            Object initialized=call(engine,"init");
            if(Boolean.FALSE.equals(initialized)||(initialized instanceof Number&&((Number)initialized).intValue()<0))throw new IllegalStateException("init rejected: "+initialized);
            Log.i(TAG,"HbbtvServer.init="+initialized);prepareKeys();registerEvents();
            browser=singleton("com.tcl.tbrowser.Tbrowser");
            Class<?> type=Class.forName("com.tcl.tbrowser.TbrowserInitEventListener");
            listener=Proxy.newProxyInstance(type.getClassLoader(),new Class<?>[]{type},(proxy,method,args)->{
                if(method.getDeclaringClass()==Object.class)return objectResult(proxy,method,args);
                if("onSuccess".equals(method.getName()))main.post(()->{Log.i(TAG,"Tbrowser.onSuccess");if(phase==Phase.STARTING){if(args!=null&&args.length>0&&Boolean.FALSE.equals(args[0]))fail("Tbrowser rejected initialization",null);else{browserReady=true;if(video)start();}}});
                else if("onError".equals(method.getName())||"onFailure".equals(method.getName()))main.post(()->{if(phase==Phase.STARTING)fail("Tbrowser init failed",null);});
                return defaultValue(method.getReturnType());
            });
            browser.getClass().getMethod("setTbrowserInitEventListener",type).invoke(browser,listener);
            main.postDelayed(timeout,25000);
            browser.getClass().getMethod("initTbrowser",android.content.Context.class,ViewGroup.class,boolean.class).invoke(browser,activity,host,false);
        }catch(Exception|LinkageError e){fail("TCL native engine unavailable or unauthorized",e);}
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
    boolean key(int code){
        if(phase!=Phase.RUNNING||menu||(!video&&!interactive))return false;
        boolean colour=code>=183&&code<=186;
        if(!colour&&!interactive)return false;
        Integer value=keys.get(code);if(value==null)return false;
        try{boolean handled=Boolean.TRUE.equals(engine.getClass().getMethod("handleKey",int.class,int.class).invoke(engine,value,0));
            Log.i(TAG,"key="+code+" handled="+handled+" channel="+channel);
            if(colour&&handled)interactive=true;
            if(code==KeyEvent.KEYCODE_BACK&&!handled){interactive=false;Log.i(TAG,"BACK rejected; keep runtime and return to app");}
            visual();
            return handled;
        }catch(Exception|LinkageError e){Log.w(TAG,"Native key failed",e);interactive=false;return false;}
    }
    private void visual(){
        // Do not remove or set GONE on the browser while changing screens.
        boolean show=!menu&&(video||interactive)&&(phase==Phase.RUNNING||phase==Phase.STARTING);
        host.setAlpha(show?1f:0f);host.setDescendantFocusability(show&&interactive?ViewGroup.FOCUS_AFTER_DESCENDANTS:ViewGroup.FOCUS_BLOCK_DESCENDANTS);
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
    private static boolean isPortal(String url){return url!=null&&url.contains("hbbtv.lovestv.es/lovestv3-");}
    private static String pageUrl(View v){
        // Read a vendor browser's exposed URL, if supported. Never inject JavaScript or modify pages.
        if(v instanceof android.webkit.WebView)return ((android.webkit.WebView)v).getUrl();
        if(v.getClass().getName().startsWith("tcl.webkit."))try{Object u=v.getClass().getMethod("getUrl").invoke(v);if(u instanceof String)return (String)u;}catch(Exception|LinkageError ignored){}
        if(v instanceof ViewGroup){ViewGroup g=(ViewGroup)v;for(int i=0;i<g.getChildCount();i++){String u=pageUrl(g.getChildAt(i));if(u!=null)return u;}}
        return null;
    }
    private Object singleton(String name)throws Exception{return Class.forName(name).getMethod("getInstance",android.content.Context.class).invoke(null,activity);}
    private static Object call(Object object,String method)throws Exception{return object.getClass().getMethod(method).invoke(object);}
    private static Object objectResult(Object p,Method m,Object[] args){switch(m.getName()){case "hashCode":return System.identityHashCode(p);case "equals":return args!=null&&args.length==1&&p==args[0];default:return "OneTvListener";}}
    private static Object defaultValue(Class<?> t){if(t==boolean.class)return false;if(t==int.class)return 0;if(t==long.class)return 0L;if(t==float.class)return 0f;if(t==double.class)return 0d;if(t==byte.class)return (byte)0;if(t==short.class)return (short)0;if(t==char.class)return '\0';return null;}
}
