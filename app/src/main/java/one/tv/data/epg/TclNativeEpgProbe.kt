package one.tv

import android.content.Context
import android.util.Log
import java.lang.reflect.InvocationTargetException
import java.text.Normalizer
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** Read-only TCL EIT collection; never retunes or changes vendor settings. */
class TclNativeEpgProbe {
    private val worker=ScheduledThreadPoolExecutor(1) { task ->
        Thread(task,"OneEpgNative").apply { isDaemon=true }
    }.apply { removeOnCancelPolicy=true }
    private val generation=AtomicLong()
    private var activeId:Long?=null
    private var pending:ScheduledFuture<*>?=null
    private data class Target(val input:String,val id:Long,val name:String){
        val key get()="tdt/$input/$id"
    }
    private data class NativeChannel(val index:Int,val name:String,val locked:Boolean)

    fun needsRefresh(context:Context,input:String,id:Long):Boolean{
        if(!input.startsWith("com.tcl.tvinput/"))return false
        return try { NativeGuideStore.needsRefresh(Catalog.open(context),"tdt/$input/$id",System.currentTimeMillis()) }
        catch(e:RuntimeException){Log.w(TAG,"Could not check guide freshness",e);false}
    }

    @Synchronized fun schedule(context:Context,input:String,id:Long,name:String,serviceId:Int){
        if(worker.isShutdown || !input.startsWith("com.tcl.tvinput/") || name.isBlank())return
        if(activeId==id)return
        cancel()
        activeId=id
        Log.i(TAG,"Scheduled "+name+" androidId="+id+" serviceId="+serviceId)
        queue(context.applicationContext,Target(input,id,name),generation.get(),1,5)
    }

    @Synchronized private fun queue(context:Context,target:Target,token:Long,attempt:Int,delay:Long){
        if(worker.isShutdown || !active(token))return
        pending=worker.schedule({
            if(active(token)){
                val result=read(context,target,token)
                if(result!=STOP && active(token)){
                    if(result==EMPTY){
                        val wait=when(attempt){1->10L;2->25L;else->90L}
                        Log.i(TAG,"EPG incomplete for "+target.name+"; retry in "+wait+"s")
                        queue(context,target,token,minOf(3,attempt+1),wait)
                    }else queue(context,target,token,1,600)
                }
            }
        },delay,TimeUnit.SECONDS)
    }

    @Synchronized fun cancel(){
        generation.incrementAndGet()
        pending?.cancel(false);pending=null;activeId=null
    }
    @Synchronized fun close(){cancel();worker.shutdown()}
    private fun active(token:Long)=generation.get()==token

    private fun read(context:Context,target:Target,token:Long):Int {
        try {
            if(!active(token))return STOP
            val catalog=Catalog.open(context)
            if(!NativeGuideStore.wantsRead(catalog))return OK
            val channels=manager(context,"TTvChannelManager")
            val current=channels.javaClass.getMethod("getCurrentProgramInfo").invoke(channels)
                ?.let(::nativeChannel)?:return EMPTY
            if(!active(token))return STOP
            if(!sameName(current.name,target.name) || current.index<0 || current.locked){
                Log.i(TAG,"Current native channel not verified: "+current.name)
                return EMPTY
            }
            val epg=manager(context,"TTvEpgManager")
            val now=System.currentTimeMillis()
            val events=events(epg,current.index,now,token).filter { it.end>now }
            if(!active(token))return STOP
            val saved=NativeGuideStore.save(catalog,listOf(NativeStation(target.key,target.name,events)),now)
            Log.i(TAG,"Imported "+saved+" programmes for "+target.name+" index="+current.index)
            if(active(token) && isTextChannel(target.name))logText(target.name,events)

            // TCL's vendor API may terminate this process when queried for an
            // non-tuned channel. Only the verified current channel is read.
            return if(saved>0 && events.any { it.start<=now && it.end>now } && events.any { it.start>now })OK else EMPTY
        }catch(e:Exception){
            Log.w(TAG,"Native EPG read failed: "+root(e).javaClass.simpleName+" "+clean(root(e).message.orEmpty(),200))
            return if(e is NoSuchMethodException || e is ClassNotFoundException)STOP else EMPTY
        }catch(e:LinkageError){
            Log.w(TAG,"Native EPG library unavailable")
            return STOP
        }
    }

    private fun logText(name:String,events:List<NativeProgramme>){
        val channel=clean(name,100)
        val format=DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss XXX",Locale.ROOT)
            .withZone(ZoneId.systemDefault())
        Log.i(TEXT_TAG,"=== "+channel+" | "+events.size+" programas ===")
        if(events.isEmpty())Log.i(TEXT_TAG,channel+" | Sin programación recibida")
        for(event in events){
            Log.i(TEXT_TAG,channel+" | "+format.format(Instant.ofEpochMilli(event.start))+
                " | "+format.format(Instant.ofEpochMilli(event.end))+" | "+event.title+
                (if(event.description.isNotBlank())" | "+event.description else ""))
        }
        Log.i(TEXT_TAG,"=== FIN "+channel+" ===")
    }

    private fun events(epg:Any,index:Int,now:Long,token:Long):List<NativeProgramme>{
        val type=epg.javaClass
        val result=mutableListOf<NativeProgramme>()
        if(active(token)){
            val pf=sequenceOf("getPresentFollowingEventInfoEx","getPresentFollowingEventInfo").mapNotNull { name ->
                type.methods.firstOrNull { it.name==name && it.parameterTypes.size==3 &&
                    it.parameterTypes[0]==java.lang.Integer.TYPE && it.parameterTypes[1]==java.lang.Boolean.TYPE &&
                    it.parameterTypes[2].isEnum }
            }.firstOrNull()
            val detail=pf?.parameterTypes?.get(2)?.enumConstants?.firstOrNull { (it as Enum<*>).name=="EN_TCL_DETAIL" }
            if(pf!=null && detail!=null)for(present in listOf(true,false)){
                if(!active(token))return emptyList()
                val event=pf.invoke(epg,index,present,detail)?.let { field(it,"epgEventInfo") }
                programme(event,index,now)?.let(result::add)
            }
        }
        if(!active(token))return emptyList()
        val from=now-2*HOUR
        val to=now+24*HOUR
        val count=(type.getMethod("getEventCount",java.lang.Integer.TYPE,java.lang.Long.TYPE,java.lang.Long.TYPE)
            .invoke(epg,index,from,to) as Number).toInt()
        if(count>0 && active(token)){
            val args=arrayOf(java.lang.Integer.TYPE,java.lang.Long.TYPE,java.lang.Long.TYPE,java.lang.Integer.TYPE)
            val method=try { type.getMethod("getEventInfoEx",*args) }
                catch(_:NoSuchMethodException){type.getMethod("getEventInfo",*args)}
            for(event in asList(method.invoke(epg,index,from,to,count.coerceAtMost(128))).take(128)){
                if(!active(token))return emptyList()
                programme(event,index,now)?.let(result::add)
            }
        }
        return result.distinctBy { it.start }.sortedBy { it.start }
    }
    private fun programme(event:Any?,index:Int,now:Long):NativeProgramme?{
        if(event==null || number(event,"channelIndex").toInt()!=index)return null
        val start=number(event,"startTime").toLong()
        val end=number(event,"endTime").toLong()
        val title=clean(field(event,"name") as? String?: "",250)
        val desc=clean(field(event,"description") as? String?: "",3000)
        return if(title.isNotBlank()&&validInterval(start,end,now))NativeProgramme(start,end,title,desc) else null
    }
    private fun nativeChannel(value:Any)=NativeChannel(number(value,"index").toInt(),
        field(value,"programName") as? String?: "",field(value,"isLock")!=false)
    private fun asList(result:Any?):List<*> = when(result){
        is Array<*>->result.asList()
        is Iterable<*>->result.toList()
        else->emptyList<Any>()
    }
    private fun manager(context:Context,name:String):Any {
        val type=Class.forName("com.tcl.tvmanager."+name,false,context.classLoader)
        return requireNotNull(type.getMethod("getInstance",Context::class.java).invoke(null,context))
    }
    private fun field(value:Any,name:String)=value.javaClass.getField(name).get(value)
    private fun number(value:Any,name:String)=field(value,name) as Number
    private fun root(e:Exception)=(e as? InvocationTargetException)?.targetException?:e

    companion object{
        private const val TAG="OneEpgNative"
        private const val TEXT_TAG="OneEpgText"
        private const val HOUR=3_600_000L
        private const val OK=1
        private const val EMPTY=0
        private const val STOP=-1
        internal fun nameKey(name:String)=Normalizer.normalize(name,Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"),"").lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}]"),"")
        internal fun isTextChannel(name:String):Boolean =
            nameKey(name).replace(Regex("(uhd|hd|sd)$"),"") in setOf(
                "tvsantcugat","santcugat","televisiosantcugat","canal4","hittv","molahitstv","molahits")
        internal fun sameName(first:String,second:String):Boolean {
            val a=nameKey(first);val b=nameKey(second)
            return a.isNotBlank() && a==b
        }
        internal fun validInterval(start:Long,end:Long,now:Long)=
            start>=now-48*HOUR&&start<=now+48*HOUR&&end>start&&end<=now+72*HOUR
        private fun clean(value:String,limit:Int)=value.replace(Regex("[\\p{Cntrl}]+")," ").trim().take(limit)
    }
}
